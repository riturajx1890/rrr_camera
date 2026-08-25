package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinToneCorrectionTest {

    @Test
    fun `pure white is not classified as skin`() {
        // A meaningful sanity check, not an arbitrary example: white paper
        // in frame (or a blown highlight) must never register as skin.
        assertFalse(SkinToneCorrection.isSkinColor(argb(255, 255, 255)))
    }

    @Test
    fun `a typical light skin swatch is classified as skin`() {
        assertTrue(SkinToneCorrection.isSkinColor(argb(255, 219, 172)))
    }

    @Test
    fun `pure blue is not classified as skin`() {
        assertFalse(SkinToneCorrection.isSkinColor(argb(0, 0, 255)))
    }

    @Test
    fun `pure white has the highest possible ITA (very light)`() {
        val ita = SkinToneCorrection.individualTypologyAngle(argb(255, 255, 255))
        assertEquals(SkinToneCategory.VERY_LIGHT, SkinToneCorrection.classify(ita))
    }

    @Test
    fun `lighter skin tone has a higher ITA than a darker one of similar hue`() {
        // Same warm hue direction, different lightness — ITA should track
        // lightness monotonically, which is the whole point of the scale.
        val lightSkin = SkinToneCorrection.individualTypologyAngle(argb(240, 200, 160))
        val darkSkin = SkinToneCorrection.individualTypologyAngle(argb(90, 60, 40))
        assertTrue(
            "expected lighter ($lightSkin) > darker ($darkSkin)",
            lightSkin > darkSkin
        )
    }

    @Test
    fun `classify never throws for a wide range of ITA values`() {
        for (ita in -200..200 step 10) {
            val category = SkinToneCorrection.classify(ita.toFloat())
            assertTrue(category in SkinToneCategory.entries)
        }
    }

    @Test
    fun `protectSkinFromBlurPixels zeroes blur only where mask and skin both agree`() {
        val skinPixel = argb(255, 219, 172)
        val nonSkinPixel = argb(0, 0, 255)
        val pixels = intArrayOf(skinPixel, skinPixel, nonSkinPixel, nonSkinPixel)
        val mask = floatArrayOf(1f, 0f, 1f, 0f) // person / not-person
        val blurAmount = floatArrayOf(0.8f, 0.8f, 0.8f, 0.8f)

        SkinToneCorrection.protectSkinFromBlurPixels(pixels, mask, blurAmount)

        assertEquals(0f, blurAmount[0], 0.0001f) // skin AND person -> protected
        assertEquals(0.8f, blurAmount[1], 0.0001f) // skin but NOT person -> untouched
        assertEquals(0.8f, blurAmount[2], 0.0001f) // person but NOT skin-colored -> untouched
        assertEquals(0.8f, blurAmount[3], 0.0001f) // neither -> untouched
    }

    @Test(expected = IllegalArgumentException::class)
    fun `protectSkinFromBlurPixels rejects mismatched array sizes`() {
        SkinToneCorrection.protectSkinFromBlurPixels(intArrayOf(1, 2), floatArrayOf(1f), floatArrayOf(1f, 1f))
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (255 shl 24) or (r shl 16) or (g shl 8) or b
}
