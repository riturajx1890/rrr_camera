package com.rrrcamera.app.camera

import android.graphics.Bitmap
import android.util.Log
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

private const val TAG = "HdrMerge"

// Keeps every weight strictly positive so a pixel that's flat/zero-contrast
// and zero-saturation in every single frame (e.g. a pure gray wall) still
// gets *some* weight everywhere, instead of a 0/0 blend with no defined
// result at that pixel.
private const val WEIGHT_EPSILON = 1e-4f

// The finest band is everything above 1/BASE_FACTOR resolution; it's blended
// pixel by pixel with sharp weights. Everything coarser goes through a real
// pyramid built from a BASE_FACTOR-downsampled copy, which is small enough to
// keep in memory for every frame (1/16 of the pixels).
private const val BASE_FACTOR = 4
// Rows per band for the full-resolution detail pass.
private const val BAND_ROWS = 128

// The pyramid stops when a level would be smaller than this on either side.
private const val MIN_LEVEL_SIDE = 2

// Well-exposedness of one 0..255 channel value, precomputed: the per-pixel
// exp() calls (9 per pixel for a 3-frame bracket) were a large part of the
// time an HDR shot took to save.
private val WELL_EXPOSED = FloatArray(256) { v ->
    val d = v / 255f - 0.5f
    exp(-(d * d) / (2f * WELL_EXPOSED_SIGMA * WELL_EXPOSED_SIGMA))
}

/**
 * Classical exposure fusion (Mertens, Kautz & Van Reeth, "Exposure Fusion",
 * 2007) — blends N differently-exposed LDR frames of the same static scene
 * directly into one image, with no HDR radiance reconstruction or camera
 * response curve calibration needed. Each pixel in each frame is scored by
 * three measures (local contrast, saturation, well-exposedness); the scores
 * are combined into a weight, normalized per pixel across all frames.
 *
 * Multi-scale, as in the paper: each frequency band is blended with weights
 * smoothed to that band's scale. The earlier single-scale version blended
 * whole pixels with raw per-pixel weights, which switch abruptly between
 * brackets where one of them clips — on a smooth light falloff the tone
 * stepped backwards by up to 149 levels, the "painting" look (image-quality
 * plan Q1.1; see HdrMergeTest).
 *
 * Memory: a full Laplacian pyramid of three 12 MP frames is ~750 MB, more
 * than the heap. Only the finest band (above 1/[BASE_FACTOR] resolution) is
 * full size, and it's never stored: it's computed and blended pixel by pixel
 * in the final pass. The coarse bands come from a [BASE_FACTOR]-downsampled
 * copy of each frame (~40 MB for three 12 MP frames). Downsampling is a box
 * average and upsampling bilinear — cheaper than the paper's Gaussian
 * kernels, and enough for the coarse bands.
 */
object HdrMerge {

    /**
     * Recycles every bitmap in [frames] once its pixels are copied out —
     * callers must not use them afterward. 3 full-resolution frames held
     * simultaneously (plus the caller's own copies before this call) was a
     * real OutOfMemoryError source on-device; freeing each one immediately
     * after extracting its IntArray, rather than only after the whole
     * fusion finishes, meaningfully lowers the peak.
     *
     * The frames are aligned to the middle (normal) one first (HdrAlign).
     * Returns null when they can't be — something moved between brackets —
     * so the caller keeps the normal frame instead of a ghosted blend.
     */
    suspend fun fuse(frames: List<Bitmap>): Bitmap? = withContext(Dispatchers.Default) {
        require(frames.size >= 2) { "HDR fusion needs at least 2 frames, got ${frames.size}" }
        val width = frames[0].width
        val height = frames[0].height
        for (frame in frames) {
            require(frame.width == width && frame.height == height) {
                "All HDR frames must share the same dimensions"
            }
        }

        // Fused in the photos' own colour space and written back in it (PixelIo).
        val space = frames[frames.size / 2].pixelSpace()
        val framePixels = frames.map { frame ->
            frame.readArgb().also { frame.recycle() }
        }

        var start = System.nanoTime()
        if (!alignToMiddle(framePixels, width, height)) {
            Log.i(TAG, "brackets don't line up (motion between shots) — keeping the normal frame")
            return@withContext null
        }
        Log.i(TAG, "align: ${(System.nanoTime() - start) / 1_000_000} ms")
        start = System.nanoTime()
        val fused = fusePixelsParallel(framePixels, width, height)
        Log.i(TAG, "fuse: ${(System.nanoTime() - start) / 1_000_000} ms")
        createArgbBitmap(fused, width, height, space)
    }

    /**
     * Shifts every bracket in place onto the middle one (image-quality plan
     * Q1.2). The brackets are taken ~0.4 s apart by hand, so without this a
     * fused edge is two edges. False if any bracket's residual mismatch says
     * the motion isn't a translation (a person walked through): don't fuse.
     */
    internal fun alignToMiddle(framePixels: List<IntArray>, width: Int, height: Int): Boolean {
        val reference = framePixels[framePixels.size / 2]
        for (pixels in framePixels) {
            if (pixels === reference) continue
            val alignment = HdrAlign.align(reference, pixels, width, height)
            if (alignment.mismatch > HdrAlign.MAX_MISMATCH) return false
            NightMerge.shiftPixelsInPlace(pixels, width, height, alignment.dx, alignment.dy)
        }
        return true
    }

    /**
     * Pure pixel-array fusion — no Bitmap/Android framework dependency, so
     * it's directly unit-testable on the JVM. N packed-ARGB frames of
     * identical dimensions in, one blended frame out.
     */
    internal fun fusePixels(framePixels: List<IntArray>, width: Int, height: Int): IntArray {
        val f = Fusion(framePixels, width, height)
        f.lumaRows(0, height)
        f.baseRows(0, height)
        f.finishBase()
        f.detailRows(0, height)
        return f.out
    }

    /** [fusePixels] with both full-size passes spread over several cores — the same result. */
    internal suspend fun fusePixelsParallel(framePixels: List<IntArray>, width: Int, height: Int, threads: Int = IMAGE_THREADS): IntArray {
        val f = Fusion(framePixels, width, height)
        var start = System.nanoTime()
        forRowBands(height, BAND_ROWS, threads) { y0, y1 -> f.lumaRows(y0, y1) }
        // Bands are whole base blocks, so no two bands add into the same block.
        forRowBands(height, BASE_FACTOR * 32, threads) { y0, y1 -> f.baseRows(y0, y1) }
        val base = (System.nanoTime() - start) / 1_000_000
        start = System.nanoTime()
        f.finishBase()
        val pyramid = (System.nanoTime() - start) / 1_000_000
        start = System.nanoTime()
        forRowBands(height, BAND_ROWS, threads) { y0, y1 -> f.detailRows(y0, y1) }
        Log.i(TAG, "fuse passes: base $base ms, pyramid $pyramid ms, detail ${(System.nanoTime() - start) / 1_000_000} ms")
        return f.out
    }

    /**
     * One fusion's buffers and its two full-size passes, each over any range
     * of rows: pass 1 builds the BASE_FACTOR-downsampled copy of every frame
     * and of its normalized weight map (level 1 of the pyramid); the coarse
     * bands are blended through a pyramid; pass 2 adds the finest band.
     */
    private class Fusion(val framePixels: List<IntArray>, val width: Int, val height: Int) {
        val n = framePixels.size
        val bw = (width + BASE_FACTOR - 1) / BASE_FACTOR
        val bh = (height + BASE_FACTOR - 1) / BASE_FACTOR
        val baseImages = List(n) { FloatArray(bw * bh * 3) }
        val baseWeights = List(n) { FloatArray(bw * bh) }
        val counts = IntArray(bw * bh)
        lateinit var fusedBase: FloatArray
        val out = IntArray(width * height)

        // Each frame's luma as one byte per pixel (~12 MB per 12 MP frame):
        // the contrast term reads 5 neighbours per pixel per frame, in both
        // passes, and recomputing luma each time was most of the fuse time.
        val lumas = List(n) { ByteArray(width * height) }

        fun lumaRows(y0: Int, y1: Int) {
            for (f in 0 until n) {
                val pixels = framePixels[f]
                val luma = lumas[f]
                for (i in y0 * width until y1 * width) luma[i] = (luma(pixels[i]) * 255f + 0.5f).toInt().toByte()
            }
        }

        fun baseRows(y0: Int, y1: Int) {
            val weights = FloatArray(n)
            for (y in y0 until y1) {
                val by = y / BASE_FACTOR
                for (x in 0 until width) {
                    val b = by * bw + x / BASE_FACTOR
                    counts[b]++
                    normalizedWeights(framePixels, lumas, width, height, x, y, weights)
                    for (f in 0 until n) {
                        val p = framePixels[f][y * width + x]
                        baseWeights[f][b] += weights[f]
                        baseImages[f][b * 3] += ((p ushr 16) and 0xFF).toFloat()
                        baseImages[f][b * 3 + 1] += ((p ushr 8) and 0xFF).toFloat()
                        baseImages[f][b * 3 + 2] += (p and 0xFF).toFloat()
                    }
                }
            }
        }

        /** Averages the blocks, then blends the level-1 copies through a pyramid (coarse bands). */
        fun finishBase() {
            for (f in 0 until n) {
                for (b in 0 until bw * bh) {
                    val c = counts[b].toFloat()
                    baseWeights[f][b] /= c
                    baseImages[f][b * 3] /= c
                    baseImages[f][b * 3 + 1] /= c
                    baseImages[f][b * 3 + 2] /= c
                }
            }
            fusedBase = fusePyramid(baseImages, baseWeights, bw, bh)
        }

        // Finest band, pixel by pixel. Each frame's detail is what its level-1
        // copy doesn't hold; blended with the sharp full-res weights, then
        // added to the fused coarse bands.
        fun detailRows(y0: Int, y1: Int) {
            val alphaSource = framePixels[n / 2] // normal exposure; photos are opaque anyway
            val weights = FloatArray(n)
            // Where full-res column x samples the level-1 images: the same for
            // every row and every frame, so worked out once per band.
            val colX0 = IntArray(width)
            val colX1 = IntArray(width)
            val colTx = FloatArray(width)
            for (x in 0 until width) {
                val fx = ((x + 0.5f) * bw / width - 0.5f).coerceIn(0f, (bw - 1).toFloat())
                colX0[x] = fx.toInt()
                colX1[x] = minOf(colX0[x] + 1, bw - 1)
                colTx[x] = fx - colX0[x]
            }
            for (y in y0 until y1) {
                val fy = ((y + 0.5f) * bh / height - 0.5f).coerceIn(0f, (bh - 1).toFloat())
                val rowA = fy.toInt()
                val rowB = minOf(rowA + 1, bh - 1)
                val ty = fy - rowA
                for (x in 0 until width) {
                    val i = y * width + x
                    normalizedWeights(framePixels, lumas, width, height, x, y, weights)
                    val a00 = (rowA * bw + colX0[x]) * 3
                    val a01 = (rowA * bw + colX1[x]) * 3
                    val a10 = (rowB * bw + colX0[x]) * 3
                    val a11 = (rowB * bw + colX1[x]) * 3
                    val tx = colTx[x]
                    var r = lerp2(fusedBase, a00, a01, a10, a11, tx, ty)
                    var g = lerp2(fusedBase, a00 + 1, a01 + 1, a10 + 1, a11 + 1, tx, ty)
                    var bl = lerp2(fusedBase, a00 + 2, a01 + 2, a10 + 2, a11 + 2, tx, ty)
                    for (f in 0 until n) {
                        val p = framePixels[f][i]
                        val img = baseImages[f]
                        val w = weights[f]
                        r += w * (((p ushr 16) and 0xFF) - lerp2(img, a00, a01, a10, a11, tx, ty))
                        g += w * (((p ushr 8) and 0xFF) - lerp2(img, a00 + 1, a01 + 1, a10 + 1, a11 + 1, tx, ty))
                        bl += w * ((p and 0xFF) - lerp2(img, a00 + 2, a01 + 2, a10 + 2, a11 + 2, tx, ty))
                    }
                    val a = (alphaSource[i] ushr 24) and 0xFF
                    out[i] = (a shl 24) or (r.roundToByte() shl 16) or (g.roundToByte() shl 8) or bl.roundToByte()
                }
            }
        }
    }

    /**
     * Laplacian-pyramid blend of small 3-channel images with their weight
     * maps (already normalized per pixel across frames): Gaussian pyramids
     * by 2×2 box downsampling, Laplacian = level − up(next level), each
     * level blended with that level's weights, then collapsed.
     */
    private fun fusePyramid(images: List<FloatArray>, weights: List<FloatArray>, width: Int, height: Int): FloatArray {
        val sizes = mutableListOf(width to height)
        val imagePyramids = images.map { mutableListOf(it) }
        val weightPyramids = weights.map { mutableListOf(it) }
        while (true) {
            val (w, h) = sizes.last()
            val nw = (w + 1) / 2
            val nh = (h + 1) / 2
            if (nw < MIN_LEVEL_SIDE || nh < MIN_LEVEL_SIDE) break
            for (f in images.indices) {
                imagePyramids[f] += downsample2(imagePyramids[f].last(), w, h, 3)
                weightPyramids[f] += downsample2(weightPyramids[f].last(), w, h, 1)
            }
            sizes += nw to nh
        }

        val top = sizes.size - 1
        var collapsed = FloatArray(sizes[top].first * sizes[top].second * 3)
        for (f in images.indices) addWeighted(collapsed, imagePyramids[f][top], weightPyramids[f][top])

        for (level in top - 1 downTo 0) {
            val (w, h) = sizes[level]
            val (cw, ch) = sizes[level + 1]
            val blended = upsample2(collapsed, cw, ch, w, h)
            for (f in images.indices) {
                val laplacian = imagePyramids[f][level].copyOf()
                val expanded = upsample2(imagePyramids[f][level + 1], cw, ch, w, h)
                for (k in laplacian.indices) laplacian[k] -= expanded[k]
                addWeighted(blended, laplacian, weightPyramids[f][level])
            }
            collapsed = blended
        }
        return collapsed
    }

    /** target += image × weight, per pixel (3 channels per weight). */
    private fun addWeighted(target: FloatArray, image: FloatArray, weight: FloatArray) {
        for (p in weight.indices) {
            val w = weight[p]
            target[p * 3] += w * image[p * 3]
            target[p * 3 + 1] += w * image[p * 3 + 1]
            target[p * 3 + 2] += w * image[p * 3 + 2]
        }
    }

    private fun downsample2(src: FloatArray, w: Int, h: Int, channels: Int): FloatArray {
        val nw = (w + 1) / 2
        val nh = (h + 1) / 2
        val out = FloatArray(nw * nh * channels)
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                val x0 = 2 * x
                val y0 = 2 * y
                val x1 = minOf(x0 + 1, w - 1)
                val y1 = minOf(y0 + 1, h - 1)
                for (c in 0 until channels) {
                    out[(y * nw + x) * channels + c] = 0.25f * (
                        src[(y0 * w + x0) * channels + c] + src[(y0 * w + x1) * channels + c] +
                            src[(y1 * w + x0) * channels + c] + src[(y1 * w + x1) * channels + c]
                        )
                }
            }
        }
        return out
    }

    /** Bilinear upsample of a 3-channel image from (sw, sh) to (dw, dh), sample centres aligned. */
    private fun upsample2(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        val out = FloatArray(dw * dh * 3)
        val sample = FloatArray(3)
        for (y in 0 until dh) {
            for (x in 0 until dw) {
                bilinear(src, sw, sh, (x + 0.5f) * sw / dw - 0.5f, (y + 0.5f) * sh / dh - 0.5f, sample)
                out[(y * dw + x) * 3] = sample[0]
                out[(y * dw + x) * 3 + 1] = sample[1]
                out[(y * dw + x) * 3 + 2] = sample[2]
            }
        }
        return out
    }

    private fun bilinear(src: FloatArray, w: Int, h: Int, fx: Float, fy: Float, out: FloatArray) {
        val cx = fx.coerceIn(0f, (w - 1).toFloat())
        val cy = fy.coerceIn(0f, (h - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = minOf(x0 + 1, w - 1)
        val y1 = minOf(y0 + 1, h - 1)
        val tx = cx - x0
        val ty = cy - y0
        for (c in 0 until 3) {
            val top = src[(y0 * w + x0) * 3 + c] * (1 - tx) + src[(y0 * w + x1) * 3 + c] * tx
            val bottom = src[(y1 * w + x0) * 3 + c] * (1 - tx) + src[(y1 * w + x1) * 3 + c] * tx
            out[c] = top * (1 - ty) + bottom * ty
        }
    }

    /** Bilinear blend of src[a00], src[a01] (along x by [tx]) and src[a10], src[a11], then along y by [ty]. */
    private fun lerp2(src: FloatArray, a00: Int, a01: Int, a10: Int, a11: Int, tx: Float, ty: Float): Float {
        val top = src[a00] * (1 - tx) + src[a01] * tx
        val bottom = src[a10] * (1 - tx) + src[a11] * tx
        return top * (1 - ty) + bottom * ty
    }

    /** Fills [out] with every frame's weight at (x, y), normalized to sum to 1. */
    private fun normalizedWeights(framePixels: List<IntArray>, lumas: List<ByteArray>, width: Int, height: Int, x: Int, y: Int, out: FloatArray) {
        var sum = 0f
        for (f in framePixels.indices) {
            val w = weightAt(framePixels[f], lumas[f], width, height, x, y)
            out[f] = w
            sum += w
        }
        for (f in framePixels.indices) out[f] /= sum
    }

    /** Contrast × saturation × well-exposedness at one pixel (unnormalized, always > 0). */
    private fun weightAt(pixels: IntArray, luma: ByteArray, width: Int, height: Int, x: Int, y: Int): Float {
        val i = y * width + x
        val p = pixels[i]
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF

        // Local contrast: a 4-neighbour Laplacian on luma (edges clamped to the centre pixel), in 0..255.
        val center = luma[i].toInt() and 0xFF
        val up = if (y > 0) luma[i - width].toInt() and 0xFF else center
        val down = if (y < height - 1) luma[i + width].toInt() and 0xFF else center
        val left = if (x > 0) luma[i - 1].toInt() and 0xFF else center
        val right = if (x < width - 1) luma[i + 1].toInt() and 0xFF else center
        val contrast = abs(4 * center - up - down - left - right) / 255f

        // Saturation: standard deviation of R/G/B — gray scores 0, vivid scores higher.
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mean = (rf + gf + bf) / 3f
        val dr = rf - mean
        val dg = gf - mean
        val db = bf - mean
        val saturation = sqrt((dr * dr + dg * dg + db * db) / 3f)

        // Well-exposedness: each channel's closeness to mid-gray, multiplied —
        // near-black or near-white in any channel scores low.
        val wellExposed = WELL_EXPOSED[r] * WELL_EXPOSED[g] * WELL_EXPOSED[b]

        return (contrast + WEIGHT_EPSILON) * (saturation + WEIGHT_EPSILON) * (wellExposed + WEIGHT_EPSILON)
    }

    private fun luma(p: Int): Float =
        (0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF)) / 255f

    private fun Float.roundToByte(): Int = this.roundToInt().coerceIn(0, 255)
}
