package com.example.capture

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RecognizedTextRegion(
    val id: String,
    val text: String,
    val normX: Float,
    val normY: Float,
    val normWidth: Float,
    val normHeight: Float
)

/**
 * Lightweight Play-Services-backed ML Kit OCR processor running on a dedicated
 * single-thread background executor with noise filtering and position mapping.
 */
class GameOcrProcessor {
    companion object {
        private const val TAG = "GameOcrProcessor"
        private val PURE_NUMBER_OR_COUNTER = Regex("^\\d+([.:,/]\\d+)*\\s*(fps|ms|ping|hz|%)?$", RegexOption.IGNORE_CASE)
        private val CONTAINS_TWO_LETTERS = Regex("[A-Za-z]{2,}")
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
        maxRegions: Int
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

        val regions = ArrayList<RecognizedTextRegion>(visionText.textBlocks.size)
        for (block in visionText.textBlocks) {
            val raw = block.text
                .replace('\n', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (!isMeaningfulGameText(raw)) continue

            val box = block.boundingBox ?: continue
            val nx = (normOffsetX + (box.left / imageWidth) * normScaleX).coerceIn(0f, 0.96f)
            val ny = (normOffsetY + (box.top / imageHeight) * normScaleY).coerceIn(0f, 0.96f)
            val nw = ((box.width() / imageWidth) * normScaleX).coerceIn(0.08f, 1f - nx)
            val nh = ((box.height() / imageHeight) * normScaleY).coerceIn(0.03f, 1f - ny)

            regions.add(
                RecognizedTextRegion(
                    id = "r_${regions.size}_${raw.hashCode()}",
                    text = raw,
                    normX = nx,
                    normY = ny,
                    normWidth = nw,
                    normHeight = nh
                )
            )
        }

        return regions
            .sortedBy { it.normY }
            .distinctBy { it.text.lowercase() }
            .take(maxRegions)
    }

    private fun isMeaningfulGameText(text: String): Boolean {
        if (text.length < 2 || text.length > 260) return false
        if (PURE_NUMBER_OR_COUNTER.matches(text)) return false
        return CONTAINS_TWO_LETTERS.containsMatchIn(text)
    }

    fun release() {
        runCatching { recognizer.close() }
        runCatching { ocrExecutor.shutdownNow() }
    }
}
