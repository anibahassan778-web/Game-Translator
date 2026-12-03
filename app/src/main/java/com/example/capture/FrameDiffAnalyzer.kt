package com.example.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.Image
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

sealed interface FrameDiffResult {
    data object Unchanged : FrameDiffResult
    data object BlankProtectedFrame : FrameDiffResult
    data object RapidMotionCooldown : FrameDiffResult
    data class ChangedRegion(
        val bitmap: Bitmap,
        val normOffsetX: Float,
        val normOffsetY: Float,
        val normScaleX: Float,
        val normScaleY: Float
    ) : FrameDiffResult
}

/**
 * Reuses a single backing Bitmap and ROI Bitmap across frames and performs fast
 * 8x12 tile luma diffing directly on the ImageReader ByteBuffer so identical or
 * dark/protected frames skip Bitmap copies and OCR completely.
 */
class FrameDiffAnalyzer {
    companion object {
        private const val GRID_COLS = 8
        private const val GRID_ROWS = 12
        private const val TILE_COUNT = GRID_COLS * GRID_ROWS
        private const val LUMA_DELTA_THRESHOLD = 11
    }

    private val prevTileLuma = IntArray(TILE_COUNT)
    private val currTileLuma = IntArray(TILE_COUNT)
    private var hasPreviousSignature = false

    private var fullBitmap: Bitmap? = null
    private var fullBitmapWidth = 0
    private var fullBitmapHeight = 0

    private var roiBitmap: Bitmap? = null
    private var roiCanvas: Canvas? = null
    private val srcRect = Rect()
    private val dstRect = Rect()

    private var consecutiveMotionSkips = 0

    fun analyzeAndExtract(image: Image, forceFullFrame: Boolean = false): FrameDiffResult {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return FrameDiffResult.Unchanged

        val plane = image.planes.firstOrNull() ?: return FrameDiffResult.Unchanged
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride

        // 1. Sample 8x12 tile grid directly from ByteBuffer (0 allocations)
        var changedCount = 0
        var minCol = GRID_COLS
        var maxCol = -1
        var minRow = GRID_ROWS
        var maxRow = -1
        var minLuma = 255
        var maxLuma = 0

        val tileW = (width / GRID_COLS).coerceAtLeast(1)
        val tileH = (height / GRID_ROWS).coerceAtLeast(1)

        for (r in 0 until GRID_ROWS) {
            val y1 = (r * tileH + tileH / 3).coerceIn(0, height - 1)
            val y2 = (r * tileH + (tileH * 2) / 3).coerceIn(0, height - 1)
            for (c in 0 until GRID_COLS) {
                val x1 = (c * tileW + tileW / 3).coerceIn(0, width - 1)
                val x2 = (c * tileW + (tileW * 2) / 3).coerceIn(0, width - 1)

                val l1 = sampleLuma(buffer, rowStride, pixelStride, x1, y1)
                val l2 = sampleLuma(buffer, rowStride, pixelStride, x2, y2)
                val avg = (l1 + l2) ushr 1

                if (avg < minLuma) minLuma = avg
                if (avg > maxLuma) maxLuma = avg

                val idx = r * GRID_COLS + c
                currTileLuma[idx] = avg

                if (!hasPreviousSignature || abs(avg - prevTileLuma[idx]) > LUMA_DELTA_THRESHOLD) {
                    changedCount++
                    if (c < minCol) minCol = c
                    if (c > maxCol) maxCol = c
                    if (r < minRow) minRow = r
                    if (r > maxRow) maxRow = r
                }
            }
        }

        // Detect completely flat/black FLAG_SECURE protected buffers
        if (maxLuma - minLuma <= 2 && maxLuma <= 8) {
            return FrameDiffResult.BlankProtectedFrame
        }

        if (!forceFullFrame && hasPreviousSignature && changedCount == 0) {
            consecutiveMotionSkips = 0
            return FrameDiffResult.Unchanged
        }

        // Commit current signature
        System.arraycopy(currTileLuma, 0, prevTileLuma, 0, TILE_COUNT)
        val wasFirstFrame = !hasPreviousSignature
        hasPreviousSignature = true

        // If >88% of screen changed abruptly during camera pan/cutscene, skip 1 frame to let text settle
        if (!forceFullFrame && !wasFirstFrame && changedCount > (TILE_COUNT * 0.88f).toInt() && consecutiveMotionSkips < 1) {
            consecutiveMotionSkips++
            return FrameDiffResult.RapidMotionCooldown
        }
        consecutiveMotionSkips = 0

        // 2. Copy pixels into reusable fullFrameBitmap
        val backing = ensureFullBitmap(width, height, rowStride, pixelStride, buffer)

        // 3. Extract padded changed region (ROI) if localized (< 65% of tiles)
        if (forceFullFrame || wasFirstFrame || changedCount >= (TILE_COUNT * 0.65f).toInt()) {
            return FrameDiffResult.ChangedRegion(
                bitmap = backing,
                normOffsetX = 0f,
                normOffsetY = 0f,
                normScaleX = 1f,
                normScaleY = 1f
            )
        }

        val padMinCol = max(0, minCol - 1)
        val padMaxCol = min(GRID_COLS - 1, maxCol + 1)
        val padMinRow = max(0, minRow - 1)
        val padMaxRow = min(GRID_ROWS - 1, maxRow + 1)

        val cropLeft = (padMinCol * tileW).coerceIn(0, width - 1)
        val cropTop = (padMinRow * tileH).coerceIn(0, height - 1)
        val cropRight = ((padMaxCol + 1) * tileW).coerceIn(cropLeft + 1, width)
        val cropBottom = ((padMaxRow + 1) * tileH).coerceIn(cropTop + 1, height)

        val cropW = (cropRight - cropLeft).coerceAtLeast(32)
        val cropH = (cropBottom - cropTop).coerceAtLeast(32)

        val roi = ensureRoiBitmap(cropW, cropH)
        srcRect.set(cropLeft, cropTop, cropRight, cropBottom)
        dstRect.set(0, 0, cropW, cropH)
        roiCanvas?.drawBitmap(backing, srcRect, dstRect, null)

        return FrameDiffResult.ChangedRegion(
            bitmap = roi,
            normOffsetX = cropLeft.toFloat() / width.toFloat(),
            normOffsetY = cropTop.toFloat() / height.toFloat(),
            normScaleX = cropW.toFloat() / width.toFloat(),
            normScaleY = cropH.toFloat() / height.toFloat()
        )
    }

    fun resetSignature() {
        hasPreviousSignature = false
        consecutiveMotionSkips = 0
    }

    fun release() {
        fullBitmap?.recycle()
        fullBitmap = null
        roiBitmap?.recycle()
        roiBitmap = null
        roiCanvas = null
        hasPreviousSignature = false
    }

    private fun sampleLuma(
        buffer: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        x: Int,
        y: Int
    ): Int {
        val offset = y * rowStride + x * pixelStride
        if (offset + 2 >= buffer.limit()) return 0
        val r = buffer.get(offset).toInt() and 0xFF
        val g = buffer.get(offset + 1).toInt() and 0xFF
        val b = buffer.get(offset + 2).toInt() and 0xFF
        return (r * 77 + g * 150 + b * 29) ushr 8
    }

    private fun ensureFullBitmap(
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        buffer: ByteBuffer
    ): Bitmap {
        val paddedWidth = (rowStride / pixelStride).coerceAtLeast(width)
        val existing = fullBitmap
        val target = if (existing == null || existing.isRecycled || fullBitmapWidth != paddedWidth || fullBitmapHeight != height) {
            existing?.recycle()
            fullBitmapWidth = paddedWidth
            fullBitmapHeight = height
            Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888).also {
                fullBitmap = it
            }
        } else {
            existing
        }

        buffer.rewind()
        target.copyPixelsFromBuffer(buffer)
        return target
    }

    private fun ensureRoiBitmap(cropW: Int, cropH: Int): Bitmap {
        val existing = roiBitmap
        if (existing != null && !existing.isRecycled && existing.width == cropW && existing.height == cropH) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888).also {
            roiBitmap = it
            roiCanvas = Canvas(it)
        }
    }
}
