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
        description = "Minimal CPU & RAM usage. 1.4s sampling, 50% capture scale, protects game FPS on 2-3 GB devices.",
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

enum class ServiceStatus(val label: String) {
    STOPPED("Idle"),
    STARTING("Starting"),
    ACTIVE("Translating Live"),
    PAUSED("Paused"),
    PROTECTED_FALLBACK("Protected Fallback"),
    ERROR("Attention Needed")
}

enum class ConnectionStatus(val label: String) {
    IDLE("Ready"),
    READY("Connected"),
    TRANSLATING("Translating..."),
    CACHED_HIT("Memory Hit"),
    RETRYING("Retrying..."),
    OFFLINE("Offline (Cache Only)"),
    ERROR("Network Error")
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isGame: Boolean,
    val versionName: String
)

data class OverlayTranslationItem(
    val id: String,
    val sourceText: String,
    val arabicText: String,
    val normX: Float,
    val normY: Float,
    val normWidth: Float,
    val normHeight: Float,
    val fromCache: Boolean
)

data class TranslatorSettings(
    val performanceMode: PerformanceMode = PerformanceMode.BALANCED,
    val overlayPositionMode: OverlayPositionMode = OverlayPositionMode.FOLLOW_ORIGINAL,
    val fontSizeSp: Float = 16f,
    val backgroundOpacity: Float = 0.78f,
    val autoLaunchGame: Boolean = true,
    val adaptiveThrottling: Boolean = true,
    val showOriginalHint: Boolean = false,
    val lockOverlayPosition: Boolean = false,
    val lastSelectedPackage: String = "",
    val lastSelectedAppName: String = ""
)

data class LiveSessionMetrics(
    val serviceStatus: ServiceStatus = ServiceStatus.STOPPED,
    val connectionStatus: ConnectionStatus = ConnectionStatus.IDLE,
    val activeGamePackage: String = "",
    val activeGameName: String = "",
    val lastErrorMessage: String? = null,
    val ocrLatencyMs: Long = 0L,
    val translationLatencyMs: Long = 0L,
    val cacheHits: Int = 0,
    val cloudTranslations: Int = 0,
    val skippedIdenticalFrames: Int = 0,
    val effectiveIntervalMs: Long = 850L,
    val isThermalThrottled: Boolean = false,
    val isLowMemoryThrottled: Boolean = false,
    val isFallbackMode: Boolean = false,
    val overlayVisible: Boolean = true,
    val isPaused: Boolean = false,
    val activeTranslations: List<OverlayTranslationItem> = emptyList()
)
