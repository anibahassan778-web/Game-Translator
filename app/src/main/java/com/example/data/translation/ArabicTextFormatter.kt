package com.example.data.translation

import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import java.util.Locale

/**
 * Ensures Arabic text renders with proper RTL direction, connected letter shaping,
 * clean punctuation placement, and properly isolated embedded Latin/numeric tokens
 * (such as "+50 HP", "Lv. 12", or character names).
 */
object ArabicTextFormatter {
    private val arabicLocale = Locale("ar")
    private val bidiFormatter: BidiFormatter by lazy {
        BidiFormatter.getInstance(arabicLocale)
    }

    // Matches embedded Latin words, game stats, or numbers (e.g., "HP", "Lv. 12", "+250", "XP")
    private val ltrRunRegex = Regex("([+\\-]?[A-Za-z0-9][A-Za-z0-9_+\\-./:%]*(\\s+[+\\-]?[A-Za-z0-9_+\\-./:%]+)*)")

    private const val RLM = "\u200F"
    private const val LRI = "\u2066"
    private const val PDI = "\u2069"
    private const val RLI = "\u2067"

    fun formatForRtlDisplay(rawArabic: String): String {
        val cleaned = rawArabic
            .replace("\u200B", "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""

        // Wrap embedded English proper nouns / game stat tokens in Unicode LRI...PDI isolates
        // so surrounding Arabic punctuation and word order never flip.
        val withIsolatedLtr = ltrRunRegex.replace(cleaned) { match ->
            "$LRI${match.value}$PDI"
        }

        // Wrap overall string with RTL directionality via BidiFormatter and prefix RLM
        val wrapped = bidiFormatter.unicodeWrap(
            withIsolatedLtr,
            TextDirectionHeuristicsCompat.RTL
        )

        return if (wrapped.startsWith(RLM) || wrapped.startsWith(RLI)) {
            wrapped
        } else {
            "$RLM$wrapped"
        }
    }

    fun normalizeSourceKey(text: String): String {
        return text
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.US)
    }
}
