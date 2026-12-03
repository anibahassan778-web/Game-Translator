package com.example.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.translation.ArabicTextFormatter
import com.example.model.OverlayPositionMode
import com.example.model.PerformanceMode
import com.example.model.TranslatorSettings
import com.example.ui.components.ArabicTextSurface
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: TranslatorSettings,
    deviceRamGb: String,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    onFontSizeChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onPositionModeChange: (OverlayPositionMode) -> Unit,
    onPerformanceModeChange: (PerformanceMode) -> Unit,
    onAutoLaunchChange: (Boolean) -> Unit,
    onAdaptiveThrottlingChange: (Boolean) -> Unit,
    onShowOriginalHintChange: (Boolean) -> Unit,
    onLockOverlayChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val previewArabic = ArabicTextFormatter.formatForRtlDisplay(
        "اضغط [X] لصد هجوم الظل (+45 XP)"
    )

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
            item {
                Text(
                    text = "Overlay & Engine Settings",
                    style = MaterialTheme.typography.headlineMedium
                )
            }

            // Live Arabic Preview
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "ARABIC OVERLAY PREVIEW",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldPrimary
                        )
                        ArabicTextSurface(
                            arabicText = previewArabic,
                            fontSizeSp = settings.fontSizeSp,
                            backgroundOpacity = settings.backgroundOpacity
                        )

                        Text(
                            text = "Font Size: ${settings.fontSizeSp.roundToInt()} sp",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.fontSizeSp,
                            onValueChange = onFontSizeChange,
                            valueRange = 12f..28f,
                            modifier = Modifier.testTag("font_size_slider")
                        )

                        Text(
                            text = "Background Opacity: ${(settings.backgroundOpacity * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.backgroundOpacity,
                            onValueChange = onOpacityChange,
                            valueRange = 0.25f..0.95f,
                            modifier = Modifier.testTag("opacity_slider")
                        )
                    }
                }
            }

            // Overlay Positioning Mode
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "TRANSLATION POSITION",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OverlayPositionMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPositionModeChange(mode) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.overlayPositionMode == mode,
                                    onClick = { onPositionModeChange(mode) }
                                )
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }
            }

            // Behavior Toggles
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "GAMEPLAY & PERFORMANCE",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )
                        SettingSwitchRow(
                            title = "Auto-launch game on start",
                            subtitle = "Opens the selected game immediately after starting overlay",
                            checked = settings.autoLaunchGame,
                            onCheckedChange = onAutoLaunchChange,
                            tag = "switch_auto_launch"
                        )
                        SettingSwitchRow(
                            title = "Adaptive thermal & RAM throttling",
                            subtitle = "Automatically reduces OCR frequency when RAM is low or device warms up",
                            checked = settings.adaptiveThrottling,
                            onCheckedChange = onAdaptiveThrottlingChange,
                            tag = "switch_adaptive_throttle"
                        )
                        SettingSwitchRow(
                            title = "Show English source hint",
                            subtitle = "Displays original English phrase underneath Arabic subtitle",
                            checked = settings.showOriginalHint,
                            onCheckedChange = onShowOriginalHintChange,
                            tag = "switch_show_original"
                        )
                        SettingSwitchRow(
                            title = "Lock control bubble position",
                            subtitle = "Prevents accidental dragging during fast gameplay",
                            checked = settings.lockOverlayPosition,
                            onCheckedChange = onLockOverlayChange,
                            tag = "switch_lock_overlay"
                        )
                    }
                }
            }

            // Device & Compatibility Diagnostics
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "DEVICE DIAGNOSTICS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Android API: ${Build.VERSION.SDK_INT} (Android ${Build.VERSION.RELEASE})")
                        Text("System RAM: $deviceRamGb")
                        Text("Overlay Permission: ${if (hasOverlayPermission) "Granted" else "Missing"}")
                        Text("Notification Permission: ${if (hasNotificationPermission) "Granted" else "Missing"}")
                        Text(
                            text = "Active Profile: ${settings.performanceMode.displayName}",
                            color = EmeraldPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
