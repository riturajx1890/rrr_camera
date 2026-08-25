package com.rrrcamera.app.camera

import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.core.tuning.SkinToneConstants
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.pow

private const val TAG = "SkinToneCorrection"
private const val RAD_TO_DEG = 180.0 / Math.PI

enum class SkinToneCategory { VERY_LIGHT, LIGHT, INTERMEDIATE, TAN, BROWN, DARK }

/**
 * Classical (non-ML) skin-tone detection, layered on top of Step 26's
 * person segmentation mask.
 *
 * What this actually protects against: BokehBlur (Step 27) blends toward a
 * heavily blurred version of the frame at the mask's soft edges (hair,
 * jaw, ears) — without this pass, that blend can bleed background color
 * into the subject's actual skin at those edges, subtly shifting the
 * rendered tone away from reality depending on whatever happens to be
 * behind them. This pass detects skin-colored pixels within the person
 * mask (via a classic YCbCr chrominance range, not ML) and forces their
 * blur amount to zero, so skin tone is always read from the real capture,
 * never from a blend with the background.
 *
 * It does NOT attempt to shift detected skin toward some "corrected"
 * value — there's no ground truth to correct toward without real
 * per-subject calibration data this project doesn't have, and fabricating
 * one would risk exactly the kind of inaccurate rendering this step exists
 * to prevent (see the "auto-lightened toward a 'fair' average" concern
 * this step was scoped around). What it protects is real and verifiable:
 * the tone that was actually captured, kept intact instead of contaminated
 * by the blur pass.
 */
object SkinToneCorrection {

    /** Zeroes [blurAmount] at pixels classified as skin, in place. [photo] is sampled down to [maskWidth]x[maskHeight] to match. */
    fun protectSkinFromBlur(photo: Bitmap, personMask: FloatArray, blurAmount: FloatArray, maskWidth: Int, maskHeight: Int) {
        val pixels = sampleBitmapAt(photo, maskWidth, maskHeight)
        protectSkinFromBlurPixels(pixels, personMask, blurAmount)
    }

    /** Pure pixel-array version of [protectSkinFromBlur] — no Bitmap dependency, directly unit-testable. */
    internal fun protectSkinFromBlurPixels(pixels: IntArray, personMask: FloatArray, blurAmount: FloatArray) {
        require(pixels.size == personMask.size && personMask.size == blurAmount.size) {
            "pixels, personMask, and blurAmount must all be the same size"
        }
        for (i in blurAmount.indices) {
            if (personMask[i] > 0.5f && isSkinColor(pixels[i])) {
                blurAmount[i] = 0f
            }
        }
    }

    /**
     * Logs the average CIELAB-based tone category for skin-classified
     * pixels within the person mask — a real, verifiable-per-lighting-
     * condition debug signal (per this step's own test: capture the same
     * subject across 3+ lighting conditions and confirm the reading stays
     * consistent), since there's no capture UI yet to show this visually.
     */
    fun logSkinToneReading(photo: Bitmap, personMask: FloatArray, maskWidth: Int, maskHeight: Int) {
        val pixels = sampleBitmapAt(photo, maskWidth, maskHeight)
        var sumIta = 0f
        var count = 0
        for (i in pixels.indices) {
            if (personMask[i] > 0.5f && isSkinColor(pixels[i])) {
                sumIta += individualTypologyAngle(pixels[i])
                count++
            }
        }
        if (count == 0) {
            Log.d(TAG, "logSkinToneReading: no skin-classified pixels found in frame")
            return
        }
        val avgIta = sumIta / count
        Log.d(TAG, "logSkinToneReading: avgITA=$avgIta category=${classify(avgIta)} skinPixels=$count/${pixels.size}")
    }

    internal fun classify(ita: Float): SkinToneCategory = when {
        ita > SkinToneConstants.ITA_VERY_LIGHT -> SkinToneCategory.VERY_LIGHT
        ita > SkinToneConstants.ITA_LIGHT -> SkinToneCategory.LIGHT
        ita > SkinToneConstants.ITA_INTERMEDIATE -> SkinToneCategory.INTERMEDIATE
        ita > SkinToneConstants.ITA_TAN -> SkinToneCategory.TAN
        ita > SkinToneConstants.ITA_BROWN -> SkinToneCategory.BROWN
        else -> SkinToneCategory.DARK
    }

    /** Classic YCbCr (BT.601) chrominance-range skin heuristic — see SkinToneConstants for the sourcing caveat on the exact bounds. */
    internal fun isSkinColor(rgb: Int): Boolean {
        val r = (rgb ushr 16) and 0xFF
        val g = (rgb ushr 8) and 0xFF
        val b = rgb and 0xFF
        val cb = -0.168736f * r - 0.331264f * g + 0.5f * b + 128f
        val cr = 0.5f * r - 0.418688f * g - 0.081312f * b + 128f
        return cb in SkinToneConstants.SKIN_CB_MIN..SkinToneConstants.SKIN_CB_MAX &&
            cr in SkinToneConstants.SKIN_CR_MIN..SkinToneConstants.SKIN_CR_MAX
    }

    /** Standard sRGB -> linear -> CIEXYZ (D65) -> CIELAB -> ITA° pipeline. */
    internal fun individualTypologyAngle(rgb: Int): Float {
        val r = ((rgb ushr 16) and 0xFF) / 255f
        val g = ((rgb ushr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f

        val rl = srgbToLinear(r)
        val gl = srgbToLinear(g)
        val bl = srgbToLinear(b)

        val y = SkinToneConstants.XYZ_R_Y * rl + SkinToneConstants.XYZ_G_Y * gl + SkinToneConstants.XYZ_B_Y * bl
        val z = SkinToneConstants.XYZ_R_Z * rl + SkinToneConstants.XYZ_G_Z * gl + SkinToneConstants.XYZ_B_Z * bl

        val fy = labF(y / SkinToneConstants.D65_WHITE_Y)
        val fz = labF(z / SkinToneConstants.D65_WHITE_Z)

        val lStar = 116f * fy - 16f
        val bStar = 200f * (fy - fz)

        // atan2 rather than the textbook atan(delta/bStar): for realistic
        // skin tones b* is always positive (warm-leaning), where atan2 and
        // atan of the ratio agree exactly — atan2 additionally stays
        // well-defined at bStar == 0 instead of dividing by zero.
        return (atan2((lStar - 50f).toDouble(), bStar.toDouble()) * RAD_TO_DEG).toFloat()
    }

    private fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    private fun labF(t: Float): Float {
        val delta = 6f / 29f
        return if (t > delta * delta * delta) cbrt(t.toDouble()).toFloat() else t / (3f * delta * delta) + 4f / 29f
    }

    private fun sampleBitmapAt(bitmap: Bitmap, width: Int, height: Int): IntArray {
        val scaled = if (bitmap.width == width && bitmap.height == height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels
    }
}
