package com.rrrcamera.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.sqrt

class CleanPhotoTest {

    private val random = kotlin.random.Random(8)

    private fun gray(v: Int) = (0xFF shl 24) or (v.coerceIn(0, 255) shl 16) or (v.coerceIn(0, 255) shl 8) or v.coerceIn(0, 255)

    private fun noisy(base: (x: Int, y: Int) -> Int, w: Int, h: Int, sigma: Double) = IntArray(w * h) { i ->
        gray((base(i % w, i / w) + random.nextGaussian(sigma)).toInt())
    }

    private fun kotlin.random.Random.nextGaussian(sigma: Double): Double {
        val u = nextDouble().coerceAtLeast(1e-12)
        val v = nextDouble()
        return sqrt(-2.0 * kotlin.math.ln(u)) * kotlin.math.cos(2 * Math.PI * v) * sigma
    }

    private fun std(pixels: IntArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int): Double {
        val values = mutableListOf<Int>()
        for (y in y0 until y1) for (x in x0 until x1) values += pixels[y * w + x] and 0xFF
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    private fun mean(pixels: IntArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int): Double {
        var sum = 0.0
        for (y in y0 until y1) for (x in x0 until x1) sum += pixels[y * w + x] and 0xFF
        return sum / ((x1 - x0) * (y1 - y0))
    }

    @Test
    fun `shadow grain is cut by at least half`() {
        val w = 96
        val h = 96
        val before = noisy({ _, _ -> 30 }, w, h, sigma = 4.0) // a dark board, like the vivo comparison
        val after = before.copyOf().also { CleanPhoto.applyPixels(it, w, h) }

        val stdBefore = std(before, w, 8, 88, 8, 88)
        val stdAfter = std(after, w, 8, 88, 8, 88)
        assertTrue("grain $stdBefore -> $stdAfter", stdAfter <= stdBefore * 0.5)
    }

    @Test
    fun `a hard edge keeps its contrast and stays sharp`() {
        val w = 96
        val h = 64
        val before = noisy({ x, _ -> if (x < w / 2) 40 else 200 }, w, h, sigma = 3.0)
        val after = before.copyOf().also { CleanPhoto.applyPixels(it, w, h) }

        val contrastBefore = mean(before, w, 52, 60, 8, 56) - mean(before, w, 36, 44, 8, 56)
        val contrastAfter = mean(after, w, 52, 60, 8, 56) - mean(after, w, 36, 44, 8, 56)
        assertTrue("edge contrast $contrastBefore -> $contrastAfter", contrastAfter >= contrastBefore * 0.9)
        // Two pixels either side of the edge are already near their plateaus: no wide blur.
        val left = mean(after, w, w / 2 - 3, w / 2 - 2, 8, 56)
        val right = mean(after, w, w / 2 + 2, w / 2 + 3, 8, 56)
        assertTrue("transition too soft: $left / $right", right - left >= contrastAfter * 0.8)
    }

    @Test
    fun `mid-tones are lifted while black and white stay put`() {
        val w = 32
        val h = 32
        fun flat(v: Int) = IntArray(w * h) { gray(v) }.also { CleanPhoto.applyPixels(it, w, h) }
        assertEquals(0, flat(0)[w * 16 + 16] and 0xFF)
        assertEquals(255, flat(255)[w * 16 + 16] and 0xFF)
        val mid = flat(118)[w * 16 + 16] and 0xFF
        assertTrue("118 lifted to $mid", mid in 130..138)
    }

    @Test
    fun `colour speckle is smoothed but a flat colour keeps its hue`() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) {
            val n = random.nextInt(-12, 13)
            (0xFF shl 24) or ((180 + n).coerceIn(0, 255) shl 16) or ((90 - n).coerceIn(0, 255) shl 8) or 60
        }
        val before = pixels.copyOf()
        CleanPhoto.applyPixels(pixels, w, h)

        fun channelStd(p: IntArray, shift: Int): Double {
            val values = (8 until 56).flatMap { y -> (8 until 56).map { x -> (p[y * w + x] ushr shift) and 0xFF } }
            val m = values.average()
            return sqrt(values.sumOf { (it - m) * (it - m) } / values.size)
        }
        assertTrue(channelStd(pixels, 16) < channelStd(before, 16) * 0.6)
        val centre = pixels[32 * w + 32]
        val r = (centre ushr 16) and 0xFF
        val g = (centre ushr 8) and 0xFF
        val b = centre and 0xFF
        assertTrue("still orange-red: $r,$g,$b", r > g && g > b && abs(r - 180) < 30)
    }

    @Test
    fun `sharpening steepens a soft edge without bringing the grain back`() {
        val w = 96
        val h = 64
        // A 4-pixel ramp from 60 to 180 (a slightly soft text edge), light grain.
        val before = noisy({ x, _ -> (60 + 30 * (x - w / 2 + 2)).coerceIn(60, 180) }, w, h, sigma = 2.0)
        val plain = before.copyOf().also { CleanPhoto.applyPixels(it, w, h, tuning = CleanTuning(sharpenAmount = 0f)) }
        val sharp = before.copyOf().also { CleanPhoto.applyPixels(it, w, h) }

        fun step(p: IntArray) = mean(p, w, w / 2 + 1, w / 2 + 2, 8, 56) - mean(p, w, w / 2 - 2, w / 2 - 1, 8, 56)
        assertTrue("edge step ${step(plain)} -> ${step(sharp)}", step(sharp) > step(plain))
        val flatPlain = std(plain, w, 8, 36, 8, 56)
        val flatSharp = std(sharp, w, 8, 36, 8, 56)
        assertTrue("flat grain $flatPlain -> $flatSharp", flatSharp <= flatPlain * 1.3 + 0.5)
    }

    @Test
    fun `strip-by-strip result equals processing the whole frame at once`() {
        val w = 40
        val h = 70
        val source = IntArray(w * h) { random.nextInt() or (0xFF shl 24) }
        val whole = source.copyOf().also { CleanPhoto.applyPixels(it, w, h, stripRows = h) }
        val strips = source.copyOf().also { CleanPhoto.applyPixels(it, w, h, stripRows = 9) }
        assertArrayEquals(whole, strips)
    }

    @Test
    fun `strips on several cores give exactly the one-core result`() = runBlocking {
        val w = 40
        val h = 70
        val source = IntArray(w * h) { random.nextInt() or (0xFF shl 24) }
        val original = source.copyOf()
        val oneCore = source.copyOf().also { CleanPhoto.applyPixels(it, w, h, stripRows = 9) }
        val parallel = CleanPhoto.applyPixelsParallel(source, w, h, stripRows = 9, threads = 4)
        assertArrayEquals(oneCore, parallel)
        assertArrayEquals("input left unchanged", original, source)
    }
}
