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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.translation.ArabicTextFormatter
import com.example.data.translation.LanguageCatalog
import com.example.model.CustomApiConfig
import com.example.model.OverlayPositionMode
import com.example.model.PerformanceMode
import com.example.model.TranslatorSettings
import com.example.ui.components.TranslatedTextSurface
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
    onGoogleFallbackChange: (Boolean) -> Unit,
    onSaveCustomApiConfig: (CustomApiConfig) -> Unit,
    onSyncProviderLanguages: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val targetLang = remember(settings.targetLanguageCode) {
        LanguageCatalog.findByCode(settings.targetLanguageCode)
    }
    val isRtl = targetLang?.isRtl ?: ArabicTextFormatter.isRtlLanguage(settings.targetLanguageCode)
    val previewSample = remember(settings.targetLanguageCode) {
        when (LanguageCatalog.normalizeLangCode(settings.targetLanguageCode)) {
            "ar" -> ArabicTextFormatter.formatForDisplay("اضغط [X] لصد هجوم الظل (+45 XP)", "ar")
            "fr" -> "Appuyez sur [X] pour parer l'attaque de l'ombre (+45 XP)"
            "es" -> "Pulsa [X] para bloquear el ataque sombrío (+45 XP)"
            "de" -> "Drücke [X], um den Schattenangriff zu parieren (+45 XP)"
            "ja" -> "[X]を押して影の攻撃をパリィ (+45 XP)"
            "en" -> "Press [X] to parry Eldric's shadow strike (+45 XP)"
            else -> ArabicTextFormatter.formatForDisplay(
                "Sample subtitle (${settings.targetLanguageCode.uppercase()}) +45 XP",
                settings.targetLanguageCode
            )
        }
    }

    var libreUrl by remember(settings.customApiConfig.libreTranslateUrl) {
        mutableStateOf(settings.customApiConfig.libreTranslateUrl)
    }
    var libreKey by remember(settings.customApiConfig.libreTranslateApiKey) {
        mutableStateOf(settings.customApiConfig.libreTranslateApiKey)
    }
    var customUrl by remember(settings.customApiConfig.customEndpointUrl) {
        mutableStateOf(settings.customApiConfig.customEndpointUrl)
    }
    var customKey by remember(settings.customApiConfig.customApiKey) {
        mutableStateOf(settings.customApiConfig.customApiKey)
    }
    var myMemoryEmail by remember(settings.customApiConfig.myMemoryEmail) {
        mutableStateOf(settings.customApiConfig.myMemoryEmail)
    }
    var googleCloudKey by remember(settings.customApiConfig.googleCloudApiKey) {
        mutableStateOf(settings.customApiConfig.googleCloudApiKey)
    }
    var savedBanner by remember { mutableStateOf<String?>(null) }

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

            // Live Overlay Preview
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
                            text = "OVERLAY PREVIEW (${targetLang?.nativeName ?: settings.targetLanguageCode.uppercase()})",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldPrimary
                        )
                        TranslatedTextSurface(
                            translatedText = previewSample,
                            isRtl = isRtl,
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

            // Multi-Engine & Custom API Endpoints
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
                            text = "MULTI-ENGINE & CUSTOM ENDPOINTS",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )

                        SettingSwitchRow(
                            title = "Optional Google Translate fallback",
                            subtitle = "Used only if offline models and open providers are unavailable",
                            checked = settings.enableGoogleTranslateFallback,
                            onCheckedChange = onGoogleFallbackChange,
                            tag = "switch_google_fallback"
                        )

                        OutlinedTextField(
                            value = libreUrl,
                            onValueChange = { libreUrl = it; savedBanner = null },
                            label = { Text("LibreTranslate / Argos Server URL") },
                            placeholder = { Text("https://libretranslate.com or http://192.168.1.10:5000") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_libre_url")
                        )

                        OutlinedTextField(
                            value = libreKey,
                            onValueChange = { libreKey = it; savedBanner = null },
                            label = { Text("LibreTranslate API Key (optional for self-hosted)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = customUrl,
                            onValueChange = { customUrl = it; savedBanner = null },
                            label = { Text("Custom REST Translation Endpoint URL") },
                            placeholder = { Text("https://your-translator.example.com/translate") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_custom_url")
                        )

                        OutlinedTextField(
                            value = customKey,
                            onValueChange = { customKey = it; savedBanner = null },
                            label = { Text("Custom Endpoint API Key (optional)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = myMemoryEmail,
                            onValueChange = { myMemoryEmail = it; savedBanner = null },
                            label = { Text("MyMemory Contact Email (raises free daily quota)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = googleCloudKey,
                            onValueChange = { googleCloudKey = it; savedBanner = null },
                            label = { Text("Google Cloud Translate v2 Key (optional)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (savedBanner != null) {
                            Text(
                                text = savedBanner!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldPrimary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onSyncProviderLanguages(libreUrl.trim())
                                    savedBanner = "Synced live languages from provider."
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sync_languages_button")
                            ) {
                                Text("Sync Languages")
                            }

                            Button(
                                onClick = {
                                    onSaveCustomApiConfig(
                                        CustomApiConfig(
                                            libreTranslateUrl = libreUrl.trim().ifBlank { "https://libretranslate.com" },
                                            libreTranslateApiKey = libreKey.trim(),
                                            customEndpointUrl = customUrl.trim(),
                                            customApiKey = customKey.trim(),
                                            myMemoryEmail = myMemoryEmail.trim(),
                                            googleCloudApiKey = googleCloudKey.trim()
                                        )
                                    )
                                    savedBanner = "Endpoint configuration saved."
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_endpoints_button")
                            ) {
                                Text("Save Endpoints")
                            }
                        }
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
                            title = "Show original source hint",
                            subtitle = "Displays captured source text underneath translated subtitle",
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
                        Text("Active Engine: ${settings.preferredProvider.displayName}")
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
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
