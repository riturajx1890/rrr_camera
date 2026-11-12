package com.rrrcamera.app.camera

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Multi-frame zoom (plan PLAN_SKIN_AND_ZOOM Z1.2), the classical method
 * behind Pixel's Super Res Zoom: at digital zoom a short burst is taken,
 * the hand's tremor shifts each frame by fractions of a pixel, and merging
 * the frames at their sub-pixel offsets averages away the noise a digital
 * crop magnifies and fills in detail between pixels — real detail, nothing
 * invented. The frames reach us already scaled up by the HAL, so the gain is
 * mostly noise and aliasing, plus some detail; no model is involved.
 *
 * Pure (IntArray / FloatArray only); unit-tested in ZoomMergeTest.
 */
object ZoomMerge {

    /** Coarse search: luma at 1/[COARSE] scale, ±[COARSE_RADIUS] there. */
    private const val COARSE = 4
    private const val COARSE_RADIUS = 12
    /** Fine search: full resolution, ±[FINE_RADIUS] around the coarse result, on a centre patch. */
    private const val FINE_RADIUS = 3
    private const val PATCH = 384
    /** A frame whose pixel differs from the reference by more than this (0..255, any channel) moved: it's left out there. */
    const val MOTION_THRESHOLD = 24

    /**
     * (dx, dy) such that [candidate] at (x + dx, y + dy) shows what
     * [reference] shows at (x, y), to a fraction of a pixel.
     */
    fun estimateShift(reference: IntArray, candidate: IntArray, width: Int, height: Int): Pair<Float, Float> {
        // 1. Coarse, on box-downsampled luma.
        val cw = width / COARSE
        val ch = height / COARSE
        val refSmall = downsampleLuma(reference, width, cw, ch)
        val candSmall = downsampleLuma(candidate, width, cw, ch)
        var bestX = 0
        var bestY = 0
        var best = Double.MAX_VALUE
        val margin = COARSE_RADIUS
        for (dy in -COARSE_RADIUS..COARSE_RADIUS) {
            for (dx in -COARSE_RADIUS..COARSE_RADIUS) {
                val sad = sadSmall(refSmall, candSmall, cw, ch, dx, dy, margin)
                if (sad < best) {
                    best = sad
                    bestX = dx
                    bestY = dy
                }
            }
        }
        // 2. Fine, full resolution on a centre patch, then a parabola through the minimum.
        val cx = bestX * COARSE
        val cy = bestY * COARSE
        val patch = minOf(PATCH, width - 2 * (FINE_RADIUS + abs(cx) + 2), height - 2 * (FINE_RADIUS + abs(cy) + 2))
        if (patch < 16) return cx.toFloat() to cy.toFloat()
        val px = (width - patch) / 2
        val py = (height - patch) / 2
        val size = 2 * FINE_RADIUS + 1
        val sads = DoubleArray(size * size)
        var fx = 0
        var fy = 0
        var fineBest = Double.MAX_VALUE
        for (j in -FINE_RADIUS..FINE_RADIUS) {
            for (i in -FINE_RADIUS..FINE_RADIUS) {
                val sad = sadFull(reference, candidate, width, px, py, patch, cx + i, cy + j)
                sads[(j + FINE_RADIUS) * size + (i + FINE_RADIUS)] = sad
                if (sad < fineBest) {
                    fineBest = sad
                    fx = i
                    fy = j
                }
            }
        }
        fun at(i: Int, j: Int) = sads[(j + FINE_RADIUS) * size + (i + FINE_RADIUS)]
        val subX = if (abs(fx) < FINE_RADIUS) parabola(at(fx - 1, fy), at(fx, fy), at(fx + 1, fy)) else 0f
        val subY = if (abs(fy) < FINE_RADIUS) parabola(at(fx, fy - 1), at(fx, fy), at(fx, fy + 1)) else 0f
        return (cx + fx + subX) to (cy + fy + subY)
    }

    /** Offset of the minimum of a parabola through three equally spaced samples, in −0.5..0.5. */
    private fun parabola(left: Double, centre: Double, right: Double): Float {
        val denominator = left - 2 * centre + right
        if (denominator <= 1e-9) return 0f
        return (0.5 * (left - right) / denominator).toFloat().coerceIn(-0.5f, 0.5f)
    }

    /**
     * Sums the reference and the frames added to it, per pixel and channel,
     * leaving out any frame's pixel that moved. Memory: 3 short sums + a
     * count per pixel (7 bytes), so a 12 MP merge needs ~90 MB however many
     * frames go in. [addRows] touches only its own rows, so callers may run
     * row bands in parallel.
     */
    class Accumulator(private val reference: IntArray, private val width: Int, private val height: Int) {
        private val sumR = ShortArray(reference.size)
        private val sumG = ShortArray(reference.size)
        private val sumB = ShortArray(reference.size)
        private val count = ByteArray(reference.size)

        init {
            for (i in reference.indices) {
                val p = reference[i]
                sumR[i] = ((p ushr 16) and 0xFF).toShort()
                sumG[i] = ((p ushr 8) and 0xFF).toShort()
                sumB[i] = (p and 0xFF).toShort()
                count[i] = 1
            }
        }

        /** Adds rows [y0, y1) of [frame], sampled at (x + dx, y + dy) with bilinear interpolation. */
        fun addRows(frame: IntArray, dx: Float, dy: Float, y0: Int, y1: Int) {
            for (y in y0 until y1) {
                val sy = y + dy
                if (sy < 0f || sy > height - 1f) continue
                val iy = sy.toInt().coerceAtMost(height - 2)
                val ty = sy - iy
                for (x in 0 until width) {
                    val sx = x + dx
                    if (sx < 0f || sx > width - 1f) continue
                    val ix = sx.toInt().coerceAtMost(width - 2)
                    val tx = sx - ix
                    val a = frame[iy * width + ix]
                    val b = frame[iy * width + ix + 1]
                    val c = frame[(iy + 1) * width + ix]
                    val d = frame[(iy + 1) * width + ix + 1]
                    val r = lerp(a, b, c, d, 16, tx, ty)
                    val g = lerp(a, b, c, d, 8, tx, ty)
                    val bl = lerp(a, b, c, d, 0, tx, ty)
                    val i = y * width + x
                    val ref = reference[i]
                    if (abs(r - ((ref ushr 16) and 0xFF)) > MOTION_THRESHOLD ||
                        abs(g - ((ref ushr 8) and 0xFF)) > MOTION_THRESHOLD ||
                        abs(bl - (ref and 0xFF)) > MOTION_THRESHOLD
                    ) continue
                    sumR[i] = (sumR[i] + r).toShort()
                    sumG[i] = (sumG[i] + g).toShort()
                    sumB[i] = (sumB[i] + bl).toShort()
                    count[i] = (count[i] + 1).toByte()
                }
            }
        }

        /** Rows [y0, y1) of the merged result into [out]. */
        fun resultRows(out: IntArray, y0: Int, y1: Int) {
            for (i in y0 * width until y1 * width) {
                val n = count[i].toInt()
                val r = (sumR[i] + n / 2) / n
                val g = (sumG[i] + n / 2) / n
                val b = (sumB[i] + n / 2) / n
                out[i] = (reference[i] and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun lerp(a: Int, b: Int, c: Int, d: Int, shift: Int, tx: Float, ty: Float): Int {
        val va = (a ushr shift) and 0xFF
        val vb = (b ushr shift) and 0xFF
        val vc = (c ushr shift) and 0xFF
        val vd = (d ushr shift) and 0xFF
        val top = va + (vb - va) * tx
        val bottom = vc + (vd - vc) * tx
        return (top + (bottom - top) * ty).roundToInt()
    }

    private fun luma(p: Int): Int = (77 * ((p ushr 16) and 0xFF) + 150 * ((p ushr 8) and 0xFF) + 29 * (p and 0xFF)) shr 8

    private fun downsampleLuma(pixels: IntArray, width: Int, cw: Int, ch: Int): IntArray {
        val out = IntArray(cw * ch)
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                var sum = 0
                for (j in 0 until COARSE) for (i in 0 until COARSE) sum += luma(pixels[(y * COARSE + j) * width + x * COARSE + i])
                out[y * cw + x] = sum / (COARSE * COARSE)
            }
        }
        return out
    }

    private fun sadSmall(ref: IntArray, cand: IntArray, w: Int, h: Int, dx: Int, dy: Int, margin: Int): Double {
        var sad = 0L
        var n = 0
        var y = margin
        while (y < h - margin) {
            var x = margin
            while (x < w - margin) {
                sad += abs(ref[y * w + x] - cand[(y + dy) * w + (x + dx)])
                n++
                x += 2
            }
            y += 2
        }
        return if (n == 0) Double.MAX_VALUE else sad.toDouble() / n
    }

    private fun sadFull(ref: IntArray, cand: IntArray, width: Int, px: Int, py: Int, patch: Int, dx: Int, dy: Int): Double {
        var sad = 0L
        for (y in py until py + patch) {
            for (x in px until px + patch) {
                sad += abs(luma(ref[y * width + x]) - luma(cand[(y + dy) * width + (x + dx)]))
            }
        }
        return sad.toDouble() / (patch * patch)
    }
}
