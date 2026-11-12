package com.rrrcamera.app.camera

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.sqrt

/**
 * How CleanPhoto treats skin in one photo (plan PLAN_SKIN_AND_ZOOM S3), from
 * the skin mask and the small copy of the photo it was computed on. Pure;
 * unit-tested in SkinRenderingTest.
 *
 * - On skin: more luma denoise, much less sharpening (no grainy or
 *   "crunchy" skin); pores above the noise threshold stay.
 * - [faceLift] > 0 only for a backlit face — clearly darker than the rest of
 *   the frame — and only on the face (a soft weight map, [faceWeight]).
 * - Skin colour is measured ([skinLab]) but never changed here: colour
 *   correction waits for reference photos (S0), and never alters a person's
 *   own tone.
 */
class SkinRendering(
    val mask: SkinMask,
    /** Strength of the face lift curve y += k·y·(1−y) at full face weight; 0 = none. */
    val faceLift: Float,
    /** Where the lift applies, 0..1 at mask resolution: face skin, softened to cover eyes and brows. */
    val faceWeight: FloatArray,
    /** Mean Lab of the skin (L 0..100), for the log; null without enough skin. */
    val skinLab: Triple<Float, Float, Float>?
) {
    /** Skin weight at full-resolution pixel (x, y) of a [width]×[height] photo. */
    fun skinAt(x: Int, y: Int, width: Int, height: Int): Float = sample(mask.skin, x, y, width, height)

    fun faceAt(x: Int, y: Int, width: Int, height: Int): Float = sample(faceWeight, x, y, width, height)

    private fun sample(map: FloatArray, x: Int, y: Int, width: Int, height: Int): Float {
        val mw = mask.width
        val mh = mask.height
        val fx = ((x + 0.5f) * mw / width - 0.5f).coerceIn(0f, (mw - 1).toFloat())
        val fy = ((y + 0.5f) * mh / height - 0.5f).coerceIn(0f, (mh - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = minOf(x0 + 1, mw - 1)
        val y1 = minOf(y0 + 1, mh - 1)
        val tx = fx - x0
        val ty = fy - y0
        val top = map[y0 * mw + x0] * (1 - tx) + map[y0 * mw + x1] * tx
        val bottom = map[y1 * mw + x0] * (1 - tx) + map[y1 * mw + x1] * tx
        return top * (1 - ty) + bottom * ty
    }

    companion object {
        /** Skin is denoised at least this strongly (CleanTuning's scale: 1 = full guided filter). */
        const val SKIN_DENOISE = 1.0f
        /** Share of the sharpening removed on skin. */
        const val SKIN_SHARPEN_CUT = 0.8f
        /** A face is "backlit" when it's this much darker (0..1 luma) than the frame around it… */
        const val BACKLIT_MARGIN = 0.10f
        /** …and below this brightness. */
        const val DARK_FACE = 0.40f
        /** The lift aims the face's mean here, never above the frame's own mean. */
        const val FACE_TARGET = 0.45f
        /** Upper bound on the lift curve's strength (≈ +0.8 EV at mid-shadow), so it never looks like a spotlight. */
        const val MAX_FACE_LIFT = 0.6f
        private const val FACE_SOFTEN_RADIUS = 6
        private const val MIN_SKIN_PIXELS = 64

        /** [smallPixels]: the photo at the mask's resolution (what the model saw). */
        fun plan(mask: SkinMask, smallPixels: IntArray): SkinRendering {
            require(smallPixels.size == mask.width * mask.height) { "small photo must match the mask" }
            var faceSum = 0f
            var faceCount = 0
            var frameSum = 0f
            var skinR = 0.0
            var skinG = 0.0
            var skinB = 0.0
            var skinCount = 0
            for (i in smallPixels.indices) {
                val p = smallPixels[i]
                val r = ((p ushr 16) and 0xFF) / 255f
                val g = ((p ushr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                frameSum += luma
                if (mask.faceSkin[i] >= 0.5f) {
                    faceSum += luma
                    faceCount++
                }
                if (mask.skin[i] >= 0.5f) {
                    skinR += r
                    skinG += g
                    skinB += b
                    skinCount++
                }
            }
            val lift = if (faceCount >= MIN_SKIN_PIXELS) {
                faceLiftFor(faceSum / faceCount, frameSum / smallPixels.size)
            } else 0f
            val lab = if (skinCount >= MIN_SKIN_PIXELS) {
                srgbToLab((skinR / skinCount).toFloat(), (skinG / skinCount).toFloat(), (skinB / skinCount).toFloat())
            } else null
            val weight = CleanPhoto.boxBlur(mask.faceSkin, mask.width, mask.height, FACE_SOFTEN_RADIUS)
            return SkinRendering(mask, lift, weight, lab)
        }

        /**
         * The curve y += k·y·(1−y) moves mean luma m to about m + k·m·(1−m);
         * k is chosen to bring a backlit face to [FACE_TARGET] (or the frame
         * mean, if that's lower), capped at [MAX_FACE_LIFT]. 0 when the face
         * isn't backlit.
         */
        internal fun faceLiftFor(faceMean: Float, frameMean: Float): Float {
            if (faceMean >= DARK_FACE || faceMean > frameMean - BACKLIT_MARGIN || faceMean <= 0.01f) return 0f
            val target = minOf(FACE_TARGET, frameMean)
            val k = (target - faceMean) / (faceMean * (1f - faceMean))
            return k.coerceIn(0f, MAX_FACE_LIFT)
        }

        /** sRGB (0..1) → CIELAB (D65), with hue for the log. */
        internal fun srgbToLab(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
            fun lin(c: Float) = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            val rl = lin(r)
            val gl = lin(g)
            val bl = lin(b)
            val x = (0.4124f * rl + 0.3576f * gl + 0.1805f * bl) / 0.95047f
            val y = 0.2126f * rl + 0.7152f * gl + 0.0722f * bl
            val z = (0.0193f * rl + 0.1192f * gl + 0.9505f * bl) / 1.08883f
            fun f(t: Float) = if (t > 0.008856f) cbrt(t) else 7.787f * t + 16f / 116f
            val fx = f(x)
            val fy = f(y)
            val fz = f(z)
            return Triple(116f * fy - 16f, 500f * (fx - fy), 200f * (fy - fz))
        }

        /** Lab hue angle in degrees (0..360) and chroma, for logging skin colour. */
        fun hueChroma(lab: Triple<Float, Float, Float>): Pair<Float, Float> {
            val (_, a, b) = lab
            val hue = Math.toDegrees(atan2(b.toDouble(), a.toDouble())).toFloat().let { if (it < 0) it + 360f else it }
            return hue to sqrt(a * a + b * b)
        }
    }
}
