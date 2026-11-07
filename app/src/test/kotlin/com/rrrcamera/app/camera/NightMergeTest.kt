package com.rrrcamera.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NightMergeTest {

    @Test
    fun `median merge picks the middle value at every pixel`() {
        val low = intArrayOf(argb(10, 20, 30))
        val mid = intArrayOf(argb(50, 60, 70))
        val high = intArrayOf(argb(90, 100, 110))
        // Deliberately out of sorted order — median must sort internally,
        // not assume input order.
        val result = NightMerge.medianMerge(listOf(high, low, mid), 1, 1)

        assertEquals(argb(50, 60, 70), result[0])
    }

    @Test
    fun `median merge with an even frame count averages the two middle values`() {
        val frames = listOf(
            intArrayOf(argb(0, 0, 0)),
            intArrayOf(argb(10, 10, 10)),
            intArrayOf(argb(20, 20, 20)),
            intArrayOf(argb(30, 30, 30))
        )
        val result = NightMerge.medianMerge(frames, 1, 1)
        // Sorted: 0,10,20,30 -> middle two are 10,20 -> average 15.
        assertEquals(argb(15, 15, 15), result[0])
    }

    @Test
    fun `median merge takes alpha from the first frame regardless of the other frames' alpha`() {
        val frames = listOf(
            intArrayOf(argb(255, 100, 100, 100)),
            intArrayOf(argb(50, 100, 100, 100)),
            intArrayOf(argb(10, 100, 100, 100))
        )
        val result = NightMerge.medianMerge(frames, 1, 1)
        assertEquals(255, (result[0] ushr 24) and 0xFF)
    }

    @Test
    fun `median merge rejects a single ghosted outlier frame in favor of the agreeing majority`() {
        // 5 frames agree at ~100, one outlier (something moved through
        // that pixel) reads 250 — median should land on the agreeing value.
        val frames = List(5) { intArrayOf(argb(100, 100, 100)) } + listOf(intArrayOf(argb(250, 250, 250)))
        val result = NightMerge.medianMerge(frames, 1, 1)
        assertEquals(argb(100, 100, 100), result[0])
    }

    @Test
    fun `identical frames merge back to the same frame`() {
        val frame = testPattern(20, 20)
        val result = NightMerge.mergePixels(listOf(frame, frame, frame), 20, 20)
        assertEquals(frame.toList(), result.toList())
    }

    @Test
    fun `alignment is skipped for frames too small for the search window, but merge still works`() {
        val frame = testPattern(10, 10)
        val aligned = NightMerge.alignFrames(listOf(frame, frame), 10, 10)
        assertEquals(frame.toList(), aligned[0].toList())
        assertEquals(frame.toList(), aligned[1].toList())
    }

    @Test
    fun `alignFrames recovers most pixels after a known translation shift`() {
        val width = 160
        val height = 160
        // A noise-like pattern, not a linear ramp — SAD block-matching is
        // designed for textured content; a periodic ramp wraps (mod 256)
        // every handful of pixels within the search window, and that
        // periodicity aliases into spurious matches at wrong offsets. Real
        // image alignment has the same characteristic: it's reliable on
        // texture, unreliable on smooth/periodic gradients.
        val random = kotlin.random.Random(42)
        val base = IntArray(width * height) { argb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
        // Content shifted 16px right: what was at x in base now sits at x+16.
        val shiftedRight = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val srcX = (x - 16).coerceIn(0, width - 1)
            base[y * width + srcX]
        }

        val aligned = NightMerge.alignFrames(listOf(base, shiftedRight), width, height)
        val recovered = aligned[1]

        // Away from the edges (where the shift's clamp introduces real,
        // unavoidable differences), alignment should recover most pixels.
        var matching = 0
        var total = 0
        for (y in 20 until height - 20) {
            for (x in 20 until width - 20) {
                val i = y * width + x
                total++
                if (((base[i] ushr 16) and 0xFF) == ((recovered[i] ushr 16) and 0xFF)) matching++
            }
        }
        val matchRatio = matching.toFloat() / total
        assert(matchRatio > 0.9f) { "expected alignment to recover most pixels, matched ratio=$matchRatio" }
    }

    @Test
    fun `in-place shift matches a copying shift in every direction, edges clamped`() {
        val width = 13
        val height = 9
        val random = kotlin.random.Random(7)
        val source = IntArray(width * height) { random.nextInt() }
        for (dy in listOf(-11, -3, -1, 0, 1, 4, 11)) {
            for (dx in listOf(-15, -5, -1, 0, 1, 6, 15)) {
                val expected = IntArray(width * height) { i ->
                    val sx = (i % width + dx).coerceIn(0, width - 1)
                    val sy = (i / width + dy).coerceIn(0, height - 1)
                    source[sy * width + sx]
                }
                val actual = source.copyOf()
                NightMerge.shiftPixelsInPlace(actual, width, height, dx, dy)
                assertEquals("dx=$dx dy=$dy", expected.toList(), actual.toList())
            }
        }
    }

    @Test
    fun `median written into the first frame equals the median into a new array`() {
        val random = kotlin.random.Random(3)
        val frames = List(5) { IntArray(64) { random.nextInt() } }
        val expected = NightMerge.medianMerge(frames.map { it.copyOf() }, 8, 8)
        val inPlace = NightMerge.medianMerge(frames, 8, 8, out = frames[0])
        assertSame(frames[0], inPlace)
        assertEquals(expected.toList(), inPlace.toList())
    }

    private fun testPattern(width: Int, height: Int): IntArray = IntArray(width * height) { i ->
        val x = i % width
        val y = i / width
        argb(x * 255 / width, y * 255 / height, ((x + y) * 255) / (width + height))
    }

    @Test
    fun `aligning frames in parallel gives the one-at-a-time result`() = kotlinx.coroutines.runBlocking {
        val width = 160
        val height = 160
        val random = kotlin.random.Random(9)
        val base = IntArray(width * height) { argb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
        fun shifted(by: Int) = IntArray(width * height) { i -> base[(i / width) * width + (i % width - by).coerceIn(0, width - 1)] }
        val sequential = NightMerge.alignFrames(listOf(base.copyOf(), shifted(8), shifted(16), shifted(24)), width, height)
        val parallel = NightMerge.alignFramesParallel(listOf(base.copyOf(), shifted(8), shifted(16), shifted(24)), width, height, threads = 3)
        sequential.zip(parallel).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test
    fun `a median merge split into row bands equals the whole-frame merge`() {
        val width = 13
        val height = 50
        val random = java.util.Random(7)
        val frames = List(5) { IntArray(width * height) { random.nextInt() or (0xFF shl 24) } }
        val whole = NightMerge.medianMerge(frames, width, height)
        val banded = IntArray(width * height)
        listOf(0 until 17, 17 until 18, 18 until 50).forEach { rows ->
            NightMerge.medianMerge(frames, width, height, out = banded, rows = rows)
        }
        assertArrayEquals(whole, banded)
    }

    private fun argb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
