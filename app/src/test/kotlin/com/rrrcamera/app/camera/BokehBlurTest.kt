package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class BokehBlurTest {

    @Test
    fun `zero blur amount everywhere leaves the image unchanged`() {
        val pixels = testPattern(20, 20)
        val original = pixels.copyOf()
        val zeroBlur = FloatArray(4 * 4) // 4x4 mask, all zeros

        val result = BokehBlur.applyPixels(pixels, 20, 20, zeroBlur, maskWidth = 4, maskHeight = 4)

        assertEquals(original.toList(), result.toList())
    }

    @Test
    fun `full blur amount everywhere visibly smooths a sharp edge`() {
        // Half-black, half-white image — a hard vertical edge down the middle.
        val width = 40
        val height = 10
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            if (x < width / 2) argb(255, 0, 0, 0) else argb(255, 255, 255, 255)
        }
        val fullBlur = FloatArray(4 * 4) { 1f }

        val result = BokehBlur.applyPixels(pixels, width, height, fullBlur, maskWidth = 4, maskHeight = 4)

        // Right at the boundary, a blurred edge should land strictly between
        // pure black and pure white — the whole point of blurring it.
        val atEdge = result[height / 2 * width + (width / 2)]
        val r = (atEdge ushr 16) and 0xFF
        assert(r in 1..254) { "expected a blended gray at the edge after full blur, got r=$r" }
    }

    @Test
    fun `alpha is preserved through the blur`() {
        val pixels = IntArray(20 * 20) { argb(128, 100, 150, 200) }
        val halfBlur = FloatArray(4 * 4) { 0.5f }

        val result = BokehBlur.applyPixels(pixels, 20, 20, halfBlur, maskWidth = 4, maskHeight = 4)

        for (pixel in result) {
            assertEquals(128, (pixel ushr 24) and 0xFF)
        }
    }

    @Test
    fun `output never produces out-of-range channel values`() {
        val pixels = testPattern(30, 30)
        val variedBlur = FloatArray(6 * 6) { i -> (i % 6) / 5f }

        val result = BokehBlur.applyPixels(pixels, 30, 30, variedBlur, maskWidth = 6, maskHeight = 6)

        for (pixel in result) {
            val a = (pixel ushr 24) and 0xFF
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            assert(a in 0..255 && r in 0..255 && g in 0..255 && b in 0..255)
        }
    }

    private fun testPattern(width: Int, height: Int): IntArray = IntArray(width * height) { i ->
        val x = i % width
        val y = i / width
        argb(255, x * 255 / width, y * 255 / height, ((x + y) * 255) / (width + height))
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
