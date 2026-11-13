package com.rrrcamera.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val TAG = "TiledNightMerge"
private const val MERGE_BAND_ROWS = 32

/**
 * The Night merge band by band (design-review plan Phase 5.2), for when the
 * burst's full-frame arrays don't fit in the heap. A 12 MP frame is a 48 MB
 * array, so the full-frame merge trims a 6-frame burst on a low-RAM phone;
 * here each frame only has a band of rows decoded at a time
 * (BitmapRegionDecoder), so every frame is merged.
 *
 * Same result as [NightMerge.merge] up to the alignment proxies: shifts come
 * from 1/8-size decodes (box-filtered) instead of every 8th pixel of the full
 * frame, so on a real scene a shift can differ by a step. The band median
 * itself is identical (NightMergeTest checks it against the full-frame path).
 *
 * Work happens in upright coordinates: each band is read from the stored
 * JPEG rectangle that becomes those rows after the EXIF rotation, then turned
 * in memory, so the full frame is never rotated.
 */
object TiledNightMerge {

    /**
     * Merges [frames] (HAL JPEGs of one burst) within roughly [budgetBytes]
     * of band buffers. The output array and bitmap (2 × 4 bytes per pixel)
     * are on top of that.
     */
    suspend fun merge(frames: List<ByteArray>, budgetBytes: Long): Bitmap = withContext(Dispatchers.Default) {
        require(frames.size >= 2) { "Night merge needs at least 2 frames, got ${frames.size}" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(frames[0], 0, frames[0].size, bounds)
        val storedW = bounds.outWidth
        val storedH = bounds.outHeight
        check(storedW > 0 && storedH > 0) { "Could not read the Night frame size" }
        val rotation = uprightRotation(frames[0], storedW, storedH)
        val turned = rotation == 90 || rotation == 270
        val width = if (turned) storedH else storedW
        val height = if (turned) storedW else storedH

        var start = System.nanoTime()
        val shifts = alignmentShifts(frames, rotation, width)
        Log.i(TAG, "align ${frames.size} frames from proxies: ${(System.nanoTime() - start) / 1_000_000} ms, shifts $shifts")

        val decoders = frames.map { newDecoder(it) }
        try {
            val maxShift = shifts.maxOf { abs(it.second) }
            val bandRows = NightMerge.bandRowsFor(budgetBytes, frames.size, width, height, maxShift)
            Log.i(TAG, "${width}x$height, ${frames.size} frames, bands of $bandRows rows")
            start = System.nanoTime()
            val out = IntArray(width * height)
            var space: PixelSpace? = null
            var y0 = 0
            while (y0 < height) {
                ensureActive()
                val y1 = minOf(height, y0 + bandRows)
                val sources = coroutineScope {
                    decoders.mapIndexed { f, decoder ->
                        async {
                            val (dx, dy) = shifts[f]
                            val rows = NightMerge.sourceRows(y0, y1, dy, height)
                            val (pixels, bandSpace) = uprightRows(decoder, rows.first, rows.last + 1, storedW, storedH, rotation, width)
                            if (f == 0) space = bandSpace
                            NightMerge.BandSource(pixels, rows.first, dx, dy)
                        }
                    }.awaitAll()
                }
                val bandStart = y0
                forRowBands(y1 - y0, MERGE_BAND_ROWS) { a, b -> NightMerge.mergeBand(sources, width, height, bandStart + a, bandStart + b, out) }
                y0 = y1
            }
            Log.i(TAG, "bands + median: ${(System.nanoTime() - start) / 1_000_000} ms")
            createArgbBitmap(out, width, height, space ?: PixelSpace(null))
        } finally {
            decoders.forEach { it.recycle() }
        }
    }

    /** Each frame's shift onto the first, in upright full-resolution pixels, from 1/8-size decodes. */
    private suspend fun alignmentShifts(frames: List<ByteArray>, rotation: Int, width: Int): List<Pair<Int, Int>> = coroutineScope {
        val proxies = frames.map { jpeg -> async { proxyLuma(jpeg, rotation) } }.awaitAll()
        val (reference, pw, ph) = proxies[0]
        val factor = (width.toFloat() / pw).let { if (it.isFinite() && it > 0f) it else NightMerge.PROXY_FACTOR.toFloat() }
        proxies.mapIndexed { i, (luma, w, h) ->
            if (i == 0 || w != pw || h != ph) 0 to 0
            else NightMerge.proxyShift(reference, luma, pw, ph).let { (dx, dy) -> Math.round(dx * factor) to Math.round(dy * factor) }
        }
    }

    private fun proxyLuma(jpeg: ByteArray, rotation: Int): Triple<FloatArray, Int, Int> {
        val options = BitmapFactory.Options().apply { inSampleSize = NightMerge.PROXY_FACTOR }
        val proxy = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: error("Could not decode a Night proxy")
        val w = proxy.width
        val h = proxy.height
        val upright = NightMerge.rotateArgb(proxy.readArgb(), w, h, rotation)
        proxy.recycle()
        val turned = rotation == 90 || rotation == 270
        return Triple(NightMerge.lumaOf(upright), if (turned) h else w, if (turned) w else h)
    }

    /** Upright rows [r0, r1) of one frame at full [width], in the photo's own colour space. */
    private fun uprightRows(
        decoder: BitmapRegionDecoder,
        r0: Int,
        r1: Int,
        storedW: Int,
        storedH: Int,
        rotation: Int,
        width: Int
    ): Pair<IntArray, PixelSpace> {
        val (l, t, r, b) = NightMerge.storedRectForRows(r0, r1, storedW, storedH, rotation).toList()
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val region = synchronized(decoder) { decoder.decodeRegion(Rect(l, t, r, b), options) } ?: error("Could not decode rows $r0–$r1")
        val space = region.pixelSpace()
        val rw = region.width
        val rh = region.height
        val pixels = NightMerge.rotateArgb(region.readArgb(), rw, rh, rotation)
        region.recycle()
        check(pixels.size == width * (r1 - r0)) { "band of ${pixels.size} px, expected ${width * (r1 - r0)}" }
        return pixels to space
    }

    private fun newDecoder(jpeg: ByteArray): BitmapRegionDecoder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
        } ?: error("Could not open a Night frame for band decoding")
}
