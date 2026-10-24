package com.rrrcamera.app.camera

import com.rrrcamera.app.core.tuning.FilterProfile

internal const val LUMA_R = 0.2126f
internal const val LUMA_G = 0.7152f
internal const val LUMA_B = 0.0722f

/** Output equals input at all 5 control points — a no-op tone curve. */
val IDENTITY_TONE_CURVE: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

/**
 * 5 output values (y) for input x = 0, 0.25, 0.5, 0.75, 1.0, evaluated as a
 * smooth Catmull-Rom curve (see evaluateToneCurve) rather than a linear
 * scale+clip.
 *
 * contrast_black in the AGC reference (1.45-2.50 across these filters) is
 * not a literal linear gain — it's a label paired with a real 5-point
 * tone_custom curve that Google Camera's own rendering actually uses. Every
 * sourced tone_custom curve maps the full [0,1] input range to [0,1] output
 * with no hard clipping, unlike `contrastBlack * x + offset`, which at
 * these magnitudes clips a large fraction of the tonal range independently
 * per R/G/B channel — and since a real pixel's channels sit at different
 * distances from that cutoff, different channels clip in different places,
 * producing blotches of unrelated hues. Using the real tone_custom points
 * removes the hard clip entirely.
 *
 * Main has no tone_custom in the AGC reference, so its curve is synthesized
 * from its (mild, 0.85) contrastBlack using the old linear formula — this
 * reproduces exactly what Main already looked like, which was never the
 * source of the clipping problem.
 */
fun toneCurvePoints(profile: FilterProfile): FloatArray {
    val curve = profile.toneCurve
    if (curve != null) {
        check(curve.size == 5) { "toneCurve must have exactly 5 points, got ${curve.size}" }
        return curve.toFloatArray()
    }
    val contrast = profile.contrastBlack
    val offset = 0.5f - 0.5f * contrast
    val xs = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    return FloatArray(5) { i -> (contrast * xs[i] + offset).coerceIn(0f, 1f) }
}

/**
 * Evaluates a 5-point tone curve at x using a clamped Catmull-Rom spline.
 * The 5 points sit at input x = 0, 0.25, 0.5, 0.75, 1.0 (4 segments). The
 * boundary segments use a linearly-extrapolated phantom point (2*p - next)
 * rather than duplicating the endpoint, so the curve reproduces a straight
 * line exactly when the control points are themselves collinear (e.g.
 * IDENTITY_TONE_CURVE) — duplicating the endpoint instead would very
 * slightly bend the first/last segment even for an identity curve.
 */
fun evaluateToneCurve(curve: FloatArray, x: Float): Float {
    check(curve.size == 5) { "toneCurve must have exactly 5 points, got ${curve.size}" }
    val xc = x.coerceIn(0f, 1f)
    val segF = xc * 4f
    val seg = segF.coerceAtMost(3f).toInt()
    val t = segF - seg

    val p0: Float
    val p1: Float
    val p2: Float
    val p3: Float
    when (seg) {
        0 -> {
            p1 = curve[0]; p2 = curve[1]; p3 = curve[2]
            p0 = 2f * p1 - p2
        }
        1 -> {
            p0 = curve[0]; p1 = curve[1]; p2 = curve[2]; p3 = curve[3]
        }
        2 -> {
            p0 = curve[1]; p1 = curve[2]; p2 = curve[3]; p3 = curve[4]
        }
        else -> {
            p0 = curve[2]; p1 = curve[3]; p2 = curve[4]
            p3 = 2f * p2 - p1
        }
    }
    return catmullRom(p0, p1, p2, p3, t).coerceIn(0f, 1f)
}

private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
    val t2 = t * t
    val t3 = t2 * t
    return 0.5f * (
        (2f * p1) +
        (-p0 + p2) * t +
        (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
        (-p0 + 3f * p1 - 3f * p2 + p3) * t3
    )
}

/**
 * out = saturation*channel + (1-saturation)*luma, applied identically to
 * R/G/B — a standard luminance-preserving saturation mix (Rec.709 weights).
 * Returns (r, g, b).
 */
fun applySaturation(r: Float, g: Float, b: Float, saturation: Float): Triple<Float, Float, Float> {
    if (saturation == 1f) return Triple(r, g, b)
    val luma = LUMA_R * r + LUMA_G * g + LUMA_B * b
    val invSat = 1f - saturation
    return Triple(
        saturation * r + invSat * luma,
        saturation * g + invSat * luma,
        saturation * b + invSat * luma
    )
}
