package com.rrrcamera.app.camera

import android.graphics.Bitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Rows per strip. With a margin of [CleanTuning.margin] rows each side, a
// 12 MP frame needs a few MB of working memory instead of several 50 MB
// float planes.
private const val STRIP_ROWS = 256

// Cores for the clean-up: leaves the rest for the preview, the UI and the camera thread.
private const val MAX_THREADS = IMAGE_THREADS

/**
 * - Luma: self-guided filter (He, Sun & Tang, "Guided Image Filtering", 2010)
 *   over a (2·[lumaRadius]+1)² window. [lumaEps] sets which local variance
 *   counts as texture (kept) rather than noise (smoothed), on the 0..1 scale:
 *   √eps × 255 is the standard deviation in levels below which it smooths.
 *   Tuned on a real vivo photo vs the stock camera (2026-10-24): eps 0.0006
 *   (≈6 levels) left the shadow grain at 5.4 (stock 0.5); 0.005 (≈18 levels)
 *   over a 7×7 window brought it to 1.9 and whole-frame grain to stock's
 *   level, with text edges ~9 % below the unprocessed frame.
 * - Chroma: box blur over (2·[chromaRadius]+1)². Colour speckle vanishes at
 *   this scale; edges come from luma, so colour detail isn't missed.
 * - Denoise strength runs from [shadows] (dark) to [highlights] (bright):
 *   the grain is in the shadows.
 * - Mid-tone lift y = x + [lift]·x·(1−x): black and white stay fixed.
 * - Sharpening: unsharp mask on the denoised luma, [sharpenAmount] of the
 *   detail above a (2·[sharpenRadius]+1)² box blur; detail smaller than
 *   [sharpenThreshold] (leftover grain) fades out instead of being boosted.
 *   0.15 / 0.01 put text edge strength back at 27.1 (stock 28.6, denoise
 *   alone 25.3) for shadow grain 1.9 → 2.3 — owner asked for ~27.
 */
internal data class CleanTuning(
    val lumaRadius: Int = 3,
    val lumaEps: Float = 0.005f,
    val chromaRadius: Int = 3,
    val shadows: Float = 1.0f,
    val highlights: Float = 0.45f,
    val lift: Float = 0.25f,
    val sharpenAmount: Float = 0.15f,
    val sharpenRadius: Int = 1,
    val sharpenThreshold: Float = 0.01f
) {
    /** Rows a strip must read beyond its own so its output matches the whole-frame result. */
    val margin: Int get() = maxOf(2 * lumaRadius + sharpenRadius, chromaRadius)
}

/**
 * The default photo's clean-up (owner decision 2026-10-24): the stock vivo
 * camera's extra "clarity" measured as much less noise (shadows ~9× cleaner)
 * and a brighter rendering, not more real detail — edge strength on text was
 * the same. vivo shares only its NIGHT extension with other apps, so this
 * does the single-frame part ourselves: edge-preserving luma denoise,
 * chroma denoise, mid-tone lift. Pure ([applyPixels] has no Android types),
 * unit-tested in CleanPhotoTest.
 */
object CleanPhoto {

    /** [skin]: how to treat skin in this photo (S3), or null for the plain clean-up. */
    suspend fun apply(photo: Bitmap, skin: SkinRendering? = null): Bitmap = withContext(Dispatchers.Default) {
        val pixels = photo.readArgb()
        val out = applyPixelsParallel(pixels, photo.width, photo.height, skin = skin)
        createArgbBitmap(out, photo.width, photo.height, photo.pixelSpace())
    }

    /**
     * The same result as [applyPixels], with the strips spread over up to
     * [MAX_THREADS] cores: each strip reads only the original [pixels], so
     * strips are independent and their order doesn't matter. On one core a
     * 12 MP photo took 8.2 s on the vivo (2026-11-08). Returns a new array;
     * [pixels] is left unchanged.
     */
    internal suspend fun applyPixelsParallel(
        pixels: IntArray,
        width: Int,
        height: Int,
        stripRows: Int = STRIP_ROWS,
        tuning: CleanTuning = CleanTuning(),
        threads: Int = MAX_THREADS,
        skin: SkinRendering? = null
    ): IntArray {
        val out = IntArray(pixels.size)
        forRowBands(height, stripRows, threads) { y0, y1 ->
            processStrip(pixels, width, height, y0, y1, tuning, skin).copyInto(out, y0 * width)
        }
        return out
    }

    /**
     * In place, strip by strip. Each strip is read from the ORIGINAL pixels
     * with margins: a strip's output is held back and only written after the
     * next strip has been read, so the next strip's top margin is still
     * unprocessed.
     */
    internal fun applyPixels(pixels: IntArray, width: Int, height: Int, stripRows: Int = STRIP_ROWS, tuning: CleanTuning = CleanTuning(), skin: SkinRendering? = null) {
        var pending: Pair<Int, IntArray>? = null // (first row, processed rows) not yet written back
        var y0 = 0
        while (y0 < height) {
            val y1 = minOf(height, y0 + stripRows)
            val out = processStrip(pixels, width, height, y0, y1, tuning, skin)
            pending?.let { (row, data) -> data.copyInto(pixels, row * width) }
            pending = y0 to out
            y0 = y1
        }
        pending?.let { (row, data) -> data.copyInto(pixels, row * width) }
    }

    private fun processStrip(pixels: IntArray, width: Int, height: Int, y0: Int, y1: Int, t: CleanTuning, skin: SkinRendering?): IntArray {
        val top = maxOf(0, y0 - t.margin)
        val bottom = minOf(height, y1 + t.margin)
        val rows = bottom - top
        val n = width * rows

        val luma = FloatArray(n)
        val cb = FloatArray(n)
        val cr = FloatArray(n)
        for (i in 0 until n) {
            val p = pixels[top * width + i]
            val r = ((p ushr 16) and 0xFF) / 255f
            val g = ((p ushr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
            cb[i] = -0.168736f * r - 0.331264f * g + 0.5f * b
            cr[i] = 0.5f * r - 0.418688f * g - 0.081312f * b
        }

        val smoothLuma = guidedSelf(luma, width, rows, t.lumaRadius, t.lumaEps)
        val smoothCb = boxBlur(cb, width, rows, t.chromaRadius)
        val smoothCr = boxBlur(cr, width, rows, t.chromaRadius)

        // Denoised luma, then a thresholded unsharp mask on it: detail below
        // the threshold (what's left of the grain) is faded out, real edges
        // get their crispness back.
        // S3: skin weight per pixel of this strip (margins included), sampled
        // from the small mask — no full-size mask is ever held.
        val skinW = skin?.let { s -> FloatArray(n) { i -> s.skinAt(i % width, top + i / width, width, height) } }

        val denoised = FloatArray(n) { i ->
            val original = luma[i]
            var strength = t.highlights + (t.shadows - t.highlights) * (1f - original).coerceIn(0f, 1f)
            // Skin: at least the full guided-filter smoothing (no grain), still edge-preserving.
            if (skinW != null) strength = maxOf(strength, SkinRendering.SKIN_DENOISE * skinW[i])
            original + (smoothLuma[i] - original) * strength
        }
        val blurred = if (t.sharpenAmount > 0f) boxBlur(denoised, width, rows, t.sharpenRadius) else denoised

        val out = IntArray((y1 - y0) * width)
        for (y in y0 until y1) {
            for (x in 0 until width) {
                val i = (y - top) * width + x
                var yv = denoised[i]
                if (t.sharpenAmount > 0f) {
                    val detail = yv - blurred[i]
                    val magnitude = kotlin.math.abs(detail)
                    val kept = if (magnitude >= t.sharpenThreshold) detail else detail * (magnitude / t.sharpenThreshold)
                    // Skin keeps most of its softness: crisp skin reads as grain.
                    val amount = if (skinW != null) t.sharpenAmount * (1f - SkinRendering.SKIN_SHARPEN_CUT * skinW[i]) else t.sharpenAmount
                    yv += amount * kept
                }
                var chromaScale = 1f
                if (skin != null && skin.faceLift > 0f) {
                    val w = skin.faceAt(x, y, width, height)
                    if (w > 0f) {
                        val before = yv
                        yv += w * skin.faceLift * yv * (1f - yv)
                        // Keep the face's colour as it brightens (luma alone would wash it out).
                        if (before > 0.01f) chromaScale = (yv / before).coerceIn(1f, 1.5f)
                    }
                }
                yv += t.lift * yv * (1f - yv)
                val cbv = smoothCb[i] * chromaScale
                val crv = smoothCr[i] * chromaScale
                val r = yv + 1.402f * crv
                val g = yv - 0.344136f * cbv - 0.714136f * crv
                val b = yv + 1.772f * cbv
                val a = (pixels[y * width + x] ushr 24) and 0xFF
                out[(y - y0) * width + x] = (a shl 24) or (r.toByte255() shl 16) or (g.toByte255() shl 8) or b.toByte255()
            }
        }
        return out
    }

    /** Guided filter with the image as its own guide: smooths where local variance is below [eps], keeps edges. */
    private fun guidedSelf(input: FloatArray, width: Int, rows: Int, radius: Int, eps: Float): FloatArray {
        val mean = boxBlur(input, width, rows, radius)
        val squares = FloatArray(input.size) { input[it] * input[it] }
        val meanSquares = boxBlur(squares, width, rows, radius)
        // a, b per window (reusing the arrays): q = mean(a)·I + mean(b).
        for (i in input.indices) {
            val variance = meanSquares[i] - mean[i] * mean[i]
            val a = variance / (variance + eps)
            meanSquares[i] = a
            mean[i] = (1f - a) * mean[i]
        }
        val meanA = boxBlur(meanSquares, width, rows, radius)
        val meanB = boxBlur(mean, width, rows, radius)
        return FloatArray(input.size) { meanA[it] * input[it] + meanB[it] }
    }

    /** Separable box mean over (2r+1)², edges clamped. O(1) per pixel. */
    internal fun boxBlur(src: FloatArray, width: Int, rows: Int, radius: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val window = (2 * radius + 1).toFloat()
        for (y in 0 until rows) {
            val row = y * width
            var sum = 0f
            for (k in -radius..radius) sum += src[row + k.coerceIn(0, width - 1)]
            for (x in 0 until width) {
                tmp[row + x] = sum / window
                sum += src[row + (x + radius + 1).coerceAtMost(width - 1)] - src[row + (x - radius).coerceAtLeast(0)]
            }
        }
        val out = FloatArray(src.size)
        for (x in 0 until width) {
            var sum = 0f
            for (k in -radius..radius) sum += tmp[k.coerceIn(0, rows - 1) * width + x]
            for (y in 0 until rows) {
                out[y * width + x] = sum / window
                sum += tmp[(y + radius + 1).coerceAtMost(rows - 1) * width + x] - tmp[(y - radius).coerceAtLeast(0) * width + x]
            }
        }
        return out
    }

    private fun Float.toByte255(): Int = (this * 255f).roundToInt().coerceIn(0, 255)
}
