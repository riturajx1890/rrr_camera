package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrAlignTest {

    private val width = 320
    private val height = 320

    // Blocky texture (8×8 cells, like real edges at proxy scale), so the
    // median threshold bitmap has structure to lock onto.
    private val scene: IntArray = run {
        val random = kotlin.random.Random(11)
        val cells = IntArray((width / 8) * (height / 8)) { random.nextInt(30, 226) }
        IntArray(width * height) { i -> cells[((i / width) / 8) * (width / 8) + (i % width) / 8] }
    }

    /** The scene at an exposure [gain], moved so content at (x, y) shows at (x + shiftX, y + shiftY). */
    private fun bracket(gain: Float, shiftX: Int = 0, shiftY: Int = 0) = IntArray(width * height) { i ->
        val x = (i % width - shiftX).coerceIn(0, width - 1)
        val y = (i / width - shiftY).coerceIn(0, height - 1)
        val v = (scene[y * width + x] * gain).toInt().coerceIn(0, 255)
        (255 shl 24) or (v shl 16) or (v shl 8) or v
    }

    @Test
    fun `finds a hand-shake shift between brackets two stops apart`() {
        val normal = bracket(1f)
        val under = bracket(0.25f, shiftX = 16, shiftY = -24)

        val alignment = HdrAlign.align(normal, under, width, height)

        // Sampling the moved bracket at (x + 16, y - 24) lands on the reference's (x, y).
        assertEquals(16, alignment.dx)
        assertEquals(-24, alignment.dy)
        assertTrue("mismatch=${alignment.mismatch}", alignment.mismatch < HdrAlign.MAX_MISMATCH)
    }

    @Test
    fun `aligned brackets are shifted back onto the normal frame`() {
        val normal = bracket(1f)
        val over = bracket(2f, shiftX = -8, shiftY = 8)
        val under = bracket(0.5f, shiftX = 8)

        assertTrue(HdrMerge.alignToMiddle(listOf(under, normal, over), width, height))

        // Away from the clamped borders the shifted bracket's structure matches the reference's.
        val i = 160 * width + 160
        assertEquals(((normal[i] and 0xFF) * 2).coerceAtMost(255), over[i] and 0xFF)
    }

    @Test
    fun `an unrelated frame is rejected instead of fused`() {
        val normal = bracket(1f)
        val random = kotlin.random.Random(99)
        val stranger = IntArray(width * height) { val v = random.nextInt(256); (255 shl 24) or (v shl 16) or (v shl 8) or v }

        val alignment = HdrAlign.align(normal, stranger, width, height)

        assertTrue("mismatch=${alignment.mismatch}", alignment.mismatch > HdrAlign.MAX_MISMATCH)
        assertFalse(HdrMerge.alignToMiddle(listOf(stranger, normal, bracket(2f)), width, height))
    }
}
