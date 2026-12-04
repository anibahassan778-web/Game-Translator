package com.example.data.translation

import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import java.util.Locale

/**
 * Formats translated strings for clean rendering in both RTL (Arabic, Persian, Urdu, Hebrew)
 * and LTR scripts, isolating mixed Latin/numeric game stats (e.g., "+50 HP", "Lv. 12").
 */
object ArabicTextFormatter {
    private val rtlLocales = setOf("ar", "fa", "ur", "he", "iw")

    // Matches embedded Latin words, game stats, or numbers (e.g., "HP", "Lv. 12", "+250", "XP")
    private val ltrRunRegex =
        Regex("([+\\-]?[A-Za-z0-9][A-Za-z0-9_+\\-./:%]*(\\s+[+\\-]?[A-Za-z0-9_+\\-./:%]+)*)")

    private const val RLM = "\u200F"
    private const val LRI = "\u2066"
    private const val PDI = "\u2069"
    private const val RLI = "\u2067"

    fun isRtlLanguage(langCode: String): Boolean {
        val base = langCode.lowercase(Locale.US).substringBefore('-').substringBefore('_')
        return base in rtlLocales
    }

    fun formatForDisplay(rawText: String, targetLangCode: String = "ar"): String {
        val cleaned = rawText
            .replace("\u200B", "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""

        if (!isRtlLanguage(targetLangCode)) {
            return cleaned
        }

        val withIsolatedLtr = ltrRunRegex.replace(cleaned) { match ->
            "$LRI${match.value}$PDI"
        }

        val formatter = BidiFormatter.getInstance(Locale.forLanguageTag(targetLangCode))
        val wrapped = formatter.unicodeWrap(
            withIsolatedLtr,
            TextDirectionHeuristicsCompat.RTL
        )

        return if (wrapped.startsWith(RLM) || wrapped.startsWith(RLI)) {
            wrapped
        } else {
            "$RLM$wrapped"
        }
    }

    fun formatForRtlDisplay(rawArabic: String): String = formatForDisplay(rawArabic, "ar")

    fun normalizeSourceKey(text: String): String {
        return text
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.US)
    }
}
