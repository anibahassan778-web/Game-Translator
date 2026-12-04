package com.example.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.Image
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun overlaps(nx: Float, ny: Float, nw: Float, nh: Float): Boolean {
        val r = nx + nw
        val b = ny + nh
        return nx < right && r > left && ny < bottom && b > top
    }

    fun centerInside(nx: Float, ny: Float, nw: Float, nh: Float): Boolean {
        val cx = nx + nw * 0.5f
        val cy = ny + nh * 0.5f
        return cx in left..right && cy in top..bottom
    }
}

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
 * Reuses a single backing Bitmap, row staging buffer, and ROI Bitmap across frames.
 * Supports optional Focus Region cropping (to scan only dialogue boxes) and excludes
 * the floating control pill from triggering false diffs.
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
    private var compactBuffer: ByteBuffer? = null
    private var rowScratch: ByteArray? = null

    private var roiBitmap: Bitmap? = null
    private var roiCanvas: Canvas? = null
    private val srcRect = Rect()
    private val dstRect = Rect()

    private var consecutiveMotionSkips = 0

    fun analyzeAndExtract(
        image: Image,
        forceFullFrame: Boolean = false,
        focusRectNorm: NormalizedRect? = null,
        pillExclusionNorm: NormalizedRect? = null
    ): FrameDiffResult {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return FrameDiffResult.Unchanged

        val plane = image.planes.firstOrNull() ?: return FrameDiffResult.Unchanged
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride

        val tileW = (width / GRID_COLS).coerceAtLeast(1)
        val tileH = (height / GRID_ROWS).coerceAtLeast(1)

        val startCol = focusRectNorm?.let { (it.left * GRID_COLS).toInt().coerceIn(0, GRID_COLS - 1) } ?: 0
        val endCol = focusRectNorm?.let { (it.right * GRID_COLS).toInt().coerceIn(startCol, GRID_COLS - 1) } ?: (GRID_COLS - 1)
        val startRow = focusRectNorm?.let { (it.top * GRID_ROWS).toInt().coerceIn(0, GRID_ROWS - 1) } ?: 0
        val endRow = focusRectNorm?.let { (it.bottom * GRID_ROWS).toInt().coerceIn(startRow, GRID_ROWS - 1) } ?: (GRID_ROWS - 1)

        var changedCount = 0
        var minCol = GRID_COLS
        var maxCol = -1
        var minRow = GRID_ROWS
        var maxRow = -1
        var minLuma = 255
        var maxLuma = 0
        var activeTiles = 0

        for (r in startRow..endRow) {
            val y1 = (r * tileH + tileH / 3).coerceIn(0, height - 1)
            val y2 = (r * tileH + (tileH * 2) / 3).coerceIn(0, height - 1)
            val tileNormY = r.toFloat() / GRID_ROWS
            val tileNormH = 1f / GRID_ROWS

            for (c in startCol..endCol) {
                val tileNormX = c.toFloat() / GRID_COLS
                val tileNormW = 1f / GRID_COLS

                // Skip diff sampling directly under our own floating control pill
                if (pillExclusionNorm != null && pillExclusionNorm.centerInside(tileNormX, tileNormY, tileNormW, tileNormH)) {
                    continue
                }

                activeTiles++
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

        if (activeTiles > 0 && maxLuma - minLuma <= 2 && maxLuma <= 8 && focusRectNorm == null) {
            return FrameDiffResult.BlankProtectedFrame
        }

        if (!forceFullFrame && hasPreviousSignature && changedCount == 0) {
            consecutiveMotionSkips = 0
            return FrameDiffResult.Unchanged
        }

        System.arraycopy(currTileLuma, 0, prevTileLuma, 0, TILE_COUNT)
        val wasFirstFrame = !hasPreviousSignature
        hasPreviousSignature = true

        if (!forceFullFrame && !wasFirstFrame && activeTiles > 6 && changedCount > (activeTiles * 0.90f).toInt() && consecutiveMotionSkips < 1) {
            consecutiveMotionSkips++
            return FrameDiffResult.RapidMotionCooldown
        }
        consecutiveMotionSkips = 0

        val backing = ensureFullBitmap(width, height, rowStride, pixelStride, buffer)

        // If user enabled a Focus Box, always crop tightly to that focus box
        if (focusRectNorm != null) {
            val cropLeft = (focusRectNorm.left * width).toInt().coerceIn(0, width - 32)
            val cropTop = (focusRectNorm.top * height).toInt().coerceIn(0, height - 32)
            val cropRight = (focusRectNorm.right * width).toInt().coerceIn(cropLeft + 32, width)
            val cropBottom = (focusRectNorm.bottom * height).toInt().coerceIn(cropTop + 32, height)
            val cropW = cropRight - cropLeft
            val cropH = cropBottom - cropTop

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

        if (forceFullFrame || wasFirstFrame || changedCount >= (TILE_COUNT * 0.65f).toInt() || maxCol < 0) {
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
        compactBuffer = null
        rowScratch = null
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
        val existing = fullBitmap
        val target = if (existing == null || existing.isRecycled || fullBitmapWidth != width || fullBitmapHeight != height) {
            existing?.recycle()
            fullBitmapWidth = width
            fullBitmapHeight = height
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                fullBitmap = it
            }
        } else {
            existing
        }

        val tightRowBytes = width * pixelStride
        val neededTightBytes = tightRowBytes * height

        if (rowStride == tightRowBytes && buffer.limit() >= neededTightBytes) {
            buffer.rewind()
            target.copyPixelsFromBuffer(buffer)
            return target
        }

        val scratch = rowScratch?.takeIf { it.size >= tightRowBytes } ?: ByteArray(tightRowBytes).also {
            rowScratch = it
        }
        val packed = compactBuffer?.takeIf { it.capacity() >= neededTightBytes }
            ?: ByteBuffer.allocateDirect(neededTightBytes).also { compactBuffer = it }

        packed.clear()
        val dup = buffer.duplicate()
        for (row in 0 until height) {
            val rowPos = row * rowStride
            if (rowPos >= dup.limit()) break
            dup.position(rowPos)
            val toRead = min(tightRowBytes, dup.remaining())
            dup.get(scratch, 0, toRead)
            packed.put(scratch, 0, toRead)
            if (toRead < tightRowBytes) {
                for (pad in toRead until tightRowBytes) packed.put(0)
            }
        }
        packed.rewind()
        target.copyPixelsFromBuffer(packed)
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
