package com.example.capture

import android.graphics.Bitmap
import android.util.Log
import com.example.data.translation.ArabicTextFormatter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class RecognizedTextRegion(
    val id: String,
    val text: String,
    val normX: Float,
    val normY: Float,
    val normWidth: Float,
    val normHeight: Float
)

/**
 * Lightweight Play-Services-backed ML Kit OCR processor with:
 * - Multi-script Unicode text acceptance (not restricted to A-Z)
 * - HUD noise filtering (FPS, ping, clock, battery)
 * - Self-overlay exclusion so translated bubbles are never re-OCR'd
 * - Smart dialogue line-merging for adjacent text blocks
 */
class GameOcrProcessor {
    companion object {
        private const val TAG = "GameOcrProcessor"
        private val PURE_NUMBER_OR_COUNTER =
            Regex("^(\\d+([.:,/]\\d+)*\\s*(fps|ms|ping|hz|%|kb/s|mb/s)?|\\d{1,2}:\\d{2}(\\s*[ap]m)?)$", RegexOption.IGNORE_CASE)
        private val CONTAINS_MEANINGFUL_LETTERS =
            Regex("([\\p{L}]{2,}|[\\u4E00-\\u9FFF\\u3040-\\u30FF\\uAC00-\\uD7AF]+)")
        private val OVERLAY_PILL_TEXT =
            Regex("^(ar|en|fr|es|de|ja|ko|zh|ru|tr|pt|it)\\s*(live|offline|err|\\.{3})?$", RegexOption.IGNORE_CASE)
    }

    private val ocrExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GameTranslator-OCR").apply {
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    private val recognizer: TextRecognizer by lazy {
        val options = TextRecognizerOptions.Builder()
            .setExecutor(ocrExecutor)
            .build()
        TextRecognition.getClient(options)
    }

    suspend fun recognizeRegions(
        bitmap: Bitmap,
        normOffsetX: Float,
        normOffsetY: Float,
        normScaleX: Float,
        normScaleY: Float,
        maxRegions: Int,
        controlPillRect: NormalizedRect? = null,
        ignoredOverlayKeys: Set<String> = emptySet()
    ): List<RecognizedTextRegion> {
        val imageWidth = bitmap.width.coerceAtLeast(1).toFloat()
        val imageHeight = bitmap.height.coerceAtLeast(1).toFloat()
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        val visionText = suspendCancellableCoroutine { cont ->
            recognizer.process(inputImage)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ML Kit OCR failure", e)
                    if (cont.isActive) cont.resumeWithException(e)
                }
        }

        val rawRegions = ArrayList<RecognizedTextRegion>(visionText.textBlocks.size)
        for (block in visionText.textBlocks) {
            val raw = block.text
                .replace('\n', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (!isMeaningfulGameText(raw)) continue

            val box = block.boundingBox ?: continue
            val nx = (normOffsetX + (box.left / imageWidth) * normScaleX).coerceIn(0f, 0.96f)
            val ny = (normOffsetY + (box.top / imageHeight) * normScaleY).coerceIn(0f, 0.96f)
            val nw = ((box.width() / imageWidth) * normScaleX).coerceIn(0.05f, 1f - nx)
            val nh = ((box.height() / imageHeight) * normScaleY).coerceIn(0.025f, 1f - ny)

            // Ignore OCR hits inside our own floating control pill or matching already-rendered translations
            if (controlPillRect != null && controlPillRect.centerInside(nx, ny, nw, nh)) continue
            val normKey = ArabicTextFormatter.normalizeSourceKey(raw)
            if (normKey in ignoredOverlayKeys || OVERLAY_PILL_TEXT.matches(raw)) continue

            rawRegions.add(
                RecognizedTextRegion(
                    id = "r_${rawRegions.size}_${raw.hashCode()}",
                    text = raw,
                    normX = nx,
                    normY = ny,
                    normWidth = nw,
                    normHeight = nh
                )
            )
        }

        val merged = mergeAdjacentDialogueBlocks(rawRegions.sortedBy { it.normY })
        return merged
            .distinctBy { it.text.lowercase() }
            .take(maxRegions)
    }

    /**
     * Merges vertically adjacent lines belonging to the same dialogue box or tooltip
     * so translation engines receive full sentences rather than fragmented lines.
     */
    internal fun mergeAdjacentDialogueBlocks(sorted: List<RecognizedTextRegion>): List<RecognizedTextRegion> {
        if (sorted.size <= 1) return sorted
        val merged = ArrayList<RecognizedTextRegion>(sorted.size)
        var current = sorted.first()

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val currentBottom = current.normY + current.normHeight
            val verticalGap = next.normY - currentBottom
            val leftAligned = abs(next.normX - current.normX) < 0.08f
            val centerAligned = abs((next.normX + next.normWidth * 0.5f) - (current.normX + current.normWidth * 0.5f)) < 0.08f
            val combinedLen = current.text.length + next.text.length + 1

            val shouldMerge = verticalGap in -0.01f..0.022f &&
                (leftAligned || centerAligned) &&
                combinedLen <= 240 &&
                current.normWidth > 0.16f &&
                next.normWidth > 0.16f

            if (shouldMerge) {
                val left = min(current.normX, next.normX)
                val top = min(current.normY, next.normY)
                val right = max(current.normX + current.normWidth, next.normX + next.normWidth)
                val bottom = max(currentBottom, next.normY + next.normHeight)
                val joined = "${current.text} ${next.text}"
                current = RecognizedTextRegion(
                    id = "m_${merged.size}_${joined.hashCode()}",
                    text = joined,
                    normX = left,
                    normY = top,
                    normWidth = (right - left).coerceIn(0.08f, 1f - left),
                    normHeight = (bottom - top).coerceIn(0.03f, 1f - top)
                )
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    internal fun isMeaningfulGameText(text: String): Boolean {
        if (text.length < 2 || text.length > 260) return false
        if (PURE_NUMBER_OR_COUNTER.matches(text)) return false
        return CONTAINS_MEANINGFUL_LETTERS.containsMatchIn(text)
    }

    fun release() {
        runCatching { recognizer.close() }
        runCatching { ocrExecutor.shutdownNow() }
    }
}
