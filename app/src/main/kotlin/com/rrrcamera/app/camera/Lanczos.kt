package com.rrrcamera.app.camera

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Lanczos-3 resampling of packed ARGB pixels: the baseline super-resolution
 * is judged against (design-review plan Phase 5.3). A learned upscale has
 * to look better than this, not just better than the HAL's own crop
 * upscale, to earn its seconds. Separable (rows, then columns); when
 * shrinking the kernel widens so it also filters. Pure; unit-tested in
 * LanczosTest.
 */
object Lanczos {
    private const val LOBES = 3

    fun resize(src: IntArray, width: Int, height: Int, outWidth: Int, outHeight: Int): IntArray {
        require(src.size == width * height) { "pixels don't match ${width}x$height" }
        require(outWidth > 0 && outHeight > 0) { "empty output" }
        val horizontal = Taps.of(width, outWidth)
        val rows = IntArray(outWidth * height)
        for (y in 0 until height) {
            for (x in 0 until outWidth) rows[y * outWidth + x] = horizontal.apply(x) { i -> src[y * width + i] }
        }
        val vertical = Taps.of(height, outHeight)
        val out = IntArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            for (x in 0 until outWidth) out[y * outWidth + x] = vertical.apply(y) { i -> rows[i * outWidth + x] }
        }
        return out
    }

    /** For each output position: the first input index and normalised weights. */
    private class Taps(val first: IntArray, val weights: Array<FloatArray>) {
        inline fun apply(o: Int, pixel: (Int) -> Int): Int {
            val w = weights[o]
            val start = first[o]
            var a = 0f
            var r = 0f
            var g = 0f
            var b = 0f
            for (k in w.indices) {
                val p = pixel(start + k)
                a += w[k] * ((p ushr 24) and 0xFF)
                r += w[k] * ((p ushr 16) and 0xFF)
                g += w[k] * ((p ushr 8) and 0xFF)
                b += w[k] * (p and 0xFF)
            }
            return (clamp(a) shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
        }

        companion object {
            fun of(inSize: Int, outSize: Int): Taps {
                val scale = inSize.toDouble() / outSize
                val stretch = maxOf(1.0, scale) // shrinking: widen the kernel
                val support = LOBES * stretch
                val first = IntArray(outSize)
                val weights = Array(outSize) { o ->
                    val center = (o + 0.5) * scale - 0.5
                    val lo = maxOf(0, floor(center - support).toInt() + 1)
                    val hi = minOf(inSize - 1, ceil(center + support).toInt() - 1).coerceAtLeast(lo)
                    first[o] = lo
                    val w = FloatArray(hi - lo + 1) { k -> kernel((lo + k - center) / stretch).toFloat() }
                    val sum = w.sum()
                    if (sum != 0f) for (k in w.indices) w[k] /= sum else w[(center.roundToInt() - lo).coerceIn(0, w.size - 1)] = 1f
                    w
                }
                return Taps(first, weights)
            }

            private fun kernel(x: Double): Double {
                val ax = abs(x)
                if (ax < 1e-9) return 1.0
                if (ax >= LOBES) return 0.0
                val px = PI * x
                return LOBES * sin(px) * sin(px / LOBES) / (px * px)
            }

            private fun clamp(v: Float): Int = v.roundToInt().coerceIn(0, 255)
        }
    }
}
