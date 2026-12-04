package com.example

import com.example.data.translation.ArabicTextFormatter
import com.example.data.translation.LanguageCatalog
import com.example.model.PerformanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ArabicTextFormatterTest {
    @Test
    fun normalizeSourceKey_collapsesWhitespaceAndLowercases() {
        val key = ArabicTextFormatter.normalizeSourceKey("  Press   [X] to   Attack! ")
        assertEquals("press [x] to attack!", key)
    }

    @Test
    fun formatForRtlDisplay_isolatesMixedTokensAndAddsRlm() {
        val formatted = ArabicTextFormatter.formatForRtlDisplay("اضغط X لاستعادة +50 HP")
        assertTrue(formatted.startsWith("\u200F") || formatted.startsWith("\u2067"))
        assertTrue(formatted.contains("\u2066X\u2069"))
        assertTrue(formatted.contains("\u2066+50 HP\u2069"))
    }

    @Test
    fun formatForDisplay_keepsLtrTextCleanWithoutRtlMarkers() {
        val formattedFr = ArabicTextFormatter.formatForDisplay("  Appuyez   sur [X]  ", "fr")
        assertEquals("Appuyez sur [X]", formattedFr)
        assertFalse(formattedFr.contains("\u200F"))
    }

    @Test
    fun rtlLanguageDetection_handlesRtlAndLtrCodes() {
        assertTrue(ArabicTextFormatter.isRtlLanguage("ar"))
        assertTrue(ArabicTextFormatter.isRtlLanguage("fa-IR"))
        assertTrue(ArabicTextFormatter.isRtlLanguage("ur"))
        assertTrue(ArabicTextFormatter.isRtlLanguage("he"))
        assertFalse(ArabicTextFormatter.isRtlLanguage("en"))
        assertFalse(ArabicTextFormatter.isRtlLanguage("ja"))
    }

    @Test
    fun languageCatalog_normalizesAndExposesFullMultilingualSet() {
        assertEquals("zh", LanguageCatalog.normalizeLangCode("zh-CN"))
        assertEquals("he", LanguageCatalog.normalizeLangCode("iw"))
        assertEquals("en", LanguageCatalog.normalizeLangCode("en_US"))
        assertEquals("auto", LanguageCatalog.normalizeLangCode("AUTO"))

        val all = LanguageCatalog.getAll()
        assertTrue(all.size >= 50)

        val arabic = LanguageCatalog.findByCode("ar")
        assertNotNull(arabic)
        assertTrue(arabic!!.isRtl)
        assertTrue(arabic.supportsOfflineNeural)
    }

    @Test
    fun performanceModes_orderedFromLowestToHighestFrequency() {
        assertTrue(
            PerformanceMode.ULTRA_PERFORMANCE.baseIntervalMs > PerformanceMode.BALANCED.baseIntervalMs &&
                PerformanceMode.BALANCED.baseIntervalMs > PerformanceMode.FAST_TRANSLATION.baseIntervalMs
        )
        assertTrue(
            PerformanceMode.ULTRA_PERFORMANCE.captureScale < PerformanceMode.FAST_TRANSLATION.captureScale
        )
    }
}
