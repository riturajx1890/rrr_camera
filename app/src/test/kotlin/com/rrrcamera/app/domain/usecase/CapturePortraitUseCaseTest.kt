package com.rrrcamera.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class CapturePortraitUseCaseTest {

    @Test
    fun `subject pixels stay sharp regardless of depth`() {
        // A confidently-a-person pixel should get zero blur even if its
        // depth happens to sit far from the average subject depth.
        val mask = floatArrayOf(1f, 1f, 0f, 0f)
        val depth = floatArrayOf(10f, 0f, 10f, 5f) // subject-depth avg = 5

        val blur = computeBlurAmount(mask, depth)

        assertEquals(0f, blur[0], 0.0001f)
        assertEquals(0f, blur[1], 0.0001f)
    }

    @Test
    fun `background right behind the subject blurs less than the far background`() {
        // Subject pixels all sit at depth 10 (nearest = MiDaS convention).
        // Background pixel 2 sits close to that depth (just behind the
        // subject); background pixel 3 sits far from it (the far wall).
        val mask = floatArrayOf(1f, 1f, 0f, 0f)
        val depth = floatArrayOf(10f, 10f, 8f, 0f)

        val blur = computeBlurAmount(mask, depth)

        assert(blur[2] < blur[3]) {
            "near-background (${blur[2]}) should blur less than far-background (${blur[3]})"
        }
    }

    @Test
    fun `output never leaves the 0 to 1 range`() {
        val mask = floatArrayOf(0f, 0.3f, 0.7f, 1f, 0.5f)
        val depth = floatArrayOf(-5f, 0f, 3f, 8f, 100f)

        val blur = computeBlurAmount(mask, depth)

        for (b in blur) {
            assert(b in 0f..1f) { "blur amount $b out of [0,1] range" }
        }
    }

    @Test
    fun `flat depth (no scene variation) does not produce NaN`() {
        val mask = floatArrayOf(1f, 0f, 0f)
        val depth = floatArrayOf(5f, 5f, 5f) // zero range

        val blur = computeBlurAmount(mask, depth)

        for (b in blur) {
            assert(!b.isNaN()) { "blur amount was NaN" }
        }
    }

    @Test
    fun `no confident subject pixels still produces a well-defined result`() {
        // An empty/no-person scene — every mask value below the 0.5 threshold.
        val mask = floatArrayOf(0.1f, 0.2f, 0.3f)
        val depth = floatArrayOf(1f, 5f, 9f)

        val blur = computeBlurAmount(mask, depth)

        for (b in blur) {
            assert(!b.isNaN() && b in 0f..1f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `mismatched mask and depth sizes are rejected`() {
        computeBlurAmount(floatArrayOf(1f, 2f), floatArrayOf(1f))
    }
}
