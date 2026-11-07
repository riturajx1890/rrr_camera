package com.rrrcamera.app.camera

import android.graphics.Bitmap
import android.util.Log
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Both in downsampled-proxy pixels, not full-resolution pixels — see the
// class doc for why. Kept small deliberately: the search cost is
// (2*radius+1)^2 candidate shifts, each scanning the whole (downsampled)
// frame, so this stays cheap enough for a "run well on budget devices"
// app rather than technically more accurate but slow.
private const val TAG = "NightMerge"
private const val MEDIAN_BAND_ROWS = 128
private const val ALIGN_SEARCH_RADIUS = 8
private const val ALIGN_DOWNSAMPLE = 8

/**
 * Classical (non-ML) multi-frame night merge: aligns N handheld burst
 * frames of the same static-ish scene by translation only, then merges
 * them with a per-pixel MEDIAN (not mean). Median naturally rejects
 * outlier pixels from anything that moved between frames (ghosting) while
 * still averaging down random shot/read noise across the frames that do
 * agree — noise is random per frame, so combining N frames reduces it,
 * roughly by sqrt(N) for i.i.d. noise. That's a well-established imaging
 * result, not a guess; it's the actual point of a multi-frame night merge.
 *
 * Alignment is translation-only (dx, dy), found by block-matching a
 * downsampled grayscale proxy of each frame against the first frame,
 * searching a small pixel radius for the offset with the lowest
 * sum-of-absolute-differences. This does NOT correct rotation or
 * perspective change — a real simplification, defensible because a rapid
 * handheld burst's frame-to-frame motion is dominated by translation over
 * that short a window, not full 6-DOF motion. A proper feature-based
 * (ORB/RANSAC-style) alignment would handle more motion but is
 * substantially more complex to get right without on-device iteration.
 *
 * Note on memory: one 12 MP frame is a 50 MB pixel array, so the merge holds
 * exactly one array per frame and nothing more — alignment shifts each frame
 * in place, the median is written into the first frame's array, and [merge]
 * drops the other frames before allocating the output bitmap. A 6-frame
 * burst that also copied every shifted frame ran out of a 512 MB heap on the
 * vivo test phone. The tiled merge that removes the per-frame arrays is
 * design-review plan Phase 5.2; until then the caller caps the frame count
 * to what fits (see nightFramesThatFit).
 */
object NightMerge {

    /**
     * Takes pixel arrays, not bitmaps: the caller decodes one frame at a
     * time and copies it out (see [pixelsOf]), so N full-resolution bitmaps
     * are never alive at once — decoding the whole burst first was a real
     * OutOfMemoryError source on-device. Runs on Default: a 16 MP merge is
     * seconds of CPU and used to run on Main (design doc 03 P1).
     *
     * Consumes [framePixels]: the arrays are overwritten and the list is
     * cleared, so the frames can be collected before the output bitmap is
     * allocated.
     */
    suspend fun merge(framePixels: MutableList<IntArray>, width: Int, height: Int, space: PixelSpace): Bitmap = withContext(Dispatchers.Default) {
        require(framePixels.size >= 2) { "Night merge needs at least 2 frames, got ${framePixels.size}" }
        require(framePixels.all { it.size == width * height }) { "All night-merge frames must share the same dimensions" }

        var start = System.nanoTime()
        val aligned = alignFramesParallel(framePixels, width, height)
        Log.i(TAG, "align ${framePixels.size} frames: ${(System.nanoTime() - start) / 1_000_000} ms")
        start = System.nanoTime()
        val merged = aligned[0]
        // Each pixel only reads its own position in every frame, so bands are independent.
        forRowBands(height, MEDIAN_BAND_ROWS) { y0, y1 -> medianMerge(aligned, width, height, out = merged, rows = y0 until y1) }
        Log.i(TAG, "median: ${(System.nanoTime() - start) / 1_000_000} ms")
        framePixels.clear()

        createArgbBitmap(merged, width, height, space)
    }

    /** Copies [frame]'s pixels out, in its own colour space (PixelIo), and recycles it. */
    fun pixelsOf(frame: Bitmap): IntArray = frame.readArgb().also { frame.recycle() }

    /**
     * Pure pixel-array version of [merge] — no Bitmap/Android framework
     * dependency, so it's directly unit-testable on the JVM. Overwrites the
     * input arrays; the result is the first frame's array.
     */
    internal fun mergePixels(framePixels: List<IntArray>, width: Int, height: Int): IntArray {
        val aligned = alignFrames(framePixels, width, height)
        return medianMerge(aligned, width, height, out = aligned[0])
    }

    /**
     * Shifts every frame after the first, in place, to align with the first
     * frame's translation offset (edge-clamped). Returns [framePixels].
     */
    internal fun alignFrames(framePixels: List<IntArray>, width: Int, height: Int): List<IntArray> {
        if (!canAlign(width, height)) return framePixels
        val referenceProxy = downsampleLuma(framePixels[0], width, height, ALIGN_DOWNSAMPLE)
        for (index in 1 until framePixels.size) alignOne(referenceProxy, framePixels[index], width, height)
        return framePixels
    }

    /** [alignFrames] with the frames aligned at the same time — each touches only its own array. */
    internal suspend fun alignFramesParallel(framePixels: List<IntArray>, width: Int, height: Int, threads: Int = IMAGE_THREADS): List<IntArray> {
        if (!canAlign(width, height)) return framePixels
        val referenceProxy = downsampleLuma(framePixels[0], width, height, ALIGN_DOWNSAMPLE)
        // One "row" per frame after the reference.
        forRowBands(framePixels.size - 1, bandRows = 1, threads) { i, _ -> alignOne(referenceProxy, framePixels[i + 1], width, height) }
        return framePixels
    }

    // A frame too small for a meaningful proxy search window (e.g. a test
    // image) skips alignment rather than search a degenerate/empty region.
    private fun canAlign(width: Int, height: Int) =
        width >= ALIGN_DOWNSAMPLE * (ALIGN_SEARCH_RADIUS * 2 + 1) && height >= ALIGN_DOWNSAMPLE * (ALIGN_SEARCH_RADIUS * 2 + 1)

    private fun alignOne(referenceProxy: FloatArray, pixels: IntArray, width: Int, height: Int) {
        val proxy = downsampleLuma(pixels, width, height, ALIGN_DOWNSAMPLE)
        val (dx, dy) = bestShift(referenceProxy, proxy, width / ALIGN_DOWNSAMPLE, height / ALIGN_DOWNSAMPLE)
        shiftPixelsInPlace(pixels, width, height, dx * ALIGN_DOWNSAMPLE, dy * ALIGN_DOWNSAMPLE)
    }

    private fun downsampleLuma(pixels: IntArray, width: Int, height: Int, factor: Int): FloatArray {
        val outW = width / factor
        val outH = height / factor
        val out = FloatArray(outW * outH)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val p = pixels[(y * factor) * width + (x * factor)]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                out[y * outW + x] = 0.2126f * r + 0.7152f * g + 0.0722f * b
            }
        }
        return out
    }

    /** Searches +/-ALIGN_SEARCH_RADIUS proxy pixels for the (dx,dy) minimizing sum-of-absolute-differences against the reference. */
    private fun bestShift(reference: FloatArray, candidate: FloatArray, width: Int, height: Int): Pair<Int, Int> {
        var bestDx = 0
        var bestDy = 0
        var bestSad = Float.MAX_VALUE
        val margin = ALIGN_SEARCH_RADIUS

        for (dy in -ALIGN_SEARCH_RADIUS..ALIGN_SEARCH_RADIUS) {
            for (dx in -ALIGN_SEARCH_RADIUS..ALIGN_SEARCH_RADIUS) {
                var sad = 0f
                var count = 0
                var y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        sad += abs(reference[y * width + x] - candidate[(y + dy) * width + (x + dx)])
                        count++
                        x += 2 // stride-2 sampling keeps the search cheap
                    }
                    y += 2
                }
                val avgSad = if (count > 0) sad / count else Float.MAX_VALUE
                if (avgSad < bestSad) {
                    bestSad = avgSad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return bestDx to bestDy
    }

    /**
     * pixel(x, y) = old pixel(x + dx, y + dy), edge-clamped, without a second
     * array. The source is always at or past the destination in the
     * direction of the walk (rows top-down when dy >= 0, bottom-up otherwise;
     * columns likewise with dx), so every pixel is read before it is
     * overwritten.
     */
    internal fun shiftPixelsInPlace(pixels: IntArray, width: Int, height: Int, dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val rows = if (dy >= 0) 0 until height else (height - 1) downTo 0
        val columns = if (dx >= 0) 0 until width else (width - 1) downTo 0
        for (y in rows) {
            val sy = (y + dy).coerceIn(0, height - 1)
            for (x in columns) {
                val sx = (x + dx).coerceIn(0, width - 1)
                pixels[y * width + x] = pixels[sy * width + sx]
            }
        }
    }

    /** [out] may be one of [framePixels]: each pixel is read from every frame before it is written. */
    internal fun medianMerge(
        framePixels: List<IntArray>,
        width: Int,
        height: Int,
        out: IntArray = IntArray(width * height),
        rows: IntRange = 0 until height
    ): IntArray {
        val frameCount = framePixels.size
        val rBuf = IntArray(frameCount)
        val gBuf = IntArray(frameCount)
        val bBuf = IntArray(frameCount)
        for (i in rows.first * width until (rows.last + 1) * width) {
            for (f in 0 until frameCount) {
                val p = framePixels[f][i]
                rBuf[f] = (p ushr 16) and 0xFF
                gBuf[f] = (p ushr 8) and 0xFF
                bBuf[f] = p and 0xFF
            }
            rBuf.sort()
            gBuf.sort()
            bBuf.sort()
            val a = (framePixels[0][i] ushr 24) and 0xFF // read before out[i] is written: out may be framePixels[0]
            out[i] =(a shl 24) or (median(rBuf) shl 16) or (median(gBuf) shl 8) or median(bBuf)
        }
        return out
    }

    private fun median(sorted: IntArray): Int {
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
    }
}
