package com.example.ui

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.games.GameRepository
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsRepository
import com.example.data.local.TranslationMemoryEntity
import com.example.data.offline.ArgosPackageInfo
import com.example.data.offline.ArgosPackageManager
import com.example.data.offline.NeuralModelState
import com.example.data.offline.OfflineNeuralModelManager
import com.example.data.translation.ArabicTextFormatter
import com.example.data.translation.GameTranslationEngine
import com.example.data.translation.LanguageCatalog
import com.example.data.translation.TranslationInput
import com.example.model.ConnectionStatus
import com.example.model.CustomApiConfig
import com.example.model.GamePresetProfile
import com.example.model.InstalledAppInfo
import com.example.model.LiveSessionMetrics
import com.example.model.OverlayPositionMode
import com.example.model.PerformanceMode
import com.example.model.SupportedLanguage
import com.example.model.TranslationProviderId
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
        val translatedText: String,
        val latencyMs: Long,
        val fromCache: Boolean,
        val isOffline: Boolean,
        val engineLabel: String,
        val isRtl: Boolean
    ) : LiveTestUiState
    data class Error(val message: String) : LiveTestUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    private val gameRepo = GameRepository(appContext)
    private val dao = AppDatabase.getInstance(appContext).translationMemoryDao()
    val offlineModelManager = OfflineNeuralModelManager(appContext)
    val argosPackageManager = ArgosPackageManager(appContext)
    private val translationEngine = GameTranslationEngine(appContext, dao, offlineModelManager)

    val settings: StateFlow<TranslatorSettings> = settingsRepo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TranslatorSettings()
    )

    val sessionMetrics: StateFlow<LiveSessionMetrics> = SessionStateBus.metrics
    val languages: StateFlow<List<SupportedLanguage>> = LanguageCatalog.languages
    val neuralModelStates: StateFlow<Map<String, NeuralModelState>> = offlineModelManager.modelStates
    val argosPackages: StateFlow<List<ArgosPackageInfo>> = argosPackageManager.packages
    val isRefreshingArgos: StateFlow<Boolean> = argosPackageManager.isRefreshingIndex
    val argosIndexError: StateFlow<String?> = argosPackageManager.indexError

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

    private val _availableStorageMb = MutableStateFlow(0L)
    val availableStorageMb: StateFlow<Long> = _availableStorageMb.asStateFlow()

    private val _installedModelsMb = MutableStateFlow(0L)
    val installedModelsMb: StateFlow<Long> = _installedModelsMb.asStateFlow()

    private val _offlineActionMessage = MutableStateFlow<String?>(null)
    val offlineActionMessage: StateFlow<String?> = _offlineActionMessage.asStateFlow()

    val deviceRamGb: String by lazy {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val gb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
        if (gb > 0.1) String.format("%.1f GB", gb) else "Unknown"
    }

    init {
        refreshInstalledApps()
        refreshOfflineModelsAndStorage()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _isLoadingApps.value = true
            _installedApps.value = gameRepo.getInstalledLaunchableApps()
            _isLoadingApps.value = false
        }
    }

    fun refreshOfflineModelsAndStorage() {
        viewModelScope.launch {
            offlineModelManager.refreshInstalledModels()
            _availableStorageMb.value = offlineModelManager.getAvailableStorageBytes() / (1024L * 1024L)
            val totalModelBytes = offlineModelManager.inspectNoBackupFolderBytes() +
                argosPackageManager.getTotalInstalledArgosBytes()
            _installedModelsMb.value = totalModelBytes / (1024L * 1024L)
        }
    }

    fun refreshArgosIndex() {
        viewModelScope.launch {
            argosPackageManager.refreshRemoteIndex()
            refreshOfflineModelsAndStorage()
        }
    }

    fun syncProviderLanguages(libreUrl: String) {
        viewModelScope.launch {
            translationEngine.syncProviderLanguages(libreUrl)
            _offlineActionMessage.value = "Synchronized supported languages (${LanguageCatalog.getAll().size} available)."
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
        viewModelScope.launch { settingsRepo.saveSelectedGame(app.packageName, app.appName) }
    }

    fun setLanguagePair(sourceCode: String, targetCode: String) {
        viewModelScope.launch { settingsRepo.updateLanguagePair(sourceCode, targetCode) }
    }

    fun swapLanguages() {
        val current = settings.value
        if (current.sourceLanguageCode == LanguageCatalog.AUTO_DETECT) return
        viewModelScope.launch {
            settingsRepo.updateLanguagePair(current.targetLanguageCode, current.sourceLanguageCode)
        }
    }

    fun setPreferredProvider(provider: TranslationProviderId) {
        viewModelScope.launch { settingsRepo.updatePreferredProvider(provider) }
    }

    fun updateEnableGoogleFallback(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateEnableGoogleFallback(enabled) }
    }

    fun saveCustomApiConfig(config: CustomApiConfig) {
        viewModelScope.launch { settingsRepo.updateCustomApiConfig(config) }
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

    fun applyPreset(preset: GamePresetProfile) {
        viewModelScope.launch {
            settingsRepo.updatePerformanceMode(preset.performanceMode)
            settingsRepo.updateOverlayPositionMode(preset.positionMode)
            settingsRepo.updateFontSize(preset.fontSizeSp)
            settingsRepo.updateBackgroundOpacity(preset.opacity)
        }
    }

    fun addCustomGlossaryEntry(sourceText: String, translatedText: String) {
        val cleanSource = sourceText.trim()
        val cleanTarget = translatedText.trim()
        if (cleanSource.isEmpty() || cleanTarget.isEmpty()) return
        val current = settings.value
        val src = if (current.sourceLanguageCode == LanguageCatalog.AUTO_DETECT) "en" else current.sourceLanguageCode
        viewModelScope.launch {
            dao.upsertSingle(
                TranslationMemoryEntity(
                    normalizedKey = ArabicTextFormatter.normalizeSourceKey(cleanSource),
                    sourceText = cleanSource,
                    translatedText = cleanTarget,
                    sourceLang = src,
                    targetLang = current.targetLanguageCode,
                    engineLabel = "Custom Glossary",
                    gamePackage = current.lastSelectedPackage
                )
            )
            translationEngine.clearL1Cache()
            SessionStateBus.sendCommand(OverlayCommand.ClearMemoryCache)
        }
    }

    fun updateMemoryEntry(id: Long, newTranslatedText: String) {
        val clean = newTranslatedText.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            dao.updateTranslationText(id, clean)
            translationEngine.clearL1Cache()
            SessionStateBus.sendCommand(OverlayCommand.ClearMemoryCache)
        }
    }

    fun deleteMemoryEntry(id: Long) {
        viewModelScope.launch {
            dao.deleteById(id)
            translationEngine.clearL1Cache()
            SessionStateBus.sendCommand(OverlayCommand.ClearMemoryCache)
        }
    }

    fun clearAllMemory() {
        viewModelScope.launch {
            dao.clearAll()
            translationEngine.clearL1Cache()
            SessionStateBus.sendCommand(OverlayCommand.ClearMemoryCache)
        }
    }

    // --- Offline Neural Model Actions ---
    fun downloadNeuralDirection(sourceCode: String, targetCode: String) {
        viewModelScope.launch {
            _offlineActionMessage.value = null
            val res = offlineModelManager.downloadDirectionPair(sourceCode, targetCode)
            res.onFailure {
                _offlineActionMessage.value = it.localizedMessage ?: "Download failed."
            }
            refreshOfflineModelsAndStorage()
        }
    }

    fun downloadNeuralLanguage(langCode: String) {
        viewModelScope.launch {
            _offlineActionMessage.value = null
            val res = offlineModelManager.downloadLanguage(langCode)
            res.onFailure {
                _offlineActionMessage.value = it.localizedMessage ?: "Download failed."
            }
            refreshOfflineModelsAndStorage()
        }
    }

    fun deleteNeuralLanguage(langCode: String) {
        viewModelScope.launch {
            offlineModelManager.deleteLanguage(langCode)
            refreshOfflineModelsAndStorage()
        }
    }

    // --- Argos .argosmodel Package Actions ---
    fun startOrResumeArgosDownload(pkgId: String) {
        argosPackageManager.startOrResumeDownload(pkgId)
    }

    fun pauseArgosDownload(pkgId: String) {
        argosPackageManager.pauseDownload(pkgId)
    }

    fun cancelArgosDownload(pkgId: String) {
        argosPackageManager.cancelDownload(pkgId)
    }

    fun deleteArgosPackage(pkgId: String) {
        viewModelScope.launch {
            argosPackageManager.deleteInstalledPackage(pkgId)
            refreshOfflineModelsAndStorage()
        }
    }

    fun importArgosModel(uri: Uri) {
        viewModelScope.launch {
            _offlineActionMessage.value = null
            val res = argosPackageManager.importArgosModelFromUri(uri)
            res.onSuccess { pkg ->
                _offlineActionMessage.value =
                    "Verified & installed ${pkg.fromName} → ${pkg.toName} (.argosmodel v${pkg.packageVersion})."
                refreshOfflineModelsAndStorage()
            }.onFailure { err ->
                _offlineActionMessage.value = err.localizedMessage ?: "Invalid .argosmodel file."
            }
        }
    }

    fun clearOfflineActionMessage() {
        _offlineActionMessage.value = null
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

    fun forceOverlayScan() {
        SessionStateBus.sendCommand(OverlayCommand.ForceScan)
    }

    fun runTestTranslation(sourceText: String) {
        val trimmed = sourceText.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            _liveTestState.value = LiveTestUiState.Loading
            val current = settings.value
            val outcome = translationEngine.translateBatch(
                inputs = listOf(TranslationInput("preview", trimmed)),
                settings = current,
                gamePackage = current.lastSelectedPackage,
                gameName = current.lastSelectedAppName
            )
            val result = outcome.results["preview"]
            _liveTestState.value = when {
                result != null -> LiveTestUiState.Success(
                    sourceText = result.sourceText,
                    translatedText = result.translatedText,
                    latencyMs = outcome.latencyMs,
                    fromCache = result.fromCache,
                    isOffline = result.isOffline,
                    engineLabel = result.engineLabel,
                    isRtl = result.isRtl
                )
                outcome.status == ConnectionStatus.OFFLINE_NO_MODEL ->
                    LiveTestUiState.Error(outcome.errorMessage ?: "Offline and no model installed.")
                else ->
                    LiveTestUiState.Error(outcome.errorMessage ?: "All translation providers failed.")
            }
        }
    }
}
