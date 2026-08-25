package com.rrrcamera.app.camera

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Standard deviation of the Gaussian used to score how close a channel sits
// to mid-gray (0.5) — this value (0.2) is the one from Mertens et al.'s own
// paper/reference implementation, not a guess.
private const val WELL_EXPOSED_SIGMA = 0.2f

// Keeps every weight strictly positive so a pixel that's flat/zero-contrast
// and zero-saturation in every single frame (e.g. a pure gray wall) still
// gets *some* weight everywhere, instead of a 0/0 blend with no defined
// result at that pixel.
private const val WEIGHT_EPSILON = 1e-4f

/**
 * Classical exposure fusion (Mertens, Kautz & Van Reeth, "Exposure Fusion",
 * 2007) — blends N differently-exposed LDR frames of the same static scene
 * directly into one image, with no HDR radiance reconstruction or camera
 * response curve calibration needed. Each pixel in each frame is scored by
 * three measures (local contrast, saturation, well-exposedness); the scores
 * are combined into a weight, normalized per pixel across all frames, and
 * used to blend the frames directly.
 *
 * This is the single-scale variant — a direct per-pixel weighted average,
 * no Laplacian pyramid decomposition. The original paper's full version
 * blends each pyramid level separately, which avoids visible seams on
 * scenes with sharp local exposure differences; this simpler version can
 * show faint blending edges in those cases. That's a real, well-defined
 * upgrade path (add pyramid blending here) if it turns out to matter in
 * practice, not a different algorithm — not implemented now to keep the
 * first working version simple and verifiable.
 */
object HdrMerge {

    /**
     * Recycles every bitmap in [frames] once its pixels are copied out —
     * callers must not use them afterward. 3 full-resolution frames held
     * simultaneously (plus the caller's own copies before this call) was a
     * real OutOfMemoryError source on-device; freeing each one immediately
     * after extracting its IntArray, rather than only after the whole
     * fusion finishes, meaningfully lowers the peak.
     */
    suspend fun fuse(frames: List<Bitmap>): Bitmap = withContext(Dispatchers.Default) {
        require(frames.size >= 2) { "HDR fusion needs at least 2 frames, got ${frames.size}" }
        val width = frames[0].width
        val height = frames[0].height
        for (frame in frames) {
            require(frame.width == width && frame.height == height) {
                "All HDR frames must share the same dimensions"
            }
        }

        val framePixels = frames.map { frame ->
            val pixels = IntArray(width * height)
            frame.getPixels(pixels, 0, width, 0, 0, width, height)
            frame.recycle()
            pixels
        }

        val outPixels = fusePixels(framePixels, width, height)

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        output
    }

    /**
     * Pure pixel-array fusion — no Bitmap/Android framework dependency, so
     * it's directly unit-testable on the JVM. Same contract as [fuse]: N
     * packed-ARGB frames of identical dimensions in, one blended frame out.
     */
    internal fun fusePixels(framePixels: List<IntArray>, width: Int, height: Int): IntArray {
        val weights = framePixels.map { pixels -> computeWeights(pixels, width, height) }
        normalizeWeights(weights)

        // Alpha isn't part of the fusion — camera photos are always opaque,
        // so just carry it over from whichever frame sits in the middle of
        // the bracket (the normal exposure).
        val alphaSource = framePixels[framePixels.size / 2]

        val outPixels = IntArray(width * height)
        for (i in outPixels.indices) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (f in framePixels.indices) {
                val w = weights[f][i]
                val p = framePixels[f][i]
                r += w * ((p ushr 16) and 0xFF)
                g += w * ((p ushr 8) and 0xFF)
                b += w * (p and 0xFF)
            }
            val a = (alphaSource[i] ushr 24) and 0xFF
            outPixels[i] = (a shl 24) or (r.roundToByte() shl 16) or (g.roundToByte() shl 8) or b.roundToByte()
        }
        return outPixels
    }

    /** Per-pixel weight = contrast * saturation * well-exposedness (unnormalized, always > 0). */
    private fun computeWeights(pixels: IntArray, width: Int, height: Int): FloatArray {
        val luma = FloatArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        }

        val weights = FloatArray(pixels.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val p = pixels[i]
                val rf = ((p ushr 16) and 0xFF) / 255f
                val gf = ((p ushr 8) and 0xFF) / 255f
                val bf = (p and 0xFF) / 255f

                // Local contrast: a simple 4-neighbor Laplacian on luma
                // (edges clamped to the center pixel, not wrapped/mirrored).
                val center = luma[i]
                val up = if (y > 0) luma[i - width] else center
                val down = if (y < height - 1) luma[i + width] else center
                val left = if (x > 0) luma[i - 1] else center
                val right = if (x < width - 1) luma[i + 1] else center
                val contrast = abs(4f * center - up - down - left - right)

                // Saturation: standard deviation of the R/G/B channels — a
                // gray pixel scores 0, a vivid/colorful one scores higher.
                val mean = (rf + gf + bf) / 3f
                val dr = rf - mean
                val dg = gf - mean
                val db = bf - mean
                val saturation = sqrt((dr * dr + dg * dg + db * db) / 3f)

                // Well-exposedness: each channel scored by closeness to mid-
                // gray via a Gaussian, multiplied across channels — a pixel
                // near-black or near-white in any channel scores low.
                val wellExposed = gauss(rf) * gauss(gf) * gauss(bf)

                weights[i] = (contrast + WEIGHT_EPSILON) * (saturation + WEIGHT_EPSILON) * (wellExposed + WEIGHT_EPSILON)
            }
        }
        return weights
    }

    private fun gauss(x: Float): Float {
        val d = x - 0.5f
        return exp(-(d * d) / (2f * WELL_EXPOSED_SIGMA * WELL_EXPOSED_SIGMA))
    }

    /** Mutates [weights] in place so every pixel's weights across all frames sum to 1. */
    private fun normalizeWeights(weights: List<FloatArray>) {
        val pixelCount = weights[0].size
        for (i in 0 until pixelCount) {
            var sum = 0f
            for (w in weights) sum += w[i]
            for (w in weights) w[i] /= sum
        }
    }

    private fun Float.roundToByte(): Int = this.roundToInt().coerceIn(0, 255)
}
