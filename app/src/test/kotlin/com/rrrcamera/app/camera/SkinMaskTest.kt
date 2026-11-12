package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class SkinMaskTest {

    /** One pixel's 6 class values, in label order. */
    private fun pixel(background: Float, hair: Float, body: Float, face: Float, clothes: Float, others: Float) =
        floatArrayOf(background, hair, body, face, clothes, others)

    @Test
    fun `probabilities are used as they are`() {
        val out = pixel(0.1f, 0.0f, 0.2f, 0.6f, 0.1f, 0.0f)
        val mask = SkinMask.fromModelOutput(out, 1, 1)
        assertEquals(0.8f, mask.skin[0], 1e-5f) // face + body
        assertEquals(0.6f, mask.faceSkin[0], 1e-5f)
        assertEquals(0.0f, mask.hair[0], 1e-5f)
    }

    @Test
    fun `raw scores get a softmax`() {
        // Hair clearly wins.
        val out = pixel(0f, 8f, 0f, 0f, 0f, 0f)
        val mask = SkinMask.fromModelOutput(out, 1, 1)
        assertEquals(1f, mask.hair[0], 0.01f)
        assertEquals(0f, mask.skin[0], 0.01f)
    }

    @Test
    fun `lips, eyes and beard (others) are not skin`() {
        val out = pixel(0f, 0f, 0f, 0.05f, 0f, 0.95f)
        val mask = SkinMask.fromModelOutput(out, 1, 1)
        assertEquals(0.05f, mask.skin[0], 1e-5f)
    }

    @Test
    fun `coverage counts mostly-skin and mostly-hair pixels`() {
        val out = pixel(0f, 0f, 0f, 1f, 0f, 0f) + pixel(0f, 1f, 0f, 0f, 0f, 0f) + pixel(1f, 0f, 0f, 0f, 0f, 0f) + pixel(0f, 0f, 0.7f, 0f, 0.3f, 0f)
        val mask = SkinMask.fromModelOutput(out, 2, 2)
        assertEquals(0.5f, mask.skinCoverage(), 1e-5f)
        assertEquals(0.25f, mask.hairCoverage(), 1e-5f)
    }
}
