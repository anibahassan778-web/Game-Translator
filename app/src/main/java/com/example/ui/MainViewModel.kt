package com.example.ui

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.games.GameRepository
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsRepository
import com.example.data.local.TranslationMemoryEntity
import com.example.data.translation.GameTranslationEngine
import com.example.data.translation.TranslationInput
import com.example.model.ConnectionStatus
import com.example.model.InstalledAppInfo
import com.example.model.LiveSessionMetrics
import com.example.model.OverlayPositionMode
import com.example.model.PerformanceMode
import com.example.model.TranslatorSettings
import com.example.service.OverlayCommand
import com.example.service.SessionStateBus
import com.example.service.TranslationForegroundService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface LiveTestUiState {
    data object Idle : LiveTestUiState
    data object Loading : LiveTestUiState
    data class Success(
        val sourceText: String,
        val arabicText: String,
        val latencyMs: Long,
        val fromCache: Boolean
    ) : LiveTestUiState
    data class Error(val message: String) : LiveTestUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    private val gameRepo = GameRepository(appContext)
    private val dao = AppDatabase.getInstance(appContext).translationMemoryDao()
    private val translationEngine = GameTranslationEngine(appContext, dao)

    val settings: StateFlow<TranslatorSettings> = settingsRepo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TranslatorSettings()
    )

    val sessionMetrics: StateFlow<LiveSessionMetrics> = SessionStateBus.metrics

    val memoryEntries: StateFlow<List<TranslationMemoryEntity>> = dao.observeAll().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val totalCachedCount: StateFlow<Int> = dao.observeTotalCount().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    val selectedGameCachedCount: StateFlow<Int> = settings
        .flatMapLatest { dao.observeCountForGame(it.lastSelectedPackage) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(true)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _liveTestState = MutableStateFlow<LiveTestUiState>(LiveTestUiState.Idle)
    val liveTestState: StateFlow<LiveTestUiState> = _liveTestState.asStateFlow()

    val deviceRamGb: String by lazy {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val gb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
        if (gb > 0.1) String.format("%.1f GB", gb) else "Unknown"
    }

    init {
        refreshInstalledApps()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _isLoadingApps.value = true
            _installedApps.value = gameRepo.getInstalledLaunchableApps()
            _isLoadingApps.value = false
        }
    }

    fun loadAppIcon(packageName: String): Drawable? =
        if (packageName.isBlank()) null else gameRepo.loadAppIcon(packageName)

    fun createLaunchIntent(packageName: String): Intent? =
        if (packageName.isBlank()) null else gameRepo.createLaunchIntent(packageName)

    fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(appContext)

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun selectGame(app: InstalledAppInfo) {
        viewModelScope.launch {
            settingsRepo.saveSelectedGame(app.packageName, app.appName)
        }
    }

    fun setPerformanceMode(mode: PerformanceMode) {
        viewModelScope.launch { settingsRepo.updatePerformanceMode(mode) }
    }

    fun updateOverlayPositionMode(mode: OverlayPositionMode) {
        viewModelScope.launch { settingsRepo.updateOverlayPositionMode(mode) }
    }

    fun updateFontSize(sizeSp: Float) {
        viewModelScope.launch { settingsRepo.updateFontSize(sizeSp) }
    }

    fun updateBackgroundOpacity(opacity: Float) {
        viewModelScope.launch { settingsRepo.updateBackgroundOpacity(opacity) }
    }

    fun updateAutoLaunchGame(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateAutoLaunchGame(enabled) }
    }

    fun updateAdaptiveThrottling(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateAdaptiveThrottling(enabled) }
    }

    fun updateShowOriginalHint(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateShowOriginalHint(enabled) }
    }

    fun updateLockOverlayPosition(locked: Boolean) {
        viewModelScope.launch { settingsRepo.updateLockOverlayPosition(locked) }
    }

    fun deleteMemoryEntry(id: Long) {
        viewModelScope.launch { dao.deleteById(id) }
    }

    fun clearAllMemory() {
        viewModelScope.launch { dao.clearAll() }
    }

    fun startTranslationService(resultCode: Int, dataIntent: Intent?, fallbackOnly: Boolean = false) {
        val current = settings.value
        val intent = Intent(appContext, TranslationForegroundService::class.java).apply {
            action = TranslationForegroundService.ACTION_START
            putExtra(TranslationForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(TranslationForegroundService.EXTRA_DATA_INTENT, dataIntent)
            putExtra(TranslationForegroundService.EXTRA_GAME_PACKAGE, current.lastSelectedPackage)
            putExtra(TranslationForegroundService.EXTRA_GAME_NAME, current.lastSelectedAppName)
            putExtra(TranslationForegroundService.EXTRA_FALLBACK_ONLY, fallbackOnly)
        }
        ContextCompat.startForegroundService(appContext, intent)

        if (current.autoLaunchGame && current.lastSelectedPackage.isNotBlank()) {
            createLaunchIntent(current.lastSelectedPackage)?.let { launchIntent ->
                runCatching { appContext.startActivity(launchIntent) }
            }
        }
    }

    fun stopTranslationService() {
        SessionStateBus.sendCommand(OverlayCommand.StopService)
    }

    fun toggleOverlayPause() {
        SessionStateBus.sendCommand(OverlayCommand.TogglePause)
    }

    fun toggleOverlayVisibility() {
        SessionStateBus.sendCommand(OverlayCommand.ToggleVisibility)
    }

    fun runTestTranslation(englishText: String) {
        val trimmed = englishText.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            _liveTestState.value = LiveTestUiState.Loading
            val current = settings.value
            val outcome = translationEngine.translateBatch(
                inputs = listOf(TranslationInput("preview", trimmed)),
                gamePackage = current.lastSelectedPackage,
                gameName = current.lastSelectedAppName
            )
            val result = outcome.results["preview"]
            _liveTestState.value = when {
                result != null -> LiveTestUiState.Success(
                    sourceText = result.sourceText,
                    arabicText = result.arabicText,
                    latencyMs = outcome.latencyMs,
                    fromCache = result.fromCache
                )
                outcome.status == ConnectionStatus.OFFLINE ->
                    LiveTestUiState.Error(outcome.errorMessage ?: "Offline. No cached translation found.")
                else ->
                    LiveTestUiState.Error(outcome.errorMessage ?: "Translation failed. Check network or App Check.")
            }
        }
    }
}
