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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ConnectionStatus
import com.example.model.LiveSessionMetrics
import com.example.model.PerformanceMode
import com.example.model.ServiceStatus
import com.example.model.TranslatorSettings
import com.example.ui.LiveTestUiState
import com.example.ui.components.AppIconImage
import com.example.ui.components.ArabicTextSurface
import com.example.ui.components.GameTranslatorLogo
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary

@Composable
fun HomeScreen(
    settings: TranslatorSettings,
    metrics: LiveSessionMetrics,
    selectedGameIcon: Drawable?,
    selectedGameCachedCount: Int,
    hasOverlayPermission: Boolean,
    liveTestState: LiveTestUiState,
    onSelectGameClick: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onStartTranslationClick: () -> Unit,
    onStartFallbackOnlyClick: () -> Unit,
    onStopTranslationClick: () -> Unit,
    onTogglePauseClick: () -> Unit,
    onToggleVisibilityClick: () -> Unit,
    onPerformanceModeSelected: (PerformanceMode) -> Unit,
    onRunTestTranslation: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isRunning = metrics.serviceStatus != ServiceStatus.STOPPED
    var samplePhrase by remember {
        mutableStateOf("Press [X] to parry Eldric's shadow strike (+45 XP)")
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Header with Logo + Live Engine Status
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GameTranslatorLogo(size = 44.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Game Translator",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Zero-lag real-time overlay",
                                style = MaterialTheme.typography.bodyMedium,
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
                    StatusPill(label = metrics.serviceStatus.label, accentColor = pillColor)
                }
            }

            // 2. Overlay Permission Prompt (if not yet granted)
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
                                    text = "Grant floating window permission so Arabic subtitles appear above your game.",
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

            // 3. Selected Game Card
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "TARGET GAME",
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
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (settings.lastSelectedPackage.isNotBlank()) {
                                AppIconImage(
                                    drawable = selectedGameIcon,
                                    contentDescription = settings.lastSelectedAppName,
                                    size = 52.dp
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
                                        .size(52.dp)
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
                                        text = "No Game Selected",
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                    Text(
                                        text = "Pick an installed game or translate any screen",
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
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (settings.lastSelectedPackage.isBlank()) "Select" else "Change")
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Language Pair Strip
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Translate,
                                        contentDescription = null,
                                        tint = CyanSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "English",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "to",
                                        tint = EmeraldPrimary,
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp)
                                            .size(18.dp)
                                    )
                                    Text(
                                        text = "العربية (Arabic)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = EmeraldPrimary
                                    )
                                }
                                Text(
                                    text = "Gaming Context",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
                        onStop = onStopTranslationClick
                    )
                }
            }

            // 5. Performance Mode Selector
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

            // 6. Live Game Dialogue Translation Verifier (real Firebase AI Logic + Arabic RTL rendering)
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
                        Text(
                            text = "LIVE ENGINE & ARABIC RENDERING TEST",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )
                        OutlinedTextField(
                            value = samplePhrase,
                            onValueChange = { samplePhrase = it },
                            label = { Text("Sample English game dialogue or UI text") },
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
                                ArabicTextSurface(
                                    arabicText = liveTestState.arabicText,
                                    fontSizeSp = settings.fontSizeSp,
                                    backgroundOpacity = settings.backgroundOpacity
                                )
                                Text(
                                    text = if (liveTestState.fromCache) {
                                        "Resolved from Translation Memory (< 1ms)"
                                    } else {
                                        "Translated via Firebase AI Logic in ${liveTestState.latencyMs}ms"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldPrimary
                                )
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
private fun LiveSessionCard(
    metrics: LiveSessionMetrics,
    onTogglePause: () -> Unit,
    onToggleVisibility: () -> Unit,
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
                Text(
                    text = "LIVE SESSION TELEMETRY",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldPrimary
                )
                Text(
                    text = metrics.connectionStatus.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (metrics.connectionStatus == ConnectionStatus.ERROR) CrimsonError else CyanSecondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryMetricTile("OCR", "${metrics.ocrLatencyMs}ms", Modifier.weight(1f))
                TelemetryMetricTile("Translate", "${metrics.translationLatencyMs}ms", Modifier.weight(1f))
                TelemetryMetricTile("Cache Hits", "${metrics.cacheHits}", Modifier.weight(1f))
                TelemetryMetricTile("Skipped", "${metrics.skippedIdenticalFrames}", Modifier.weight(1f))
            }

            AnimatedVisibility(visible = metrics.isThermalThrottled || metrics.isLowMemoryThrottled || metrics.isFallbackMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (metrics.isFallbackMode) {
                        StatusPill("Protected Fallback Mode", AmberWarning)
                    }
                    if (metrics.isThermalThrottled) {
                        StatusPill("Thermal Throttle (${metrics.effectiveIntervalMs}ms)", AmberWarning)
                    }
                    if (metrics.isLowMemoryThrottled) {
                        StatusPill("Low-RAM Saver", CyanSecondary)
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
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pause_resume_button")
                ) {
                    Icon(
                        imageVector = if (metrics.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (metrics.isPaused) "Resume" else "Pause")
                }

                FilledTonalButton(
                    onClick = onToggleVisibility,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("toggle_visibility_button")
                ) {
                    Icon(
                        imageVector = if (metrics.overlayVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (metrics.overlayVisible) "Hide" else "Show")
                }

                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("stop_translation_button")
                ) {
                    Icon(imageVector = Icons.Rounded.Stop, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Stop")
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
