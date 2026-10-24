package com.rrrcamera.app.camera

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.domain.usecase.isLook
import com.rrrcamera.app.profiles.FilterRegistry
import com.rrrcamera.app.profiles.main.MainProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class FilterPreviewTest {

    @Test
    fun `a neutral profile previews as no change`() {
        val matrix = FilterPreview.colorMatrix(FilterProfile())
        assertTrue(FilterPreview.isIdentity(matrix))
    }

    /**
     * What the viewfinder shows must be what gets saved. The preview is a
     * straight-line fit of the tone curve, so it's compared with the real
     * renderer on mid-tones (where the fit is designed to hold) for every
     * filter that changes pixels, in colour, not just gray.
     */
    @Test
    fun `every filter's preview matches the saved photo in the mid-tones`() {
        val samples = listOf(
            argb(128, 128, 128), argb(96, 110, 140), argb(160, 120, 90),
            argb(110, 150, 100), argb(140, 100, 150), argb(100, 100, 100), argb(170, 170, 160)
        )
        for (filter in FilterRegistry.all.filter { it.isLook() }) {
            val profile = filter.profile.copy(vignetteStart = null, vignetteEnd = null) // vignette is an overlay
            val rendered = samples.toIntArray().also { FilterRenderer.applyProfile(it, it.size, 1, profile) }
            val matrix = FilterPreview.colorMatrix(profile)
            samples.forEachIndexed { i, pixel ->
                val preview = applyMatrix(matrix, pixel)
                for (shift in intArrayOf(16, 8, 0)) {
                    val saved = (rendered[i] ushr shift) and 0xFF
                    val shown = (preview ushr shift) and 0xFF
                    assertTrue(
                        "${filter.id}: sample $i channel@$shift saved=$saved preview=$shown",
                        abs(saved - shown) <= 14
                    )
                }
            }
        }
    }

    @Test
    fun `Main is the camera's own rendering, every other filter is a look`() {
        assertFalse(MainProfile.isLook())
        assertFalse(null.isLook())
        assertTrue(FilterRegistry.all.filter { it.id != MainProfile.id }.all { it.isLook() })
    }

    @Test
    fun `raw pixel layout converts to ARGB and back`() {
        // ARGB_8888 memory holds bytes R, G, B, A — a little-endian int 0xAABBGGRR.
        assertEquals(0xFF112233.toInt(), memoryToArgb(0xFF332211.toInt()))
        assertEquals(0xFF332211.toInt(), argbToMemory(0xFF112233.toInt()))
        val random = kotlin.random.Random(3)
        repeat(1000) {
            val v = random.nextInt()
            assertEquals(v, memoryToArgb(argbToMemory(v)))
        }
    }

    private fun applyMatrix(m: FloatArray, pixel: Int): Int {
        val r = ((pixel ushr 16) and 0xFF).toFloat()
        val g = ((pixel ushr 8) and 0xFF).toFloat()
        val b = (pixel and 0xFF).toFloat()
        fun row(k: Int) = (m[k * 5] * r + m[k * 5 + 1] * g + m[k * 5 + 2] * b + m[k * 5 + 4]).roundToInt().coerceIn(0, 255)
        return argb(row(0), row(1), row(2))
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
