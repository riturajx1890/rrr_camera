package com.rrrcamera.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanczosTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun level(p: Int) = p and 0xFF

    @Test
    fun `same size is the identity`() {
        val random = java.util.Random(1)
        val src = IntArray(13 * 9) { gray(random.nextInt(256)) }
        assertArrayEquals(src, Lanczos.resize(src, 13, 9, 13, 9))
    }

    @Test
    fun `a flat image stays flat at any size`() {
        val src = IntArray(10 * 10) { gray(137) }
        listOf(4 to 4, 25 to 17, 40 to 40).forEach { (w, h) ->
            assertTrue(Lanczos.resize(src, 10, 10, w, h).all { it == gray(137) })
        }
    }

    @Test
    fun `upscaling a ramp keeps it a ramp, ends included`() {
        val src = IntArray(16) { gray(it * 16) }
        val out = Lanczos.resize(src, 16, 1, 64, 1).map(::level)
        assertTrue(out.first() <= 8 && out.last() >= 232)
        // Interior is non-decreasing apart from Lanczos' small ringing at the clamped ends.
        val interior = out.subList(4, out.size - 4)
        assertTrue(interior.zipWithNext().all { (a, b) -> b >= a - 1 })
    }

    @Test
    fun `shrinking averages instead of skipping pixels`() {
        // Alternating black/white columns: point sampling would give pure black or white.
        val src = IntArray(64) { gray(if (it % 2 == 0) 0 else 255) }
        val out = Lanczos.resize(src, 64, 1, 8, 1).map(::level)
        out.forEach { assertEquals(128.0, it.toDouble(), 20.0) }
    }
}
