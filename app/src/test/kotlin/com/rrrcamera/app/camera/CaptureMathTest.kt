package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMathTest {

    // ── HDR brackets ──────────────────────────────────────────────────────

    @Test
    fun `bracket is 2 EV on a third-stop device`() {
        assertEquals(-6 to 6, hdrBracketSteps(base = 0, evPerStep = 1f / 3f, min = -12, max = 12))
    }

    @Test
    fun `bracket is 2 EV on a sixth-stop device, not the old 0_67 EV`() {
        // Regression: fixed ±4 index steps were only ±0.67 EV at 1/6 EV per step.
        assertEquals(-12 to 12, hdrBracketSteps(base = 0, evPerStep = 1f / 6f, min = -24, max = 24))
    }

    @Test
    fun `bracket is 2 EV on a half-stop device`() {
        assertEquals(-4 to 4, hdrBracketSteps(base = 0, evPerStep = 0.5f, min = -4, max = 4))
    }

    @Test
    fun `bracket shrinks evenly when the base is near the top of the range`() {
        // Regression: only the over bracket got clamped, giving an uneven bracket.
        assertEquals(6 to 12, hdrBracketSteps(base = 9, evPerStep = 1f / 3f, min = -12, max = 12))
    }

    @Test
    fun `bracket shrinks evenly when the base is near the bottom of the range`() {
        assertEquals(-12 to -8, hdrBracketSteps(base = -10, evPerStep = 1f / 3f, min = -12, max = 12))
    }

    @Test
    fun `base at a limit leaves no room`() {
        assertEquals(12 to 12, hdrBracketSteps(base = 12, evPerStep = 1f / 3f, min = -12, max = 12))
    }

    @Test
    fun `base outside the range is clamped first`() {
        assertEquals(12 to 12, hdrBracketSteps(base = 20, evPerStep = 1f / 3f, min = -12, max = 12))
    }

    // ── Decode sample size ───────────────────────────────────────────────

    @Test
    fun `16 MP decodes at an eighth for a 256 px proxy`() {
        assertEquals(8, sampleSizeFor(4624, 3468, minShortSide = 256))
    }

    @Test
    fun `small image is decoded at full size`() {
        assertEquals(1, sampleSizeFor(300, 200, minShortSide = 256))
    }

    @Test
    fun `sample size keeps the short side at least the minimum`() {
        val sample = sampleSizeFor(4000, 3000, minShortSide = 160)
        assertTrue(3000 / sample >= 160)
        assertTrue(3000 / (sample * 2) < 160)
    }

    @Test
    fun `invalid sizes fall back to 1`() {
        assertEquals(1, sampleSizeFor(0, 0, minShortSide = 256))
        assertEquals(1, sampleSizeFor(-1, 100, minShortSide = 256))
    }

    // ── SuperRes gate ────────────────────────────────────────────────────

    @Test
    fun `super-res is off below 2_5x digital zoom`() {
        // Regression: it ran at any digital zoom above 1.05x and saved a
        // 1600x1200 photo smaller than the crop it started from.
        assertFalse(superResApplies(1.1f))
        assertFalse(superResApplies(2.0f))
        assertFalse(superResApplies(2.49f))
    }

    @Test
    fun `super-res is on from 2_5x digital zoom`() {
        assertTrue(superResApplies(2.5f))
        assertTrue(superResApplies(8f))
    }

    private val mb = 1024L * 1024L

    @Test
    fun `night keeps every frame when the heap has room`() {
        // 6 frames: 5 more arrays + decode bitmap + output bitmap = 7 x 50 MB.
        assertEquals(6, nightFramesThatFit(6, 50 * mb, 350 * mb))
    }

    @Test
    fun `night trims the burst to what the heap holds`() {
        // The on-device failure: 12 MP frames, ~300 MB left -> 1 + (6 - 2) = 5.
        assertEquals(5, nightFramesThatFit(6, 50 * mb, 300 * mb))
        assertEquals(5, nightFramesThatFit(12, 50 * mb, 349 * mb))
    }

    @Test
    fun `night has nothing to merge when no second frame fits`() {
        assertEquals(1, nightFramesThatFit(6, 50 * mb, 149 * mb))
        assertEquals(1, nightFramesThatFit(6, 50 * mb, 0L))
        assertEquals(2, nightFramesThatFit(6, 50 * mb, 150 * mb))
    }
}
