package com.rrrcamera.app.camera

import com.rrrcamera.app.core.tuning.FilterProfile

/**
 * The live-preview version of a filter — so what the viewfinder shows is
 * what FilterRenderer saves. Before, picking a filter changed nothing on
 * screen; it was only applied after the shot.
 *
 * The preview is a 4×5 colour matrix (Android's ColorMatrix layout, applied
 * by the TextureView's layer paint, no per-pixel work): brightness and the
 * tone curve as the straight line through the curve at 25 % and 75 %, then
 * saturation. The capture still uses the exact curve; the line matches it
 * in the mid-tones, where it matters most. Vignette is drawn as an overlay
 * by the viewfinder. Pure — unit-tested.
 */
object FilterPreview {

    /** Row-major 4×5 matrix: out = M × (r, g, b, a, 1), colour channels and the offset column in 0..255. */
    fun colorMatrix(profile: FilterProfile): FloatArray {
        val curve = toneCurvePoints(profile)
        fun tone(x: Float) = evaluateToneCurve(curve, (x + profile.brightness).coerceIn(0f, 1f))
        val slope = (tone(0.75f) - tone(0.25f)) / 0.5f
        val offset = tone(0.5f) - slope * 0.5f // at 0..1 scale

        val s = profile.saturation
        val inv = 1f - s
        // Saturation rows (each sums to 1) times the per-channel line; because
        // each row sums to 1 the line's offset passes through unchanged.
        val rows = arrayOf(
            floatArrayOf(s + inv * LUMA_R, inv * LUMA_G, inv * LUMA_B),
            floatArrayOf(inv * LUMA_R, s + inv * LUMA_G, inv * LUMA_B),
            floatArrayOf(inv * LUMA_R, inv * LUMA_G, s + inv * LUMA_B)
        )
        val m = FloatArray(20)
        for (row in 0 until 3) {
            for (col in 0 until 3) m[row * 5 + col] = rows[row][col] * slope
            m[row * 5 + 4] = offset * 255f
        }
        m[18] = 1f // alpha unchanged
        return m
    }

    /** True when the matrix would leave every colour as it is (no layer paint needed). */
    fun isIdentity(matrix: FloatArray): Boolean =
        IDENTITY.indices.all { kotlin.math.abs(matrix[it] - IDENTITY[it]) < 1e-3f }

    private val IDENTITY = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )
}
