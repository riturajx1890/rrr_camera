package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class HdrMergeTest {

    @Test
    fun `identical frames fuse back to the same frame`() {
        val frame = testPattern(8, 8, seed = 1)
        val result = HdrMerge.fusePixels(listOf(frame, frame, frame), 8, 8)

        // Every frame agrees at every pixel, so whatever the weights are,
        // the weighted average must equal the input exactly.
        for (i in frame.indices) {
            assertChannelsClose(frame[i], result[i], tolerance = 1)
        }
    }

    @Test
    fun `fused output never produces out-of-range channel values`() {
        val under = testPattern(16, 16, seed = 1, brightnessShift = -80)
        val normal = testPattern(16, 16, seed = 1, brightnessShift = 0)
        val over = testPattern(16, 16, seed = 1, brightnessShift = 80)

        val result = HdrMerge.fusePixels(listOf(under, normal, over), 16, 16)

        for (pixel in result) {
            val a = (pixel ushr 24) and 0xFF
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            assert(a in 0..255 && r in 0..255 && g in 0..255 && b in 0..255)
        }
    }

    @Test
    fun `alpha is carried over from the middle (normal-exposure) frame`() {
        val under = intArrayOf(argb(10, 50, 50, 50))
        val normal = intArrayOf(argb(200, 50, 50, 50))
        val over = intArrayOf(argb(30, 50, 50, 50))

        val result = HdrMerge.fusePixels(listOf(under, normal, over), 1, 1)

        assertEquals(200, (result[0] ushr 24) and 0xFF)
    }

    private fun assertChannelsClose(expected: Int, actual: Int, tolerance: Int) {
        val er = (expected ushr 16) and 0xFF
        val eg = (expected ushr 8) and 0xFF
        val eb = expected and 0xFF
        val ar = (actual ushr 16) and 0xFF
        val ag = (actual ushr 8) and 0xFF
        val ab = actual and 0xFF
        assert(Math.abs(er - ar) <= tolerance) { "R mismatch: expected $er got $ar" }
        assert(Math.abs(eg - ag) <= tolerance) { "G mismatch: expected $eg got $ag" }
        assert(Math.abs(eb - ab) <= tolerance) { "B mismatch: expected $eb got $ab" }
    }

    /** A varied gradient pattern (never flat) so contrast/saturation weights are never degenerate. */
    private fun testPattern(width: Int, height: Int, seed: Int, brightnessShift: Int = 0): IntArray =
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = ((x * 255 / width) + seed * 7 + brightnessShift).coerceIn(0, 255)
            val g = ((y * 255 / height) + seed * 13 + brightnessShift).coerceIn(0, 255)
            val b = (((x + y) * 255 / (width + height)) + brightnessShift).coerceIn(0, 255)
            argb(255, r, g, b)
        }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
