package com.example

import com.example.capture.GameOcrProcessor
import com.example.capture.NormalizedRect
import com.example.capture.RecognizedTextRegion
import com.example.data.translation.LanguageCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EngineAndOcrUpgradeTest {
    @Test
    fun detectScriptHint_identifiesNonLatinScriptsImmediately() {
        assertEquals("ja", LanguageCatalog.detectScriptHint("スタート"))
        assertEquals("ja", LanguageCatalog.detectScriptHint("開始する"))
        assertEquals("ko", LanguageCatalog.detectScriptHint("시작"))
        assertEquals("ru", LanguageCatalog.detectScriptHint("Начать"))
        assertEquals("ar", LanguageCatalog.detectScriptHint("ابدأ"))
        assertEquals("zh", LanguageCatalog.detectScriptHint("开始"))
        assertNull(LanguageCatalog.detectScriptHint("Press X to Start"))
    }

    @Test
    fun ocrProcessor_acceptsMultiscriptAndFiltersHudClutter() {
        val ocr = GameOcrProcessor()
        try {
            assertTrue(ocr.isMeaningfulGameText("New Quest Unlocked"))
            assertTrue(ocr.isMeaningfulGameText("開始"))
            assertTrue(ocr.isMeaningfulGameText("Начать"))
            assertTrue(ocr.isMeaningfulGameText("ابدأ اللعب"))

            assertFalse(ocr.isMeaningfulGameText("60 FPS"))
            assertFalse(ocr.isMeaningfulGameText("12:45"))
            assertFalse(ocr.isMeaningfulGameText("42 ms"))
            assertFalse(ocr.isMeaningfulGameText("99%"))
            assertFalse(ocr.isMeaningfulGameText("A"))
        } finally {
            ocr.release()
        }
    }

    @Test
    fun ocrProcessor_mergesAdjacentDialogueLinesButKeepsDistantHudSeparate() {
        val ocr = GameOcrProcessor()
        try {
            val regions = listOf(
                RecognizedTextRegion(
                    id = "1",
                    text = "Welcome traveler, please",
                    normX = 0.12f,
                    normY = 0.72f,
                    normWidth = 0.70f,
                    normHeight = 0.04f
                ),
                RecognizedTextRegion(
                    id = "2",
                    text = "choose your destiny now.",
                    normX = 0.12f,
                    normY = 0.77f,
                    normWidth = 0.68f,
                    normHeight = 0.04f
                ),
                RecognizedTextRegion(
                    id = "3",
                    text = "Quest Log",
                    normX = 0.05f,
                    normY = 0.10f,
                    normWidth = 0.25f,
                    normHeight = 0.04f
                )
            ).sortedBy { it.normY }

            val merged = ocr.mergeAdjacentDialogueBlocks(regions)
            assertEquals(2, merged.size)
            assertEquals("Quest Log", merged[0].text)
            assertEquals("Welcome traveler, please choose your destiny now.", merged[1].text)
        } finally {
            ocr.release()
        }
    }

    @Test
    fun normalizedRect_overlapsAndCenterInsideBehaveAccurately() {
        val focusBox = NormalizedRect(left = 0.20f, top = 0.60f, right = 0.80f, bottom = 0.90f)
        assertTrue(focusBox.centerInside(nx = 0.30f, ny = 0.70f, nw = 0.20f, nh = 0.05f))
        assertFalse(focusBox.centerInside(nx = 0.02f, ny = 0.05f, nw = 0.10f, nh = 0.04f))
        assertTrue(focusBox.overlaps(nx = 0.15f, ny = 0.65f, nw = 0.10f, nh = 0.10f))
        assertFalse(focusBox.overlaps(nx = 0.05f, ny = 0.05f, nw = 0.10f, nh = 0.10f))
    }
}
