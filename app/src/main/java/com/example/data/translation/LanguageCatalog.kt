package com.example.data.translation

import android.text.TextUtils
import android.util.Log
import android.view.View
import com.example.model.SupportedLanguage
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Dynamic multilingual registry backed by ML Kit's 59 neural languages,
 * native locale names, RTL script detection, and runtime provider language discovery.
 */
object LanguageCatalog {
    private const val TAG = "LanguageCatalog"
    const val AUTO_DETECT = "auto"

    private val priorityOrder = listOf(
        "ar", "en", "fr", "es", "de", "ja", "ko", "zh", "ru",
        "tr", "pt", "it", "fa", "ur", "he", "hi", "id", "pl", "uk", "nl", "vi", "th"
    )

    private val baseOfflineCodes: Set<String> by lazy {
        TranslateLanguage.getAllLanguages().toSet()
    }

    private val initialLanguages: List<SupportedLanguage> by lazy {
        val codes = LinkedHashSet<String>().apply {
            addAll(priorityOrder)
            addAll(baseOfflineCodes)
        }
        codes.map { code -> buildLanguageDescriptor(code, supportsOffline = code in baseOfflineCodes) }
            .sortedWith(
                compareBy<SupportedLanguage> {
                    val idx = priorityOrder.indexOf(it.code)
                    if (idx >= 0) idx else Int.MAX_VALUE
                }.thenBy { it.englishName }
            )
    }

    private val _languages = MutableStateFlow(initialLanguages)
    val languages: StateFlow<List<SupportedLanguage>> = _languages.asStateFlow()

    private val languageIdentifier by lazy {
        val options = LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.45f)
            .build()
        LanguageIdentification.getClient(options)
    }

    fun getAll(): List<SupportedLanguage> = _languages.value

    fun findByCode(code: String): SupportedLanguage? {
        if (code == AUTO_DETECT) {
            return SupportedLanguage(
                code = AUTO_DETECT,
                englishName = "Auto Detect",
                nativeName = "Auto Detect",
                isRtl = false,
                supportsOfflineNeural = false
            )
        }
        val normalized = normalizeLangCode(code)
        return _languages.value.firstOrNull { it.code == normalized }
            ?: buildLanguageDescriptor(normalized, normalized in baseOfflineCodes)
    }

    fun mergeDynamicLanguages(discovered: List<Pair<String, String>>) {
        if (discovered.isEmpty()) return
        val existingByCode = _languages.value.associateBy { it.code }.toMutableMap()
        var added = false
        for ((rawCode, rawName) in discovered) {
            val code = normalizeLangCode(rawCode)
            if (code.isBlank() || code == AUTO_DETECT || existingByCode.containsKey(code)) continue
            val built = buildLanguageDescriptor(
                code = code,
                supportsOffline = code in baseOfflineCodes,
                fallbackEnglishName = rawName
            )
            existingByCode[code] = built
            added = true
        }
        if (added) {
            _languages.value = existingByCode.values.sortedWith(
                compareBy<SupportedLanguage> {
                    val idx = priorityOrder.indexOf(it.code)
                    if (idx >= 0) idx else Int.MAX_VALUE
                }.thenBy { it.englishName }
            )
        }
    }

    fun normalizeLangCode(code: String): String {
        val lower = code.trim().lowercase(Locale.US)
        return when {
            lower == "auto" -> AUTO_DETECT
            lower.startsWith("zh") -> "zh"
            lower == "iw" -> "he"
            lower.contains("-") -> lower.substringBefore("-")
            lower.contains("_") -> lower.substringBefore("_")
            else -> lower
        }
    }

    fun toMlKitLanguageCode(code: String): String? {
        val norm = normalizeLangCode(code)
        return TranslateLanguage.fromLanguageTag(norm)
    }

    fun detectScriptHint(text: String): String? {
        var hasHiraganaKatakana = false
        var hasHangul = false
        var hasCjk = false
        var hasArabic = false
        var hasPersianOrUrduSpecific = false
        var hasCyrillic = false
        var hasUkrainianSpecific = false
        var hasHebrew = false
        var hasThai = false
        var hasDevanagari = false
        var hasGreek = false

        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF -> hasHiraganaKatakana = true
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> hasHangul = true
                code in 0x4E00..0x9FFF -> hasCjk = true
                code in 0x0600..0x06FF -> {
                    hasArabic = true
                    if (ch == 'پ' || ch == 'چ' || ch == 'ژ' || ch == 'گ') {
                        hasPersianOrUrduSpecific = true
                    }
                }
                code in 0x0400..0x04FF -> {
                    hasCyrillic = true
                    if (ch == 'і' || ch == 'ї' || ch == 'є' || ch == 'ґ' || ch == 'І' || ch == 'Ї') {
                        hasUkrainianSpecific = true
                    }
                }
                code in 0x0590..0x05FF -> hasHebrew = true
                code in 0x0E00..0x0E7F -> hasThai = true
                code in 0x0900..0x097F -> hasDevanagari = true
                code in 0x0370..0x03FF -> hasGreek = true
            }
        }

        return when {
            hasHiraganaKatakana -> "ja"
            hasHangul -> "ko"
            hasCjk -> "zh"
            hasHebrew -> "he"
            hasThai -> "th"
            hasDevanagari -> "hi"
            hasGreek -> "el"
            hasArabic && !hasPersianOrUrduSpecific -> "ar"
            hasCyrillic -> if (hasUkrainianSpecific) "uk" else "ru"
            else -> null
        }
    }

    suspend fun detectLanguageOnDevice(text: String): String? {
        val sample = text.trim()
        if (sample.length < 2) return null

        val scriptHint = detectScriptHint(sample)
        // Unambiguous non-Latin scripts resolve in <0.01ms even for 2-char UI labels
        if (scriptHint in setOf("ja", "ko", "zh", "he", "th", "hi", "el")) {
            return scriptHint
        }

        val mlDetected = suspendCancellableCoroutine<String?> { cont ->
            languageIdentifier.identifyLanguage(sample)
                .addOnSuccessListener { detected ->
                    val code = if (detected == "und") null else normalizeLangCode(detected)
                    if (cont.isActive) cont.resume(code)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Language ID failed", e)
                    if (cont.isActive) cont.resume(null)
                }
        }
        return mlDetected ?: scriptHint
    }

    private fun buildLanguageDescriptor(
        code: String,
        supportsOffline: Boolean,
        fallbackEnglishName: String? = null
    ): SupportedLanguage {
        val locale = Locale.forLanguageTag(code)
        val english = locale.getDisplayLanguage(Locale.ENGLISH)
            .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?: fallbackEnglishName?.takeIf { it.isNotBlank() }
            ?: code.uppercase(Locale.US)
        val nativeRaw = locale.getDisplayLanguage(locale)
            .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?: english
        val nativeName = nativeRaw.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(locale) else it.toString()
        }
        val isRtl = ArabicTextFormatter.isRtlLanguage(code) ||
            TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL

        return SupportedLanguage(
            code = code,
            englishName = english.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString()
            },
            nativeName = nativeName,
            isRtl = isRtl,
            supportsOfflineNeural = supportsOffline
        )
    }
}
