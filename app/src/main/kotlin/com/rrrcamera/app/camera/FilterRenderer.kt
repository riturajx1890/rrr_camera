package com.rrrcamera.app.camera

import android.graphics.Bitmap
import com.rrrcamera.app.core.tuning.FilterProfile
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Post-capture color pipeline: Bitmap in, Bitmap out. Runs entirely on the
 * CPU over a Bitmap.getPixels()/setPixels() int array, not a GLES shader.
 *
 * This replaced an EGL/GLSL implementation after several rounds of bugs
 * that only reproduced on a real device's GPU driver — a 3D LUT half-texel
 * alignment bug and a hard-clipping linear contrast term both shipped past
 * review because there was no way to see shader output without a device in
 * hand. Same math as before (brightness, tone curve, saturation, vignette),
 * just evaluated as plain array arithmetic: identical behavior on every
 * device (no GPU/driver variance), and the actual pixel transform
 * ([applyProfile]) has zero Android framework dependency, so it's directly
 * unit-testable on the JVM without an emulator or GPU — see
 * FilterRendererTest.
 *
 * All 12 filters currently use a placeholder identity 3D LUT (see the
 * .cube files under assets/luts/) — since identity is a no-op, this
 * renderer doesn't implement 3D LUT sampling at all (which is also why it
 * takes a FilterProfile rather than a BaseFilter — lutAsset is unused).
 * When real per-filter color-grade data is sourced, add trilinear
 * interpolation over the parsed .cube grid as an additional step in
 * applyProfile, the same way saturation/vignette work.
 */
object FilterRenderer {

    suspend fun render(input: Bitmap, profile: FilterProfile): Bitmap = withContext(Dispatchers.Default) {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)

        applyProfile(pixels, width, height, profile)

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        output
    }

    /**
     * Mutates [pixels] (packed ARGB ints, row-major, [width]x[height]) in
     * place. Pure array arithmetic — no Bitmap/Android framework
     * dependency — so it can be exercised directly in a JVM unit test.
     */
    internal fun applyProfile(pixels: IntArray, width: Int, height: Int, profile: FilterProfile) {
        val toneLut = buildToneLut(profile.brightness, toneCurvePoints(profile))
        val saturation = profile.saturation
        val vignette = profile.vignetteStart?.let { start -> start to (profile.vignetteEnd ?: start) }

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val a = (pixel ushr 24) and 0xFF
            var r = toneLut[(pixel ushr 16) and 0xFF]
            var g = toneLut[(pixel ushr 8) and 0xFF]
            var b = toneLut[pixel and 0xFF]

            if (saturation != 1f) {
                val (sr, sg, sb) = applySaturation(r / 255f, g / 255f, b / 255f, saturation)
                r = (sr * 255f).roundToByte()
                g = (sg * 255f).roundToByte()
                b = (sb * 255f).roundToByte()
            }

            if (vignette != null) {
                val x = i % width
                val y = i / width
                val du = x / width.toFloat() - 0.5f
                val dv = y / height.toFloat() - 0.5f
                val dist = sqrt(du * du + dv * dv)
                val darken = smoothstep(vignette.first, vignette.second, dist)
                val factor = 1f - darken * 0.4f
                r = (r * factor).roundToByte()
                g = (g * factor).roundToByte()
                b = (b * factor).roundToByte()
            }

            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Combines brightness (flat pre-curve offset) and the tone curve into one 256-entry table. */
    private fun buildToneLut(brightness: Float, curve: FloatArray): IntArray =
        IntArray(256) { i ->
            val x = (i / 255f + brightness).coerceIn(0f, 1f)
            (evaluateToneCurve(curve, x) * 255f).roundToByte()
        }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun Float.roundToByte(): Int = this.roundToInt().coerceIn(0, 255)
}
