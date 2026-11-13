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

    // ── Tiled merge (plan Phase 5.2) ────────────────────────────────────

    @Test
    fun `the band merge matches the full-frame shift and median exactly`() {
        val width = 37
        val height = 29
        val random = java.util.Random(7)
        val frames = List(5) { IntArray(width * height) { argb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) } }
        val shifts = listOf(0 to 0, 3 to -2, -4 to 5, 1 to 1, -2 to -6)

        val expected = frames.map { it.copyOf() }.also { copies ->
            copies.forEachIndexed { i, pixels -> NightMerge.shiftPixelsInPlace(pixels, width, height, shifts[i].first, shifts[i].second) }
        }.let { NightMerge.medianMerge(it, width, height) }

        val out = IntArray(width * height)
        for (bandRows in listOf(1, 4, 7, height)) {
            out.fill(0)
            var y0 = 0
            while (y0 < height) {
                val y1 = minOf(height, y0 + bandRows)
                val sources = frames.mapIndexed { i, pixels ->
                    val (dx, dy) = shifts[i]
                    val rows = NightMerge.sourceRows(y0, y1, dy, height)
                    val band = pixels.copyOfRange(rows.first * width, (rows.last + 1) * width)
                    NightMerge.BandSource(band, rows.first, dx, dy)
                }
                NightMerge.mergeBand(sources, width, height, y0, y1, out)
                y0 = y1
            }
            assertArrayEquals("bands of $bandRows rows", expected, out)
        }
    }

    @Test
    fun `rotating clockwise matches the upright mapping and four turns are the identity`() {
        val w = 3
        val h = 2
        val src = IntArray(w * h) { it } // stored: 0 1 2 / 3 4 5
        assertArrayEquals(intArrayOf(3, 0, 4, 1, 5, 2), NightMerge.rotateArgb(src, w, h, 90))
        assertArrayEquals(intArrayOf(5, 4, 3, 2, 1, 0), NightMerge.rotateArgb(src, w, h, 180))
        assertArrayEquals(intArrayOf(2, 5, 1, 4, 0, 3), NightMerge.rotateArgb(src, w, h, 270))
        val once = NightMerge.rotateArgb(src, w, h, 90)
        val twice = NightMerge.rotateArgb(once, h, w, 90)
        val thrice = NightMerge.rotateArgb(twice, w, h, 90)
        assertArrayEquals(src, NightMerge.rotateArgb(thrice, h, w, 90))
    }

    @Test
    fun `a band read from its stored rectangle and turned equals those rows of the upright frame`() {
        val sw = 6
        val sh = 4
        val stored = IntArray(sw * sh) { it * 3 + 1 }
        for (degrees in listOf(0, 90, 180, 270)) {
            val turned = degrees == 90 || degrees == 270
            val uw = if (turned) sh else sw
            val uh = if (turned) sw else sh
            val upright = NightMerge.rotateArgb(stored, sw, sh, degrees)
            for (y0 in 0 until uh) for (y1 in y0 + 1..uh) {
                val (l, t, r, b) = NightMerge.storedRectForRows(y0, y1, sw, sh, degrees).toList()
                val region = IntArray((r - l) * (b - t)) { i -> stored[(t + i / (r - l)) * sw + l + i % (r - l)] }
                val band = NightMerge.rotateArgb(region, r - l, b - t, degrees)
                assertArrayEquals("$degrees° rows $y0–$y1", upright.copyOfRange(y0 * uw, y1 * uw), band)
            }
        }
    }

    @Test
    fun `band rows shrink with less memory and never go below the floor`() {
        val big = NightMerge.bandRowsFor(200L * 1024 * 1024, 6, 3000, 4000, 16)
        val small = NightMerge.bandRowsFor(40L * 1024 * 1024, 6, 3000, 4000, 16)
        assertEquals(true, small < big)
        assertEquals(32, NightMerge.bandRowsFor(1L, 6, 3000, 4000, 16))
        assertEquals(4000, NightMerge.bandRowsFor(Long.MAX_VALUE / 2, 2, 3000, 4000, 0))
    }

    @Test
    fun `proxy shift finds a known offset`() {
        val w = 40
        val h = 30
        val random = java.util.Random(3)
        val reference = FloatArray(w * h) { random.nextFloat() * 255f }
        // candidate(x, y) = reference(x - 2, y + 3): aligning it needs dx = 2, dy = -3.
        val candidate = FloatArray(w * h) { i ->
            val x = (i % w - 2).coerceIn(0, w - 1)
            val y = (i / w + 3).coerceIn(0, h - 1)
            reference[y * w + x]
        }
        assertEquals(2 to -3, NightMerge.proxyShift(reference, candidate, w, h))
        assertEquals(0 to 0, NightMerge.proxyShift(FloatArray(100), FloatArray(100), 10, 10))
    }

    private fun argb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
