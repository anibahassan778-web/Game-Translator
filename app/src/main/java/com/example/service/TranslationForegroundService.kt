package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.capture.DevicePerformanceMonitor
import com.example.capture.FrameDiffAnalyzer
import com.example.capture.FrameDiffResult
import com.example.capture.GameOcrProcessor
import com.example.capture.NormalizedRect
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsRepository
import com.example.data.translation.ArabicTextFormatter
import com.example.data.translation.GameTranslationEngine
import com.example.data.translation.TranslationInput
import com.example.model.ConnectionStatus
import com.example.model.OverlayTranslationItem
import com.example.model.ServiceStatus
import com.example.model.TranslatorSettings
import com.example.overlay.FloatingOverlayController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class TranslationForegroundService : Service() {
    companion object {
        private const val TAG = "TranslationFgService"
        private const val CHANNEL_ID = "game_translator_live"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.example.action.START_TRANSLATION"
        const val ACTION_STOP = "com.example.action.STOP_TRANSLATION"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"
        const val EXTRA_GAME_PACKAGE = "extra_game_package"
        const val EXTRA_GAME_NAME = "extra_game_name"
        const val EXTRA_FALLBACK_ONLY = "extra_fallback_only"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var translationEngine: GameTranslationEngine
    private lateinit var perfMonitor: DevicePerformanceMonitor
    private val frameDiffAnalyzer = FrameDiffAnalyzer()
    private val ocrProcessor = GameOcrProcessor()
    private var overlayController: FloatingOverlayController? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var processingJob: Job? = null
    private var currentSettings = TranslatorSettings()
    private var activeGamePackage = ""
    private var activeGameName = ""
    private var isScreenInteractive = true
    private var isPaused = false
    private var isOverlayVisible = true
    private var isFallbackMode = false
    private var consecutiveBlankFrames = 0
    private var lastRecognizedKeys: List<String> = emptyList()
    private var lastFailedRetryAtMs = 0L
    @Volatile
    private var focusRegionNorm: NormalizedRect? = null
    @Volatile
    private var forceScanRequested = false
    @Volatile
    private var activeRenderedKeys: Set<String> = emptySet()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> isScreenInteractive = false
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    frameDiffAnalyzer.resetSignature()
                }
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.w(TAG, "MediaProjection stopped externally; entering fallback mode")
            enterProtectedFallbackMode("Screen capture stopped by system. Use Quick Translate in overlay.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepo = SettingsRepository(this)
        val dao = AppDatabase.getInstance(this).translationMemoryDao()
        translationEngine = GameTranslationEngine(this, dao)
        perfMonitor = DevicePerformanceMonitor(this)

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        )

        observeSettingsAndCommands()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        activeGamePackage = intent?.getStringExtra(EXTRA_GAME_PACKAGE).orEmpty()
        activeGameName = intent?.getStringExtra(EXTRA_GAME_NAME).orEmpty()
        val fallbackOnly = intent?.getBooleanExtra(EXTRA_FALLBACK_ONLY, false) ?: false

        startForegroundNotification()

        if (!Settings.canDrawOverlays(this)) {
            SessionStateBus.update {
                it.copy(
                    serviceStatus = ServiceStatus.ERROR,
                    lastErrorMessage = "Overlay permission is required."
                )
            }
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            currentSettings = settingsRepo.settingsFlow.first()
            translationEngine.preloadForGame(activeGamePackage, currentSettings.targetLanguageCode)
            attachOverlayIfNeeded()

            if (fallbackOnly) {
                enterProtectedFallbackMode("Manual Quick Translate active (no screen capture).")
                return@launch
            }

            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                ?: Activity.RESULT_CANCELED
            val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_DATA_INTENT)
            }

            if (resultCode == Activity.RESULT_OK && dataIntent != null) {
                startScreenCapturePipeline(resultCode, dataIntent)
            } else {
                enterProtectedFallbackMode("Screen capture permission unavailable. Quick Translate enabled.")
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Live Game Translation",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Lightweight overlay translation while gaming"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TranslationForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Game Translator Active")
            .setContentText(
                if (activeGameName.isNotBlank()) "Translating $activeGameName"
                else "Real-time floating game overlay"
            )
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachOverlayIfNeeded() {
        if (overlayController != null) return
        val controller = FloatingOverlayController(
            context = this,
            onTogglePause = { togglePause() },
            onToggleVisibility = { toggleVisibility() },
            onStopRequested = { stopSelfCleanly() },
            onSettingsUpdated = { fontSize, opacity, posMode, lockPos ->
                serviceScope.launch {
                    fontSize?.let { settingsRepo.updateFontSize(it) }
                    opacity?.let { settingsRepo.updateBackgroundOpacity(it) }
                    posMode?.let { settingsRepo.updateOverlayPositionMode(it) }
                    lockPos?.let { settingsRepo.updateLockOverlayPosition(it) }
                }
            },
            onManualTranslateRequested = { manualText ->
                translateManualSnippet(manualText)
            },
            onFocusRegionChanged = { rect ->
                focusRegionNorm = rect
                frameDiffAnalyzer.resetSignature()
                lastRecognizedKeys = emptyList()
                forceScanRequested = rect != null
                SessionStateBus.update { it.copy(focusRegionEnabled = rect != null) }
            },
            onForceScanRequested = {
                frameDiffAnalyzer.resetSignature()
                lastRecognizedKeys = emptyList()
                forceScanRequested = true
            }
        )
        controller.attach(currentSettings)
        overlayController = controller
    }

    private fun startScreenCapturePipeline(resultCode: Int, dataIntent: Intent) {
        releaseCaptureResources()
        isFallbackMode = false
        consecutiveBlankFrames = 0
        lastRecognizedKeys = emptyList()

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            mgr.getMediaProjection(resultCode, dataIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to obtain MediaProjection", e)
            enterProtectedFallbackMode("Screen capture blocked by device. Quick Translate enabled.")
            return
        }

        if (projection == null) {
            enterProtectedFallbackMode("Screen capture unavailable. Quick Translate enabled.")
            return
        }

        val thread = HandlerThread("GameTranslator-Capture", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply {
            start()
        }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        projection.registerCallback(projectionCallback, handler)
        mediaProjection = projection

        setupVirtualDisplayAndStartLoop()
    }

    private fun setupVirtualDisplayAndStartLoop() {
        val projection = mediaProjection ?: return
        val metrics = resources.displayMetrics
        val scale = currentSettings.performanceMode.captureScale
        val targetW = (metrics.widthPixels * scale).roundToInt().coerceIn(320, 960)
        val targetH = (metrics.heightPixels * scale).roundToInt().coerceIn(320, 960)

        imageReader?.close()
        virtualDisplay?.release()

        val reader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "GameTranslatorDisplay",
            targetW,
            targetH,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )

        SessionStateBus.update {
            it.copy(
                serviceStatus = ServiceStatus.ACTIVE,
                connectionStatus = ConnectionStatus.READY,
                activeGamePackage = activeGamePackage,
                activeGameName = activeGameName,
                activeSourceLang = currentSettings.sourceLanguageCode,
                activeTargetLang = currentSettings.targetLanguageCode,
                isFallbackMode = false,
                lastErrorMessage = null
            )
        }
        overlayController?.updateStatus(
            serviceStatus = ServiceStatus.ACTIVE,
            connectionStatus = ConnectionStatus.READY,
            overlayVisible = isOverlayVisible,
            paused = isPaused,
            targetLangCode = currentSettings.targetLanguageCode,
            errorMessage = null
        )

        processingJob?.cancel()
        processingJob = serviceScope.launch(Dispatchers.Default) {
            var lastCostMs = 0L
            while (isActive) {
                val throttle = perfMonitor.evaluate(
                    mode = currentSettings.performanceMode,
                    adaptiveEnabled = currentSettings.adaptiveThrottling,
                    lastProcessingCostMs = lastCostMs
                )

                SessionStateBus.update {
                    it.copy(
                        effectiveIntervalMs = throttle.effectiveIntervalMs,
                        isThermalThrottled = throttle.isThermalThrottled,
                        isLowMemoryThrottled = throttle.isLowMemoryThrottled
                    )
                }

                if (isPaused || !isOverlayVisible || !isScreenInteractive || isFallbackMode) {
                    delay(400L)
                    continue
                }

                val cycleStart = System.currentTimeMillis()
                processSingleFrame()
                lastCostMs = System.currentTimeMillis() - cycleStart

                val sleepMs = (throttle.effectiveIntervalMs - lastCostMs).coerceAtLeast(180L)
                delay(sleepMs)
            }
        }
    }

    private suspend fun processSingleFrame() {
        val reader = imageReader ?: return
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(TAG, "Image acquisition error", e)
            null
        } ?: return

        val forceScanNow = forceScanRequested
        if (forceScanNow) forceScanRequested = false
        val forceAfterError = forceScanNow || (lastRecognizedKeys.isEmpty() &&
            (System.currentTimeMillis() - lastFailedRetryAtMs > 2500L))
        val pillRect = overlayController?.getControlPillNormRect()

        val diffResult: FrameDiffResult = try {
            frameDiffAnalyzer.analyzeAndExtract(
                image = image,
                forceFullFrame = forceAfterError,
                focusRectNorm = focusRegionNorm,
                pillExclusionNorm = pillRect
            )
        } catch (e: Exception) {
            Log.w(TAG, "Frame diff analysis error", e)
            FrameDiffResult.Unchanged
        } finally {
            image.close()
        }

        when (diffResult) {
            FrameDiffResult.Unchanged -> {
                consecutiveBlankFrames = 0
                SessionStateBus.update { it.copy(skippedIdenticalFrames = it.skippedIdenticalFrames + 1) }
                return
            }
            FrameDiffResult.RapidMotionCooldown -> {
                consecutiveBlankFrames = 0
                return
            }
            FrameDiffResult.BlankProtectedFrame -> {
                consecutiveBlankFrames++
                if (consecutiveBlankFrames >= 8) {
                    enterProtectedFallbackMode("Game blocks screen capture (FLAG_SECURE). Use Quick Translate in overlay.")
                }
                return
            }
            is FrameDiffResult.ChangedRegion -> {
                consecutiveBlankFrames = 0
                val ocrStart = System.currentTimeMillis()
                val regions = try {
                    ocrProcessor.recognizeRegions(
                        bitmap = diffResult.bitmap,
                        normOffsetX = diffResult.normOffsetX,
                        normOffsetY = diffResult.normOffsetY,
                        normScaleX = diffResult.normScaleX,
                        normScaleY = diffResult.normScaleY,
                        maxRegions = currentSettings.performanceMode.maxRegionsPerFrame,
                        controlPillRect = pillRect,
                        ignoredOverlayKeys = activeRenderedKeys
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "OCR error on frame", e)
                    return
                }
                val ocrElapsed = System.currentTimeMillis() - ocrStart

                if (regions.isEmpty()) {
                    return
                }

                val normalizedKeys = regions.map { it.text.lowercase() }
                if (normalizedKeys == lastRecognizedKeys) {
                    SessionStateBus.update { it.copy(ocrLatencyMs = ocrElapsed) }
                    return
                }

                SessionStateBus.update {
                    it.copy(
                        ocrLatencyMs = ocrElapsed,
                        connectionStatus = ConnectionStatus.TRANSLATING
                    )
                }
                serviceScope.launch(Dispatchers.Main.immediate) {
                    overlayController?.updateStatus(
                        serviceStatus = ServiceStatus.ACTIVE,
                        connectionStatus = ConnectionStatus.TRANSLATING,
                        overlayVisible = isOverlayVisible,
                        paused = isPaused,
                        targetLangCode = currentSettings.targetLanguageCode,
                        errorMessage = null
                    )
                }

                val inputs = regions.map { TranslationInput(it.id, it.text) }
                val outcome = translationEngine.translateBatch(
                    inputs = inputs,
                    settings = currentSettings,
                    gamePackage = activeGamePackage,
                    gameName = activeGameName
                )

                val overlayItems = regions.mapNotNull { region ->
                    val tr = outcome.results[region.id] ?: return@mapNotNull null
                    OverlayTranslationItem(
                        id = region.id,
                        sourceText = region.text,
                        translatedText = tr.translatedText,
                        normX = region.normX,
                        normY = region.normY,
                        normWidth = region.normWidth,
                        normHeight = region.normHeight,
                        fromCache = tr.fromCache,
                        isRtl = tr.isRtl,
                        engineLabel = tr.engineLabel
                    )
                }

                // Critical fix: Only lock deduplication keys when translation succeeded!
                if (overlayItems.isNotEmpty()) {
                    lastRecognizedKeys = normalizedKeys
                    activeRenderedKeys = overlayItems.map { ArabicTextFormatter.normalizeSourceKey(it.translatedText) }.toSet()
                } else {
                    lastRecognizedKeys = emptyList()
                    lastFailedRetryAtMs = System.currentTimeMillis()
                }

                SessionStateBus.update {
                    it.copy(
                        connectionStatus = outcome.status,
                        activeEngineLabel = outcome.engineLabel,
                        lastUsedOffline = outcome.usedOffline,
                        activeSourceLang = outcome.detectedSourceLang ?: currentSettings.sourceLanguageCode,
                        activeTargetLang = currentSettings.targetLanguageCode,
                        translationLatencyMs = outcome.latencyMs,
                        cacheHits = it.cacheHits + outcome.cacheHits,
                        cloudTranslations = it.cloudTranslations + outcome.cloudCount,
                        offlineTranslations = it.offlineTranslations + outcome.offlineCount,
                        lastErrorMessage = outcome.errorMessage,
                        activeTranslations = if (overlayItems.isNotEmpty()) overlayItems else it.activeTranslations
                    )
                }

                serviceScope.launch(Dispatchers.Main.immediate) {
                    overlayController?.updateStatus(
                        serviceStatus = if (isFallbackMode) ServiceStatus.PROTECTED_FALLBACK else ServiceStatus.ACTIVE,
                        connectionStatus = outcome.status,
                        overlayVisible = isOverlayVisible,
                        paused = isPaused,
                        targetLangCode = currentSettings.targetLanguageCode,
                        errorMessage = outcome.errorMessage
                    )
                    if (overlayItems.isNotEmpty()) {
                        overlayController?.renderTranslations(overlayItems)
                    }
                }
            }
        }
    }

    private fun translateManualSnippet(rawText: String) {
        serviceScope.launch {
            overlayController?.updateStatus(
                serviceStatus = if (isFallbackMode) ServiceStatus.PROTECTED_FALLBACK else ServiceStatus.ACTIVE,
                connectionStatus = ConnectionStatus.TRANSLATING,
                overlayVisible = isOverlayVisible,
                paused = isPaused,
                targetLangCode = currentSettings.targetLanguageCode,
                errorMessage = null
            )
            val outcome = translationEngine.translateBatch(
                inputs = listOf(TranslationInput("manual", rawText)),
                settings = currentSettings,
                gamePackage = activeGamePackage,
                gameName = activeGameName
            )
            val result = outcome.results["manual"]
            if (result != null) {
                val item = OverlayTranslationItem(
                    id = "manual",
                    sourceText = result.sourceText,
                    translatedText = result.translatedText,
                    normX = 0.1f,
                    normY = 0.72f,
                    normWidth = 0.8f,
                    normHeight = 0.1f,
                    fromCache = result.fromCache,
                    isRtl = result.isRtl,
                    engineLabel = result.engineLabel
                )
                val items = listOf(item)
                SessionStateBus.update {
                    it.copy(
                        connectionStatus = outcome.status,
                        activeEngineLabel = outcome.engineLabel,
                        lastUsedOffline = outcome.usedOffline,
                        translationLatencyMs = outcome.latencyMs,
                        cacheHits = it.cacheHits + outcome.cacheHits,
                        cloudTranslations = it.cloudTranslations + outcome.cloudCount,
                        offlineTranslations = it.offlineTranslations + outcome.offlineCount,
                        lastErrorMessage = outcome.errorMessage,
                        activeTranslations = items
                    )
                }
                overlayController?.renderTranslations(items, forceRedraw = true)
            } else {
                SessionStateBus.update {
                    it.copy(
                        connectionStatus = outcome.status,
                        lastErrorMessage = outcome.errorMessage
                    )
                }
            }
            overlayController?.updateStatus(
                serviceStatus = if (isFallbackMode) ServiceStatus.PROTECTED_FALLBACK else ServiceStatus.ACTIVE,
                connectionStatus = outcome.status,
                overlayVisible = isOverlayVisible,
                paused = isPaused,
                targetLangCode = currentSettings.targetLanguageCode,
                errorMessage = outcome.errorMessage
            )
        }
    }

    private fun enterProtectedFallbackMode(reason: String) {
        isFallbackMode = true
        processingJob?.cancel()
        releaseCaptureResources()
        SessionStateBus.update {
            it.copy(
                serviceStatus = ServiceStatus.PROTECTED_FALLBACK,
                isFallbackMode = true,
                lastErrorMessage = reason
            )
        }
        serviceScope.launch(Dispatchers.Main.immediate) {
            overlayController?.updateStatus(
                serviceStatus = ServiceStatus.PROTECTED_FALLBACK,
                connectionStatus = ConnectionStatus.READY,
                overlayVisible = isOverlayVisible,
                paused = isPaused,
                targetLangCode = currentSettings.targetLanguageCode,
                errorMessage = reason
            )
        }
    }

    private fun togglePause() {
        isPaused = !isPaused
        if (!isPaused) {
            frameDiffAnalyzer.resetSignature()
            lastRecognizedKeys = emptyList()
        }
        val status = when {
            isPaused -> ServiceStatus.PAUSED
            isFallbackMode -> ServiceStatus.PROTECTED_FALLBACK
            else -> ServiceStatus.ACTIVE
        }
        SessionStateBus.update { it.copy(serviceStatus = status, isPaused = isPaused) }
        overlayController?.updateStatus(
            serviceStatus = status,
            connectionStatus = SessionStateBus.metrics.value.connectionStatus,
            overlayVisible = isOverlayVisible,
            paused = isPaused,
            targetLangCode = currentSettings.targetLanguageCode,
            errorMessage = SessionStateBus.metrics.value.lastErrorMessage
        )
    }

    private fun toggleVisibility() {
        isOverlayVisible = !isOverlayVisible
        SessionStateBus.update { it.copy(overlayVisible = isOverlayVisible) }
        overlayController?.updateStatus(
            serviceStatus = SessionStateBus.metrics.value.serviceStatus,
            connectionStatus = SessionStateBus.metrics.value.connectionStatus,
            overlayVisible = isOverlayVisible,
            paused = isPaused,
            targetLangCode = currentSettings.targetLanguageCode,
            errorMessage = SessionStateBus.metrics.value.lastErrorMessage
        )
    }

    private fun observeSettingsAndCommands() {
        serviceScope.launch {
            settingsRepo.settingsFlow.collect { newSettings ->
                val modeChanged = currentSettings.performanceMode != newSettings.performanceMode
                val langChanged = currentSettings.sourceLanguageCode != newSettings.sourceLanguageCode ||
                    currentSettings.targetLanguageCode != newSettings.targetLanguageCode ||
                    currentSettings.preferredProvider != newSettings.preferredProvider
                currentSettings = newSettings
                overlayController?.applySettings(newSettings)
                if (langChanged) {
                    lastRecognizedKeys = emptyList()
                    frameDiffAnalyzer.resetSignature()
                }
                if (modeChanged && mediaProjection != null && !isFallbackMode) {
                    setupVirtualDisplayAndStartLoop()
                }
            }
        }
        serviceScope.launch {
            SessionStateBus.commands.collect { cmd ->
                when (cmd) {
                    is OverlayCommand.ManualTranslate -> translateManualSnippet(cmd.text)
                    is OverlayCommand.SetFocusRegion -> {
                        focusRegionNorm = cmd.rect
                        frameDiffAnalyzer.resetSignature()
                        lastRecognizedKeys = emptyList()
                        SessionStateBus.update { it.copy(focusRegionEnabled = cmd.rect != null) }
                    }
                    OverlayCommand.ForceScan -> {
                        frameDiffAnalyzer.resetSignature()
                        lastRecognizedKeys = emptyList()
                        forceScanRequested = true
                    }
                    OverlayCommand.ClearMemoryCache -> {
                        translationEngine.clearL1Cache()
                        lastRecognizedKeys = emptyList()
                    }
                    OverlayCommand.TogglePause -> togglePause()
                    OverlayCommand.ToggleVisibility -> toggleVisibility()
                    OverlayCommand.StopService -> stopSelfCleanly()
                }
            }
        }
    }

    private fun releaseCaptureResources() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
    }

    private fun stopSelfCleanly() {
        processingJob?.cancel()
        releaseCaptureResources()
        frameDiffAnalyzer.release()
        ocrProcessor.release()
        translationEngine.offlineModelManager.releaseUnusedModels()
        overlayController?.destroy()
        overlayController = null
        SessionStateBus.resetToStopped()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        processingJob?.cancel()
        releaseCaptureResources()
        frameDiffAnalyzer.release()
        ocrProcessor.release()
        translationEngine.offlineModelManager.releaseUnusedModels()
        overlayController?.destroy()
        overlayController = null
        SessionStateBus.resetToStopped()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
