package com.rrrcamera.app.camera

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomMergeTest {

    private val size = 512
    private val grid = 8
    private val random = Random(11)
    // A smooth random texture: random values on an 8 px grid, bilinear in
    // between — continuous, so a frame shifted by a fraction of a pixel can
    // be computed exactly, and not periodic, so there's one right match.
    private val cells = (size / grid) + 4
    private val field = FloatArray(cells * cells) { random.nextFloat() * 200f + 25f }

    private fun texture(x: Float, y: Float): Float {
        val gx = (x / grid).coerceIn(0f, cells - 1.001f)
        val gy = (y / grid).coerceIn(0f, cells - 1.001f)
        val ix = gx.toInt()
        val iy = gy.toInt()
        val tx = gx - ix
        val ty = gy - iy
        val top = field[iy * cells + ix] * (1 - tx) + field[iy * cells + ix + 1] * tx
        val bottom = field[(iy + 1) * cells + ix] * (1 - tx) + field[(iy + 1) * cells + ix + 1] * tx
        return top * (1 - ty) + bottom * ty
    }

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    /** The scene seen with the camera moved so that frame(x, y) = scene(x + dx, y + dy); estimateShift then reports (−dx, −dy). */
    private fun frame(dx: Float, dy: Float, noise: Int = 0, seed: Int = 0): IntArray {
        val n = Random(seed)
        return IntArray(size * size) { i ->
            val v = texture(i % size + dx + 16f, i / size + dy + 16f) + if (noise > 0) n.nextInt(-noise, noise + 1) else 0
            gray(v.toInt().coerceIn(0, 255))
        }
    }

    @Test
    fun `a whole-pixel shift is found exactly`() {
        val (dx, dy) = ZoomMerge.estimateShift(frame(0f, 0f), frame(5f, -3f), size, size)
        assertEquals(-5f, dx, 0.15f)
        assertEquals(3f, dy, 0.15f)
    }

    @Test
    fun `a fractional shift is found to a fraction of a pixel`() {
        val (dx, dy) = ZoomMerge.estimateShift(frame(0f, 0f), frame(2.4f, -1.7f), size, size)
        assertEquals(-2.4f, dx, 0.25f)
        assertEquals(1.7f, dy, 0.25f)
    }

    @Test
    fun `a large hand shake is found by the coarse search`() {
        val (dx, dy) = ZoomMerge.estimateShift(frame(0f, 0f), frame(-30f, 22f), size, size)
        assertEquals(30f, dx, 0.3f)
        assertEquals(-22f, dy, 0.3f)
    }

    @Test
    fun `merging identical frames changes nothing`() {
        val reference = frame(0f, 0f)
        val acc = ZoomMerge.Accumulator(reference, size, size)
        repeat(3) { acc.addRows(reference.copyOf(), 0f, 0f, 0, size) }
        val out = IntArray(reference.size)
        acc.resultRows(out, 0, size)
        assertArrayEquals(reference, out)
    }

    @Test
    fun `merging aligned noisy frames cuts the noise`() {
        val clean = frame(0f, 0f)
        val frames = (0 until 6).map { frame(0f, 0f, noise = 12, seed = it + 1) }
        val acc = ZoomMerge.Accumulator(frames[0], size, size)
        frames.drop(1).forEach { acc.addRows(it, 0f, 0f, 0, size) }
        val out = IntArray(clean.size)
        acc.resultRows(out, 0, size)
        fun error(img: IntArray) = img.indices.sumOf { abs((img[it] and 0xFF) - (clean[it] and 0xFF)).toLong() }.toDouble() / img.size
        assertTrue("merged ${error(out)} vs single ${error(frames[0])}", error(out) < error(frames[0]) * 0.6)
    }

    @Test
    fun `a moving object is left out, not ghosted`() {
        val reference = IntArray(size * size) { gray(100) }
        val moved = IntArray(size * size) { i -> if (i % size in 200..220) gray(250) else gray(100) } // a bright bar only in this frame
        val acc = ZoomMerge.Accumulator(reference, size, size)
        acc.addRows(moved, 0f, 0f, 0, size)
        val out = IntArray(reference.size)
        acc.resultRows(out, 0, size)
        assertEquals(100, out[100 * size + 210] and 0xFF) // the bar didn't bleed in
    }

    @Test
    fun `merging row bands separately gives the whole-frame result`() {
        val frames = (0 until 3).map { frame(it * 0.5f, it * 0.3f, noise = 6, seed = it + 3) }
        val whole = ZoomMerge.Accumulator(frames[0], size, size).apply { frames.drop(1).forEachIndexed { k, f -> addRows(f, -(k + 1) * 0.5f, -(k + 1) * 0.3f, 0, size) } }
        val banded = ZoomMerge.Accumulator(frames[0], size, size).apply {
            frames.drop(1).forEachIndexed { k, f -> listOf(0 until 100, 100 until 333, 333 until size).forEach { r -> addRows(f, -(k + 1) * 0.5f, -(k + 1) * 0.3f, r.first, r.last + 1) } }
        }
        val a = IntArray(size * size).also { whole.resultRows(it, 0, size) }
        val b = IntArray(size * size).also { banded.resultRows(it, 0, size) }
        assertArrayEquals(a, b)
    }
}
