package com.example.model

enum class PerformanceMode(
    val displayName: String,
    val shortLabel: String,
    val description: String,
    val baseIntervalMs: Long,
    val captureScale: Float,
    val maxRegionsPerFrame: Int
) {
    ULTRA_PERFORMANCE(
        displayName = "Ultra Performance",
        shortLabel = "Ultra FPS",
        description = "Minimal CPU & RAM usage. 1.4s sampling, 50% capture scale, built for Galaxy A12 / 2-4 GB devices.",
        baseIntervalMs = 1400L,
        captureScale = 0.50f,
        maxRegionsPerFrame = 4
    ),
    BALANCED(
        displayName = "Balanced",
        shortLabel = "Balanced",
        description = "Smart 850ms sampling with region diffing and adaptive throttling.",
        baseIntervalMs = 850L,
        captureScale = 0.65f,
        maxRegionsPerFrame = 6
    ),
    FAST_TRANSLATION(
        displayName = "Fast Translation",
        shortLabel = "Fast OCR",
        description = "450ms high-responsiveness sampling; auto-throttles if device temperature or RAM pressure rises.",
        baseIntervalMs = 450L,
        captureScale = 0.75f,
        maxRegionsPerFrame = 8
    )
}

enum class OverlayPositionMode(val displayName: String) {
    FOLLOW_ORIGINAL("Follow Original Text"),
    BOTTOM_SUBTITLE("Anchored Subtitle Bar"),
    TOP_SUBTITLE("Top Banner")
}

enum class TranslationProviderId(
    val displayName: String,
    val shortLabel: String,
    val quotaDisclosure: String
) {
    AUTO(
        displayName = "Auto (Offline First + Multi-Engine)",
        shortLabel = "Auto",
        quotaDisclosure = "Uses installed offline models first; fails over across MyMemory, LibreTranslate, Google, and Gemini."
    ),
    OFFLINE_ONLY(
        displayName = "Offline Models Only",
        shortLabel = "Offline",
        quotaDisclosure = "Zero network requests. Requires downloaded language model for the selected pair (or EN pivot)."
    ),
    MY_MEMORY(
        displayName = "MyMemory API",
        shortLabel = "MyMemory",
        quotaDisclosure = "Free tier has a daily character quota (~5,000 chars/day anonymous, ~50,000 with email)."
    ),
    LIBRE_TRANSLATE(
        displayName = "LibreTranslate (Open Source)",
        shortLabel = "LibreTranslate",
        quotaDisclosure = "Official hosted servers require an API key; self-hosted / local Argos instances are unmetered."
    ),
    GOOGLE_TRANSLATE(
        displayName = "Google Translate (Optional)",
        shortLabel = "Google",
        quotaDisclosure = "Optional fallback provider; subject to rate limits or Cloud Translation API key quotas."
    ),
    GEMINI_AI(
        displayName = "Firebase AI (Gemini)",
        shortLabel = "Gemini",
        quotaDisclosure = "Context-aware gaming localization; requires Firebase App Check attestation and rate limits apply."
    ),
    CUSTOM_API(
        displayName = "Custom API Endpoint",
        shortLabel = "Custom",
        quotaDisclosure = "Connects to your own LibreTranslate / Argos / custom REST translation server."
    )
}

enum class ServiceStatus(val label: String) {
    STOPPED("Idle"),
    STARTING("Starting"),
    ACTIVE("Live"),
    PAUSED("Paused"),
    PROTECTED_FALLBACK("Fallback"),
    ERROR("Attention")
}

enum class ConnectionStatus(val label: String) {
    IDLE("Ready"),
    READY("Connected"),
    OFFLINE_LOCAL("Offline Local"),
    TRANSLATING("Translating..."),
    CACHED_HIT("Memory Hit"),
    RETRYING("Failover..."),
    OFFLINE_NO_MODEL("Offline (No Model)"),
    ERROR("Provider Error")
}

data class SupportedLanguage(
    val code: String,
    val englishName: String,
    val nativeName: String,
    val isRtl: Boolean,
    val supportsOfflineNeural: Boolean = false
)

data class CustomApiConfig(
    val libreTranslateUrl: String = "https://libretranslate.com",
    val libreTranslateApiKey: String = "",
    val customEndpointUrl: String = "",
    val customApiKey: String = "",
    val myMemoryEmail: String = "",
    val googleCloudApiKey: String = ""
)

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isGame: Boolean,
    val versionName: String
)

data class OverlayTranslationItem(
    val id: String,
    val sourceText: String,
    val translatedText: String,
    val normX: Float,
    val normY: Float,
    val normWidth: Float,
    val normHeight: Float,
    val fromCache: Boolean,
    val isRtl: Boolean = true,
    val engineLabel: String = ""
)

data class TranslatorSettings(
    val performanceMode: PerformanceMode = PerformanceMode.BALANCED,
    val overlayPositionMode: OverlayPositionMode = OverlayPositionMode.FOLLOW_ORIGINAL,
    val fontSizeSp: Float = 16f,
    val backgroundOpacity: Float = 0.80f,
    val autoLaunchGame: Boolean = true,
    val adaptiveThrottling: Boolean = true,
    val showOriginalHint: Boolean = false,
    val lockOverlayPosition: Boolean = false,
    val lastSelectedPackage: String = "",
    val lastSelectedAppName: String = "",
    val sourceLanguageCode: String = "auto",
    val targetLanguageCode: String = "ar",
    val preferredProvider: TranslationProviderId = TranslationProviderId.AUTO,
    val enableGoogleTranslateFallback: Boolean = true,
    val customApiConfig: CustomApiConfig = CustomApiConfig()
)

enum class GamePresetProfile(
    val title: String,
    val subtitle: String,
    val performanceMode: PerformanceMode,
    val positionMode: OverlayPositionMode,
    val fontSizeSp: Float,
    val opacity: Float
) {
    RPG_DIALOGUE(
        title = "RPG Dialogue",
        subtitle = "Anchored subtitle bar · 17sp · Balanced",
        performanceMode = PerformanceMode.BALANCED,
        positionMode = OverlayPositionMode.BOTTOM_SUBTITLE,
        fontSizeSp = 17f,
        opacity = 0.86f
    ),
    ACTION_HUD(
        title = "Action & FPS",
        subtitle = "Ultra FPS saver · Follow text · 15sp",
        performanceMode = PerformanceMode.ULTRA_PERFORMANCE,
        positionMode = OverlayPositionMode.FOLLOW_ORIGINAL,
        fontSizeSp = 15f,
        opacity = 0.78f
    ),
    STRATEGY_BOARD(
        title = "Strategy & Cards",
        subtitle = "Fast OCR · Follow text · 16sp",
        performanceMode = PerformanceMode.FAST_TRANSLATION,
        positionMode = OverlayPositionMode.FOLLOW_ORIGINAL,
        fontSizeSp = 16f,
        opacity = 0.84f
    ),
    VISUAL_NOVEL(
        title = "Visual Novel",
        subtitle = "Fast OCR · Bottom bar · 18sp",
        performanceMode = PerformanceMode.FAST_TRANSLATION,
        positionMode = OverlayPositionMode.BOTTOM_SUBTITLE,
        fontSizeSp = 18f,
        opacity = 0.90f
    )
}

data class LiveSessionMetrics(
    val serviceStatus: ServiceStatus = ServiceStatus.STOPPED,
    val connectionStatus: ConnectionStatus = ConnectionStatus.IDLE,
    val activeGamePackage: String = "",
    val activeGameName: String = "",
    val activeSourceLang: String = "auto",
    val activeTargetLang: String = "ar",
    val activeEngineLabel: String = "Auto",
    val lastUsedOffline: Boolean = false,
    val lastErrorMessage: String? = null,
    val ocrLatencyMs: Long = 0L,
    val translationLatencyMs: Long = 0L,
    val cacheHits: Int = 0,
    val cloudTranslations: Int = 0,
    val offlineTranslations: Int = 0,
    val skippedIdenticalFrames: Int = 0,
    val effectiveIntervalMs: Long = 850L,
    val isThermalThrottled: Boolean = false,
    val isLowMemoryThrottled: Boolean = false,
    val isFallbackMode: Boolean = false,
    val overlayVisible: Boolean = true,
    val isPaused: Boolean = false,
    val focusRegionEnabled: Boolean = false,
    val activeTranslations: List<OverlayTranslationItem> = emptyList()
)
