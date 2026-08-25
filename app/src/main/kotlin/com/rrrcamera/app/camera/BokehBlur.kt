package com.rrrcamera.app.camera

import android.graphics.Bitmap
import kotlin.math.roundToInt

private const val BLUR_RADIUS = 14

/**
 * Approximated depth-of-field: one fixed-radius separable box blur of the
 * full image, then a per-pixel linear blend between the original and that
 * blurred version using a continuous [0,1] blur-amount map (see
 * CapturePortraitUseCase.computeBlurAmount). This is a real, graduated
 * blur — not a flat mask cutout, since blur strength varies continuously
 * with both segmentation confidence and depth — but it IS an
 * approximation of true optical depth-of-field: every background pixel
 * blends toward the *same* blur radius, rather than farther objects using
 * a genuinely larger blur kernel than nearer ones. A real per-pixel-
 * variable-radius blur is substantially more expensive to compute; blending
 * toward one fixed strong blur by a graduated amount is the standard cheap
 * approximation mobile portrait modes use for exactly this tradeoff.
 */
object BokehBlur {

    /**
     * [blurAmount] is indexed at [maskWidth]x[maskHeight] (the ML models'
     * native 256x256, not [photo]'s resolution) — nearest-neighbor sampled
     * up to the photo's actual size, since a smooth per-pixel blur-amount
     * map doesn't need per-pixel-accurate upsampling to look right.
     */
    fun apply(photo: Bitmap, blurAmount: FloatArray, maskWidth: Int, maskHeight: Int): Bitmap {
        val width = photo.width
        val height = photo.height
        val original = IntArray(width * height)
        photo.getPixels(original, 0, width, 0, 0, width, height)

        val output = applyPixels(original, width, height, blurAmount, maskWidth, maskHeight)

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(output, 0, width, 0, 0, width, height)
        return result
    }

    /**
     * Pure pixel-array version of [apply] — no Bitmap/Android framework
     * dependency, so it's directly unit-testable on the JVM.
     */
    internal fun applyPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        blurAmount: FloatArray,
        maskWidth: Int,
        maskHeight: Int
    ): IntArray {
        val blurred = boxBlur(pixels, width, height, BLUR_RADIUS)

        val output = IntArray(width * height)
        for (y in 0 until height) {
            val my = (y * maskHeight / height).coerceIn(0, maskHeight - 1)
            for (x in 0 until width) {
                val mx = (x * maskWidth / width).coerceIn(0, maskWidth - 1)
                val amount = blurAmount[my * maskWidth + mx]
                val i = y * width + x
                output[i] = lerpPixel(pixels[i], blurred[i], amount)
            }
        }
        return output
    }

    private fun lerpPixel(a: Int, b: Int, t: Float): Int {
        val alpha = (a ushr 24) and 0xFF
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * t).roundToInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).roundToInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (r shl 16) or (g shl 8) or bl
    }

    /** Separable box blur — a horizontal pass then a vertical pass, each a sliding-window running sum (O(1) per pixel regardless of radius). */
    private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val horizontal = IntArray(pixels.size)
        boxBlurPass(pixels, horizontal, width, height, radius, horizontalPass = true)
        val result = IntArray(pixels.size)
        boxBlurPass(horizontal, result, width, height, radius, horizontalPass = false)
        return result
    }

    private fun boxBlurPass(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int, horizontalPass: Boolean) {
        val lineLength = if (horizontalPass) width else height
        val lineCount = if (horizontalPass) height else width
        val windowSize = radius * 2 + 1

        for (line in 0 until lineCount) {
            fun pixelAt(pos: Int): Int {
                val clamped = pos.coerceIn(0, lineLength - 1)
                return if (horizontalPass) src[line * width + clamped] else src[clamped * width + line]
            }
            fun setAt(pos: Int, value: Int) {
                if (horizontalPass) dst[line * width + pos] = value else dst[pos * width + line] = value
            }

            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (k in -radius..radius) {
                val p = pixelAt(k)
                sumA += (p ushr 24) and 0xFF
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }

            for (pos in 0 until lineLength) {
                setAt(
                    pos,
                    ((sumA / windowSize) shl 24) or
                        ((sumR / windowSize) shl 16) or
                        ((sumG / windowSize) shl 8) or
                        (sumB / windowSize)
                )

                if (pos < lineLength - 1) {
                    val outgoing = pixelAt(pos - radius)
                    val incoming = pixelAt(pos + radius + 1)
                    sumA += ((incoming ushr 24) and 0xFF) - ((outgoing ushr 24) and 0xFF)
                    sumR += ((incoming ushr 16) and 0xFF) - ((outgoing ushr 16) and 0xFF)
                    sumG += ((incoming ushr 8) and 0xFF) - ((outgoing ushr 8) and 0xFF)
                    sumB += (incoming and 0xFF) - (outgoing and 0xFF)
                }
            }
        }
    }
}
