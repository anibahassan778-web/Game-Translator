package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.offline.NeuralModelState
import com.example.data.offline.NeuralModelStatus
import com.example.data.translation.LanguageCatalog
import com.example.model.ConnectionStatus
import com.example.model.GamePresetProfile
import com.example.model.LiveSessionMetrics
import com.example.model.PerformanceMode
import com.example.model.ServiceStatus
import com.example.model.SupportedLanguage
import com.example.model.TranslationProviderId
import com.example.model.TranslatorSettings
import com.example.ui.LiveTestUiState
import com.example.ui.components.AppIconImage
import com.example.ui.components.GameTranslatorLogo
import com.example.ui.components.HudHeroContainer
import com.example.ui.components.StatusPill
import com.example.ui.components.TranslatedTextSurface
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary

@Composable
fun HomeScreen(
    settings: TranslatorSettings,
    metrics: LiveSessionMetrics,
    languages: List<SupportedLanguage>,
    neuralModelStates: Map<String, NeuralModelState>,
    selectedGameIcon: Drawable?,
    selectedGameCachedCount: Int,
    hasOverlayPermission: Boolean,
    deviceRamGb: String,
    liveTestState: LiveTestUiState,
    onSelectGameClick: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onLanguagePairSelected: (String, String) -> Unit,
    onSwapLanguages: () -> Unit,
    onProviderSelected: (TranslationProviderId) -> Unit,
    onOpenOfflineManagerClick: () -> Unit,
    onPresetSelected: (GamePresetProfile) -> Unit,
    onStartTranslationClick: () -> Unit,
    onStartFallbackOnlyClick: () -> Unit,
    onStopTranslationClick: () -> Unit,
    onTogglePauseClick: () -> Unit,
    onToggleVisibilityClick: () -> Unit,
    onForceScanClick: () -> Unit,
    onPerformanceModeSelected: (PerformanceMode) -> Unit,
    onRunTestTranslation: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isRunning = metrics.serviceStatus != ServiceStatus.STOPPED
    var samplePhrase by remember {
        mutableStateOf("Press [X] to parry Eldric's shadow strike (+45 XP)")
    }
    var pickingSourceLang by remember { mutableStateOf(false) }
    var pickingTargetLang by remember { mutableStateOf(false) }
    var pickingProvider by remember { mutableStateOf(false) }

    val sourceLang = remember(settings.sourceLanguageCode, languages) {
        LanguageCatalog.findByCode(settings.sourceLanguageCode)
    }
    val targetLang = remember(settings.targetLanguageCode, languages) {
        LanguageCatalog.findByCode(settings.targetLanguageCode)
    }

    val isOfflineReady = remember(settings.sourceLanguageCode, settings.targetLanguageCode, neuralModelStates) {
        val src = LanguageCatalog.normalizeLangCode(settings.sourceLanguageCode)
        val tgt = LanguageCatalog.normalizeLangCode(settings.targetLanguageCode)
        val tgtInstalled = neuralModelStates[tgt]?.status == NeuralModelStatus.INSTALLED
        if (src == LanguageCatalog.AUTO_DETECT) {
            tgtInstalled && neuralModelStates["en"]?.status == NeuralModelStatus.INSTALLED
        } else if (src == tgt) {
            true
        } else {
            val srcInstalled = neuralModelStates[src]?.status == NeuralModelStatus.INSTALLED
            val needsEnHub = src != "en" && tgt != "en"
            val hubInstalled = !needsEnHub || neuralModelStates["en"]?.status == NeuralModelStatus.INSTALLED
            srcInstalled && tgtInstalled && hubInstalled
        }
    }

    if (pickingSourceLang) {
        LanguagePickerDialog(
            title = "Select Source Language",
            includeAutoDetect = true,
            languages = languages,
            selectedCode = settings.sourceLanguageCode,
            neuralModelStates = neuralModelStates,
            onSelect = { code ->
                pickingSourceLang = false
                onLanguagePairSelected(code, settings.targetLanguageCode)
            },
            onDismiss = { pickingSourceLang = false }
        )
    }

    if (pickingTargetLang) {
        LanguagePickerDialog(
            title = "Select Target Language",
            includeAutoDetect = false,
            languages = languages,
            selectedCode = settings.targetLanguageCode,
            neuralModelStates = neuralModelStates,
            onSelect = { code ->
                pickingTargetLang = false
                onLanguagePairSelected(settings.sourceLanguageCode, code)
            },
            onDismiss = { pickingTargetLang = false }
        )
    }

    if (pickingProvider) {
        ProviderPickerDialog(
            selected = settings.preferredProvider,
            onSelect = {
                pickingProvider = false
                onProviderSelected(it)
            },
            onDismiss = { pickingProvider = false }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Tactical HUD Hero Header with Live Readiness Strip
            item {
                HudHeroContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                GameTranslatorLogo(size = 46.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Game Translator",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = "Zero-lag multi-engine & offline HUD",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            val pillColor = when (metrics.serviceStatus) {
                                ServiceStatus.ACTIVE -> EmeraldPrimary
                                ServiceStatus.PAUSED -> AmberWarning
                                ServiceStatus.PROTECTED_FALLBACK -> AmberWarning
                                ServiceStatus.ERROR -> CrimsonError
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            StatusPill(
                                label = metrics.serviceStatus.label,
                                accentColor = pillColor,
                                pulsing = metrics.serviceStatus == ServiceStatus.ACTIVE
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReadinessChip(
                                icon = Icons.Rounded.Layers,
                                text = if (hasOverlayPermission) "Overlay Ready" else "Grant Overlay",
                                accent = if (hasOverlayPermission) EmeraldPrimary else AmberWarning,
                                modifier = Modifier.weight(1f)
                            )
                            ReadinessChip(
                                icon = if (isOfflineReady) Icons.Rounded.OfflinePin else Icons.Rounded.Hub,
                                text = if (isOfflineReady) "Offline Ready" else settings.preferredProvider.shortLabel,
                                accent = if (isOfflineReady) EmeraldPrimary else CyanSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            ReadinessChip(
                                icon = Icons.Rounded.Memory,
                                text = deviceRamGb,
                                accent = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(0.75f)
                            )
                        }
                    }
                }
            }

            // 2. Overlay Permission Prompt
            if (!hasOverlayPermission) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = AmberWarning.copy(alpha = 0.12f)
                        ),
                        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = "Overlay permission required",
                                tint = AmberWarning
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Display Over Apps Required",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = "Grant floating window permission so translated subtitles appear above your game.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = onRequestOverlayPermission,
                                modifier = Modifier.testTag("grant_overlay_button")
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }
            }

            // 3. Target Game, Language Pair & Provider Card
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "TARGET GAME & LANGUAGES",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldPrimary
                            )
                            if (settings.lastSelectedPackage.isNotBlank()) {
                                Text(
                                    text = "$selectedGameCachedCount cached phrases",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (settings.lastSelectedPackage.isNotBlank()) {
                                AppIconImage(
                                    drawable = selectedGameIcon,
                                    contentDescription = settings.lastSelectedAppName,
                                    size = 50.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = settings.lastSelectedAppName.ifBlank { settings.lastSelectedPackage },
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = settings.lastSelectedPackage,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SportsEsports,
                                        contentDescription = "No game selected",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Any Active Screen",
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                    Text(
                                        text = "Pick an installed game or translate directly",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onSelectGameClick,
                                modifier = Modifier.testTag("select_game_button")
                            ) {
                                Text(if (settings.lastSelectedPackage.isBlank()) "Select" else "Change")
                            }
                        }

                        // Interactive Source <-> Target Language Picker Strip
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { pickingSourceLang = true }
                                            .testTag("source_language_button"),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                            Text(
                                                text = "FROM",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CyanSecondary
                                            )
                                            Text(
                                                text = sourceLang?.nativeName ?: settings.sourceLanguageCode.uppercase(),
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = sourceLang?.englishName ?: "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = onSwapLanguages,
                                        enabled = settings.sourceLanguageCode != LanguageCatalog.AUTO_DETECT,
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .size(48.dp)
                                            .testTag("swap_languages_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SwapHoriz,
                                            contentDescription = "Swap source and target languages",
                                            tint = if (settings.sourceLanguageCode == LanguageCatalog.AUTO_DETECT) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            } else {
                                                EmeraldPrimary
                                            }
                                        )
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { pickingTargetLang = true }
                                            .testTag("target_language_button"),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                            Text(
                                                text = "TO",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = EmeraldPrimary
                                            )
                                            Text(
                                                text = targetLang?.nativeName ?: settings.targetLanguageCode.uppercase(),
                                                style = MaterialTheme.typography.titleSmall,
                                                color = EmeraldPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = targetLang?.englishName ?: "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { pickingProvider = true }
                                            .padding(vertical = 4.dp, horizontal = 4.dp)
                                            .testTag("provider_selector_button"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Hub,
                                            contentDescription = "Translation engine",
                                            tint = CyanSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column {
                                            Text(
                                                text = "Engine: ${settings.preferredProvider.shortLabel}",
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                            Text(
                                                text = "Tap to switch provider",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    FilledTonalButton(
                                        onClick = onOpenOfflineManagerClick,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("offline_status_pill_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isOfflineReady) {
                                                Icons.Rounded.OfflinePin
                                            } else {
                                                Icons.Rounded.DownloadForOffline
                                            },
                                            contentDescription = null,
                                            tint = if (isOfflineReady) EmeraldPrimary else AmberWarning,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isOfflineReady) "Offline Ready" else "Get Offline Model",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Primary Action / Live Session Telemetry
            item {
                if (!isRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onStartTranslationClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .testTag("start_translation_button"),
                            shape = MaterialTheme.shapes.medium,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = Color(0xFF002116)
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (settings.autoLaunchGame && settings.lastSelectedPackage.isNotBlank()) {
                                    "Start Translation & Launch Game"
                                } else {
                                    "Start Real-Time Translation"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = onStartFallbackOnlyClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_fallback_button"),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Launch Quick-Translate Bubble Only (No Capture)")
                        }
                    }
                } else {
                    LiveSessionCard(
                        metrics = metrics,
                        onTogglePause = onTogglePauseClick,
                        onToggleVisibility = onToggleVisibilityClick,
                        onForceScan = onForceScanClick,
                        onStop = onStopTranslationClick
                    )
                }
            }

            // 5. 1-Tap Genre Presets
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "1-TAP GAME GENRE PRESETS",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanSecondary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(GamePresetProfile.entries) { preset ->
                            val isActive = settings.performanceMode == preset.performanceMode &&
                                settings.overlayPositionMode == preset.positionMode &&
                                kotlin.math.abs(settings.fontSizeSp - preset.fontSizeSp) < 0.6f
                            Surface(
                                modifier = Modifier
                                    .width(172.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onPresetSelected(preset) }
                                    .testTag("preset_${preset.name}"),
                                color = if (isActive) {
                                    EmeraldPrimary.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    width = if (isActive) 1.5.dp else 1.dp,
                                    color = if (isActive) EmeraldPrimary else MaterialTheme.colorScheme.outline
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = preset.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (isActive) EmeraldPrimary else MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = preset.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. Performance Mode Selector
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PERFORMANCE MODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (settings.adaptiveThrottling) "Adaptive Auto-Throttle ON" else "Fixed Interval",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )
                    }

                    PerformanceMode.entries.forEach { mode ->
                        val selected = settings.performanceMode == mode
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable { onPerformanceModeSelected(mode) }
                                .testTag("perf_mode_${mode.name}"),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) {
                                    EmeraldPrimary.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = when (mode) {
                                        PerformanceMode.ULTRA_PERFORMANCE -> Icons.Rounded.Shield
                                        PerformanceMode.BALANCED -> Icons.Rounded.Speed
                                        PerformanceMode.FAST_TRANSLATION -> Icons.Rounded.Bolt
                                    },
                                    contentDescription = mode.displayName,
                                    tint = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = mode.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = EmeraldPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 7. Live Multi-Engine & Rendering Test
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "LIVE ENGINE & SCRIPT TEST",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanSecondary
                            )
                            Text(
                                text = "${sourceLang?.code?.uppercase() ?: "AUTO"} → ${targetLang?.code?.uppercase() ?: "AR"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldPrimary
                            )
                        }
                        OutlinedTextField(
                            value = samplePhrase,
                            onValueChange = { samplePhrase = it },
                            label = { Text("Sample game dialogue or UI text") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_phrase_input"),
                            maxLines = 3
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = { onRunTestTranslation(samplePhrase) },
                                enabled = liveTestState !is LiveTestUiState.Loading && samplePhrase.isNotBlank(),
                                modifier = Modifier.testTag("run_test_translation_button")
                            ) {
                                if (liveTestState is LiveTestUiState.Loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text("Translate Now")
                            }
                        }

                        when (liveTestState) {
                            is LiveTestUiState.Success -> {
                                TranslatedTextSurface(
                                    translatedText = liveTestState.translatedText,
                                    isRtl = liveTestState.isRtl,
                                    fontSizeSp = settings.fontSizeSp,
                                    backgroundOpacity = settings.backgroundOpacity
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (liveTestState.isOffline) {
                                            Icons.Rounded.OfflinePin
                                        } else {
                                            Icons.Rounded.CloudDone
                                        },
                                        contentDescription = null,
                                        tint = EmeraldPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when {
                                            liveTestState.fromCache ->
                                                "Translation Memory (${liveTestState.engineLabel}) · ${liveTestState.latencyMs}ms"
                                            liveTestState.isOffline ->
                                                "Offline via ${liveTestState.engineLabel} · ${liveTestState.latencyMs}ms"
                                            else ->
                                                "Online via ${liveTestState.engineLabel} · ${liveTestState.latencyMs}ms"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldPrimary
                                    )
                                }
                            }
                            is LiveTestUiState.Error -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = CrimsonError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = liveTestState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = CrimsonError
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadinessChip(
    icon: ImageVector,
    text: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = accent.copy(alpha = 0.10f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LanguagePickerDialog(
    title: String,
    includeAutoDetect: Boolean,
    languages: List<SupportedLanguage>,
    selectedCode: String,
    neuralModelStates: Map<String, NeuralModelState>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, languages) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) languages
        else languages.filter {
            it.englishName.lowercase().contains(q) ||
                it.nativeName.lowercase().contains(q) ||
                it.code.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search 59+ languages...") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    if (includeAutoDetect && query.isBlank()) {
                        item {
                            val selected = selectedCode == LanguageCatalog.AUTO_DETECT
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelect(LanguageCatalog.AUTO_DETECT) }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = CyanSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Auto Detect",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Instant Unicode script + ML Kit ID",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = EmeraldPrimary
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }

                    items(filtered, key = { it.code }) { lang ->
                        val selected = LanguageCatalog.normalizeLangCode(selectedCode) == lang.code
                        val offlineInstalled = neuralModelStates[lang.code]?.status == NeuralModelStatus.INSTALLED
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelect(lang.code) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${lang.nativeName} (${lang.code.uppercase()})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.englishName + if (lang.isRtl) " · RTL" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (offlineInstalled) {
                                Icon(
                                    imageVector = Icons.Rounded.OfflinePin,
                                    contentDescription = "Offline model installed",
                                    tint = EmeraldPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = EmeraldPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun ProviderPickerDialog(
    selected: TranslationProviderId,
    onSelect: (TranslationProviderId) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Translation Engine") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(TranslationProviderId.entries) { provider ->
                    val isSelected = provider == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(provider) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelect(provider) }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = provider.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isSelected) EmeraldPrimary else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = provider.quotaDisclosure,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
private fun LiveSessionCard(
    metrics: LiveSessionMetrics,
    onTogglePause: () -> Unit,
    onToggleVisibility: () -> Unit,
    onForceScan: () -> Unit,
    onStop: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(listOf(EmeraldPrimary, CyanSecondary))
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "LIVE SESSION TELEMETRY",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldPrimary
                    )
                    Text(
                        text = "Engine: ${metrics.activeEngineLabel} · ${metrics.activeSourceLang.uppercase()} → ${metrics.activeTargetLang.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = metrics.connectionStatus.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = when (metrics.connectionStatus) {
                        ConnectionStatus.ERROR, ConnectionStatus.OFFLINE_NO_MODEL -> CrimsonError
                        ConnectionStatus.OFFLINE_LOCAL -> EmeraldPrimary
                        else -> CyanSecondary
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryMetricTile("OCR", "${metrics.ocrLatencyMs}ms", Modifier.weight(1f))
                TelemetryMetricTile("Translate", "${metrics.translationLatencyMs}ms", Modifier.weight(1f))
                TelemetryMetricTile("Offline", "${metrics.offlineTranslations}", Modifier.weight(1f))
                TelemetryMetricTile("Cached", "${metrics.cacheHits}", Modifier.weight(1f))
            }

            AnimatedVisibility(
                visible = metrics.lastUsedOffline || metrics.focusRegionEnabled ||
                    metrics.isThermalThrottled || metrics.isLowMemoryThrottled || metrics.isFallbackMode
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (metrics.lastUsedOffline) {
                        item { StatusPill("Offline Local", EmeraldPrimary) }
                    }
                    if (metrics.focusRegionEnabled) {
                        item { StatusPill("Focus Box Active", CyanSecondary) }
                    }
                    if (metrics.isFallbackMode) {
                        item { StatusPill("Protected Fallback", AmberWarning) }
                    }
                    if (metrics.isThermalThrottled) {
                        item { StatusPill("Thermal (${metrics.effectiveIntervalMs}ms)", AmberWarning) }
                    }
                    if (metrics.isLowMemoryThrottled) {
                        item { StatusPill("Low-RAM Saver", CyanSecondary) }
                    }
                }
            }

            metrics.lastErrorMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (metrics.isFallbackMode) AmberWarning else CrimsonError
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onTogglePause,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pause_resume_button")
                ) {
                    Icon(
                        imageVector = if (metrics.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (metrics.isPaused) "Resume" else "Pause", maxLines = 1)
                }

                FilledTonalButton(
                    onClick = onToggleVisibility,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("toggle_visibility_button")
                ) {
                    Icon(
                        imageVector = if (metrics.overlayVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (metrics.overlayVisible) "Hide" else "Show", maxLines = 1)
                }

                FilledTonalButton(
                    onClick = onForceScan,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .testTag("force_scan_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Scan screen now",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Scan", maxLines = 1)
                }

                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .testTag("stop_translation_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
