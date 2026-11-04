package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design doc 03 §3.2.2: the meter rules and the manual exposure split. */
class HdrBracketPlanTest {

    private val now = 10_000_000_000L
    private val exposureRange = 10_000L..500_000_000L // 10 µs .. 0.5 s
    private val isoRange = 50..3200
    private val maxFrameDuration = 500_000_000L

    private fun meter(
        ageMs: Long = 50,
        aeState: Int? = HdrBracketPlan.AE_STATE_CONVERGED,
        exposureNs: Long? = 10_000_000L, // 1/100 s
        iso: Int? = 200,
        compensation: Int? = 0
    ) = PreviewMeter(now - ageMs * 1_000_000, aeState, compensation, exposureNs, iso, postRawBoost = 100)

    @Test
    fun `a fresh settled meter is used`() {
        assertTrue(HdrBracketPlan.meterUsable(meter(), now))
    }

    @Test
    fun `a stale, searching or incomplete meter is not`() {
        assertFalse(HdrBracketPlan.meterUsable(meter(ageMs = 600), now))
        assertFalse(HdrBracketPlan.meterUsable(meter(aeState = HdrBracketPlan.AE_STATE_SEARCHING), now))
        assertFalse(HdrBracketPlan.meterUsable(meter(aeState = HdrBracketPlan.AE_STATE_PRECAPTURE), now))
        assertFalse(HdrBracketPlan.meterUsable(meter(exposureNs = null), now))
        assertFalse(HdrBracketPlan.meterUsable(meter(iso = 0), now))
        assertFalse(HdrBracketPlan.meterUsable(null, now))
    }

    @Test
    fun `under exposes by shortening the time, ISO unchanged`() {
        val under = HdrBracketPlan.manualExposure(10_000_000L, 200, -2f, exposureRange, isoRange, maxFrameDuration)
        assertEquals(2_500_000L, under.exposureNs)
        assertEquals(200, under.iso)
        assertEquals(-2f, under.achievedEv, 0.01f)
    }

    @Test
    fun `over exposes with time up to the motion cap, then ISO`() {
        // 1/30 s × 4 = 133 ms > 1/15 s cap: time 66.7 ms (×2), ISO 200 → 400 (×2).
        val over = HdrBracketPlan.manualExposure(33_333_333L, 200, 2f, exposureRange, isoRange, maxFrameDuration)
        assertEquals(HdrBracketPlan.MOTION_CAP_NS, over.exposureNs)
        assertEquals(400, over.iso)
        assertEquals(2f, over.achievedEv, 0.01f)
    }

    @Test
    fun `the base frame is never shortened by the motion cap`() {
        // A dark scene already metered at 1/8 s keeps 1/8 s for its normal frame.
        val base = HdrBracketPlan.manualExposure(125_000_000L, 800, 0f, exposureRange, isoRange, maxFrameDuration)
        assertEquals(125_000_000L, base.exposureNs)
        assertEquals(800, base.iso)
    }

    @Test
    fun `ISO clamps at the sensor's top and the achieved EV says so`() {
        // 1/15 s at ISO 1600: +2 EV wants ISO 6400, the sensor stops at 3200 → +1 EV.
        val over = HdrBracketPlan.manualExposure(HdrBracketPlan.MOTION_CAP_NS, 1600, 2f, exposureRange, isoRange, maxFrameDuration)
        assertEquals(3200, over.iso)
        assertEquals(1f, over.achievedEv, 0.01f)
    }

    @Test
    fun `frame duration never exceeds the sensor's longest`() {
        val over = HdrBracketPlan.manualExposure(200_000_000L, 3200, 2f, exposureRange, isoRange, maxFrameDurationNs = 250_000_000L)
        assertTrue(over.exposureNs <= 250_000_000L)
        assertTrue(over.frameDurationNs <= 250_000_000L)
    }

    @Test
    fun `a full bracket is three frames at about -2, 0, +2 EV`() {
        val plan = HdrBracketPlan.manualBracket(meter(), 2f, exposureRange, isoRange, maxFrameDuration)
        assertNotNull(plan)
        assertEquals(listOf(-2f, 0f, 2f), plan!!.map { Math.round(it.achievedEv).toFloat() })
    }

    @Test
    fun `no bracket when clamping leaves less than 1 EV on a side`() {
        // Already at the longest exposure and top ISO: nothing left above.
        val maxed = meter(exposureNs = HdrBracketPlan.MOTION_CAP_NS, iso = 3200)
        assertNull(HdrBracketPlan.manualBracket(maxed, 2f, exposureRange, isoRange, maxFrameDuration))
    }

    @Test
    fun `B settles only on the asked compensation with AE converged`() {
        assertTrue(HdrBracketPlan.settledAt(meter(compensation = -6), -6))
        assertFalse(HdrBracketPlan.settledAt(meter(compensation = 0), -6))
        assertFalse(HdrBracketPlan.settledAt(meter(compensation = -6, aeState = HdrBracketPlan.AE_STATE_SEARCHING), -6))
    }
}
