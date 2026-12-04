package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.CustomApiConfig
import com.example.model.OverlayPositionMode
import com.example.model.PerformanceMode
import com.example.model.TranslationProviderId
import com.example.model.TranslatorSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.translatorDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "translator_settings"
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val PERFORMANCE_MODE = stringPreferencesKey("performance_mode")
        val OVERLAY_POSITION_MODE = stringPreferencesKey("overlay_position_mode")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val BACKGROUND_OPACITY = floatPreferencesKey("background_opacity")
        val AUTO_LAUNCH_GAME = booleanPreferencesKey("auto_launch_game")
        val ADAPTIVE_THROTTLING = booleanPreferencesKey("adaptive_throttling")
        val SHOW_ORIGINAL_HINT = booleanPreferencesKey("show_original_hint")
        val LOCK_OVERLAY_POSITION = booleanPreferencesKey("lock_overlay_position")
        val LAST_SELECTED_PACKAGE = stringPreferencesKey("last_selected_package")
        val LAST_SELECTED_APP_NAME = stringPreferencesKey("last_selected_app_name")

        val SOURCE_LANG = stringPreferencesKey("source_language_code")
        val TARGET_LANG = stringPreferencesKey("target_language_code")
        val PREFERRED_PROVIDER = stringPreferencesKey("preferred_provider")
        val ENABLE_GOOGLE_FALLBACK = booleanPreferencesKey("enable_google_fallback")
        val LIBRE_URL = stringPreferencesKey("libre_translate_url")
        val LIBRE_KEY = stringPreferencesKey("libre_translate_api_key")
        val CUSTOM_URL = stringPreferencesKey("custom_endpoint_url")
        val CUSTOM_KEY = stringPreferencesKey("custom_api_key")
        val MYMEMORY_EMAIL = stringPreferencesKey("mymemory_email")
        val GOOGLE_CLOUD_KEY = stringPreferencesKey("google_cloud_api_key")
    }

    val settingsFlow: Flow<TranslatorSettings> = context.translatorDataStore.data.map { prefs ->
        TranslatorSettings(
            performanceMode = prefs[Keys.PERFORMANCE_MODE]
                ?.let { runCatching { PerformanceMode.valueOf(it) }.getOrNull() }
                ?: PerformanceMode.BALANCED,
            overlayPositionMode = prefs[Keys.OVERLAY_POSITION_MODE]
                ?.let { runCatching { OverlayPositionMode.valueOf(it) }.getOrNull() }
                ?: OverlayPositionMode.FOLLOW_ORIGINAL,
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 16f).coerceIn(12f, 28f),
            backgroundOpacity = (prefs[Keys.BACKGROUND_OPACITY] ?: 0.80f).coerceIn(0.25f, 0.95f),
            autoLaunchGame = prefs[Keys.AUTO_LAUNCH_GAME] ?: true,
            adaptiveThrottling = prefs[Keys.ADAPTIVE_THROTTLING] ?: true,
            showOriginalHint = prefs[Keys.SHOW_ORIGINAL_HINT] ?: false,
            lockOverlayPosition = prefs[Keys.LOCK_OVERLAY_POSITION] ?: false,
            lastSelectedPackage = prefs[Keys.LAST_SELECTED_PACKAGE] ?: "",
            lastSelectedAppName = prefs[Keys.LAST_SELECTED_APP_NAME] ?: "",
            sourceLanguageCode = prefs[Keys.SOURCE_LANG] ?: "auto",
            targetLanguageCode = prefs[Keys.TARGET_LANG] ?: "ar",
            preferredProvider = prefs[Keys.PREFERRED_PROVIDER]
                ?.let { runCatching { TranslationProviderId.valueOf(it) }.getOrNull() }
                ?: TranslationProviderId.AUTO,
            enableGoogleTranslateFallback = prefs[Keys.ENABLE_GOOGLE_FALLBACK] ?: true,
            customApiConfig = CustomApiConfig(
                libreTranslateUrl = prefs[Keys.LIBRE_URL] ?: "https://libretranslate.com",
                libreTranslateApiKey = prefs[Keys.LIBRE_KEY] ?: "",
                customEndpointUrl = prefs[Keys.CUSTOM_URL] ?: "",
                customApiKey = prefs[Keys.CUSTOM_KEY] ?: "",
                myMemoryEmail = prefs[Keys.MYMEMORY_EMAIL] ?: "",
                googleCloudApiKey = prefs[Keys.GOOGLE_CLOUD_KEY] ?: ""
            )
        )
    }

    suspend fun updatePerformanceMode(mode: PerformanceMode) {
        context.translatorDataStore.edit { it[Keys.PERFORMANCE_MODE] = mode.name }
    }

    suspend fun updateOverlayPositionMode(mode: OverlayPositionMode) {
        context.translatorDataStore.edit { it[Keys.OVERLAY_POSITION_MODE] = mode.name }
    }

    suspend fun updateFontSize(sizeSp: Float) {
        context.translatorDataStore.edit { it[Keys.FONT_SIZE_SP] = sizeSp.coerceIn(12f, 28f) }
    }

    suspend fun updateBackgroundOpacity(opacity: Float) {
        context.translatorDataStore.edit { it[Keys.BACKGROUND_OPACITY] = opacity.coerceIn(0.25f, 0.95f) }
    }

    suspend fun updateAutoLaunchGame(enabled: Boolean) {
        context.translatorDataStore.edit { it[Keys.AUTO_LAUNCH_GAME] = enabled }
    }

    suspend fun updateAdaptiveThrottling(enabled: Boolean) {
        context.translatorDataStore.edit { it[Keys.ADAPTIVE_THROTTLING] = enabled }
    }

    suspend fun updateShowOriginalHint(enabled: Boolean) {
        context.translatorDataStore.edit { it[Keys.SHOW_ORIGINAL_HINT] = enabled }
    }

    suspend fun updateLockOverlayPosition(locked: Boolean) {
        context.translatorDataStore.edit { it[Keys.LOCK_OVERLAY_POSITION] = locked }
    }

    suspend fun saveSelectedGame(packageName: String, appName: String) {
        context.translatorDataStore.edit {
            it[Keys.LAST_SELECTED_PACKAGE] = packageName
            it[Keys.LAST_SELECTED_APP_NAME] = appName
        }
    }

    suspend fun updateLanguagePair(sourceCode: String, targetCode: String) {
        context.translatorDataStore.edit {
            it[Keys.SOURCE_LANG] = sourceCode
            it[Keys.TARGET_LANG] = targetCode
        }
    }

    suspend fun updatePreferredProvider(provider: TranslationProviderId) {
        context.translatorDataStore.edit { it[Keys.PREFERRED_PROVIDER] = provider.name }
    }

    suspend fun updateEnableGoogleFallback(enabled: Boolean) {
        context.translatorDataStore.edit { it[Keys.ENABLE_GOOGLE_FALLBACK] = enabled }
    }

    suspend fun updateCustomApiConfig(config: CustomApiConfig) {
        context.translatorDataStore.edit {
            it[Keys.LIBRE_URL] = config.libreTranslateUrl.trim()
            it[Keys.LIBRE_KEY] = config.libreTranslateApiKey.trim()
            it[Keys.CUSTOM_URL] = config.customEndpointUrl.trim()
            it[Keys.CUSTOM_KEY] = config.customApiKey.trim()
            it[Keys.MYMEMORY_EMAIL] = config.myMemoryEmail.trim()
            it[Keys.GOOGLE_CLOUD_KEY] = config.googleCloudApiKey.trim()
        }
    }
}
