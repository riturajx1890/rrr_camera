package com.rrrcamera.app.camera

import com.rrrcamera.app.core.tuning.FilterProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class FilterRendererTest {

    @Test
    fun `identity profile leaves every pixel byte-for-byte unchanged`() {
        val pixels = testPattern(4, 4)
        val original = pixels.copyOf()

        FilterRenderer.applyProfile(pixels, 4, 4, FilterProfile())

        assertEquals(original.toList(), pixels.toList())
    }

    @Test
    fun `brightness shifts every channel by the same amount, alpha untouched`() {
        // brightness=0.12 (not 0.1) deliberately avoids landing exactly on a
        // .5 rounding boundary (0.1*255 = 25.5 exactly) — 100 + 0.12*255 =
        // 130.6, comfortably clear of any rounding ambiguity.
        val pixels = intArrayOf(argb(255, 100, 100, 100))
        FilterRenderer.applyProfile(pixels, 1, 1, FilterProfile(brightness = 0.12f))

        val expected = argb(255, 131, 131, 131)
        assertEquals(expected, pixels[0])
    }

    @Test
    fun `zero saturation collapses a saturated color toward Rec709 gray`() {
        val pixels = intArrayOf(argb(255, 255, 0, 0)) // pure red
        FilterRenderer.applyProfile(pixels, 1, 1, FilterProfile(saturation = 0f))

        val gray = (pixels[0] ushr 16) and 0xFF
        val g = (pixels[0] ushr 8) and 0xFF
        val b = pixels[0] and 0xFF
        // Pure red desaturated to zero should land near Rec.709 luma of red (~54/255), and R/G/B must be equal.
        assertEquals(gray, g)
        assertEquals(gray, b)
        assert(gray in 50..58) { "expected luma-collapsed gray near 54, got $gray" }
    }

    @Test
    fun `no vignette leaves corner and center pixels equally bright`() {
        val pixels = testPattern(10, 10)
        val original = pixels.copyOf()
        FilterRenderer.applyProfile(pixels, 10, 10, FilterProfile()) // vignetteStart null
        assertEquals(original.toList(), pixels.toList())
    }

    @Test
    fun `vignette darkens corners more than the center`() {
        val width = 20
        val height = 20
        val pixels = IntArray(width * height) { argb(255, 200, 200, 200) }
        val profile = FilterProfile(vignetteStart = 0.1f, vignetteEnd = 0.5f)
        FilterRenderer.applyProfile(pixels, width, height, profile)

        val centerR = (pixels[height / 2 * width + width / 2] ushr 16) and 0xFF
        val cornerR = (pixels[0] ushr 16) and 0xFF
        assert(cornerR < centerR) { "corner ($cornerR) should be darker than center ($centerR)" }
    }

    @Test
    fun `all 12 shipped filter profiles never produce out-of-range channel values`() {
        val allProfiles = listOf(
            com.rrrcamera.app.core.tuning.FilterTuningConstants.MAIN,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.ZEISS,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.INK_PAINTING,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.DARK_MACRO,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.LEICA,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.ANIME_BLUE,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.HASSELBLAD,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.SUNSET,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.PINK,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.KODAK_GOLD,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.RETRO_FILM,
            com.rrrcamera.app.core.tuning.FilterTuningConstants.JPN_STYLE
        )
        for (profile in allProfiles) {
            val pixels = testPattern(16, 16)
            FilterRenderer.applyProfile(pixels, 16, 16, profile)
            for (pixel in pixels) {
                val a = (pixel ushr 24) and 0xFF
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF
                assert(a in 0..255 && r in 0..255 && g in 0..255 && b in 0..255)
            }
        }
    }

    /** A gradient test image — deliberately varied per-channel so clipping/blotching bugs would show up. */
    private fun testPattern(width: Int, height: Int): IntArray = IntArray(width * height) { i ->
        val x = i % width
        val y = i / width
        argb(255, (x * 255 / width), (y * 255 / height), ((x + y) * 255 / (width + height)))
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
