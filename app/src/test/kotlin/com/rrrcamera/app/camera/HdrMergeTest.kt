package com.rrrcamera.app.camera

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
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

    /**
     * The "painting" look: a smooth light falloff (a wall lit from one side),
     * shot at -2 / 0 / +2 EV so the brackets clip at different places. A
     * single-scale blend switches weight between brackets pixel by pixel,
     * and where one bracket clips the tone jumped by 149 levels between two
     * neighbouring pixels — a hard band across a smooth falloff. A step of
     * ~8 levels between neighbours on a smooth gradient is where a band
     * becomes visible. (Square, so the pyramid gets its coarse levels, as a
     * real photo does.)
     */
    @Test
    fun `a smooth light falloff stays smooth after fusion`() {
        val width = 256
        val height = 256
        fun bracket(gain: Float) = IntArray(width * height) { i ->
            val radiance = (i % width + 1) / width.toFloat() // 0..1, darkest on the left
            val v = (255f * radiance * gain).toInt().coerceIn(0, 255)
            argb(255, v, (v * 0.9f).toInt(), (v * 0.7f).toInt()) // warm light, not gray
        }
        val fused = HdrMerge.fusePixels(listOf(bracket(0.25f), bracket(1f), bracket(4f)), width, height)

        val row = (height / 2) * width
        var worstStep = 0
        for (x in 1 until width) {
            val previous = (fused[row + x - 1] ushr 8) and 0xFF
            val current = (fused[row + x] ushr 8) and 0xFF
            worstStep = maxOf(worstStep, kotlin.math.abs(current - previous))
        }
        assert(worstStep <= 8) { "tone jumped $worstStep levels between neighbouring pixels on a smooth ramp" }
        val darkEnd = (fused[row + 32] ushr 8) and 0xFF
        val brightEnd = (fused[row + width - 1] ushr 8) and 0xFF
        assert(brightEnd > darkEnd) { "the ramp's bright end ($brightEnd) must stay brighter than its dark end ($darkEnd)" }
    }

    @Test
    fun `each side of a high-contrast edge takes its best-exposed bracket`() {
        val width = 64
        val height = 16
        // Dark object on the left, bright window on the right.
        fun bracket(dark: Int, bright: Int) = IntArray(width * height) { i ->
            val v = if (i % width < width / 2) dark else bright
            argb(255, v, v, v)
        }
        val under = bracket(dark = 10, bright = 140)  // window well exposed
        val normal = bracket(dark = 40, bright = 230)
        val over = bracket(dark = 120, bright = 255)  // shadows well exposed

        val fused = HdrMerge.fusePixels(listOf(under, normal, over), width, height)

        val farLeft = fused[8 * width + 2] and 0xFF
        val farRight = fused[8 * width + width - 3] and 0xFF
        assert(farLeft > 40) { "shadows should be lifted toward the over frame, got $farLeft" }
        assert(farRight < 230) { "highlights should be pulled toward the under frame, got $farRight" }
    }


    /** A varied gradient pattern (never flat) so contrast/saturation weights are never degenerate. */
    @Test
    fun `fusing on several cores gives exactly the one-core result`() = runBlocking {
        // Not a multiple of the band sizes, so the last bands are partial.
        val width = 37
        val height = 301
        val frames = listOf(testPattern(width, height, seed = 3, brightnessShift = -60), testPattern(width, height, seed = 3), testPattern(width, height, seed = 3, brightnessShift = 60))
        val oneCore = HdrMerge.fusePixels(frames, width, height)
        val parallel = HdrMerge.fusePixelsParallel(frames, width, height, threads = 4)
        assertArrayEquals(oneCore, parallel)
    }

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
