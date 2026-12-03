package com.example

import com.example.data.translation.ArabicTextFormatter
import com.example.model.PerformanceMode
import org.junit.Assert.assertEquals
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
