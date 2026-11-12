package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceMeteringTest {

    private val tracker = FaceMeteringTracker(arrayWidth = 4000, arrayHeight = 3000)
    private fun face(left: Int, top: Int, size: Int, score: Int = 90) = FaceBox(left, top, left + size, top + size, score)

    @Test
    fun `a new face is metered on, padded on every side`() {
        val decision = tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 0)
        assertEquals(MeteringDecision.Meter(FaceBox(900, 900, 1600, 1600, 90)), decision)
    }

    @Test
    fun `the largest confident face wins`() {
        val small = face(100, 100, 200)
        val large = face(2000, 1000, 600)
        val unsure = face(500, 500, 900, score = 20)
        val decision = tracker.onFaces(listOf(small, unsure, large), nowMs = 0) as MeteringDecision.Meter
        assertEquals(1880, decision.region.left) // the large face, padded
    }

    @Test
    fun `small movements don't move the metering`() {
        tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 0)
        assertEquals(MeteringDecision.Keep, tracker.onFaces(listOf(face(1040, 1020, 510)), nowMs = 1000))
    }

    @Test
    fun `a real move updates, but not more often than every 300 ms`() {
        tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 0)
        assertEquals(MeteringDecision.Keep, tracker.onFaces(listOf(face(2000, 1000, 500)), nowMs = 100))
        assertTrue(tracker.onFaces(listOf(face(2000, 1000, 500)), nowMs = 400) is MeteringDecision.Meter)
    }

    @Test
    fun `a face missing for a frame or two is kept, then dropped`() {
        tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 0)
        assertEquals(MeteringDecision.Keep, tracker.onFaces(emptyList(), nowMs = 300))
        assertEquals(MeteringDecision.Clear, tracker.onFaces(emptyList(), nowMs = 600))
        assertNull(tracker.region)
        assertEquals(MeteringDecision.Keep, tracker.onFaces(emptyList(), nowMs = 900)) // nothing to clear again
    }

    @Test
    fun `no face at all never changes the metering`() {
        assertEquals(MeteringDecision.Keep, tracker.onFaces(emptyList(), nowMs = 0))
    }

    @Test
    fun `a face at the frame edge is clamped to the sensor`() {
        val decision = tracker.onFaces(listOf(face(3800, 2800, 300)), nowMs = 0) as MeteringDecision.Meter
        assertEquals(4000, decision.region.right)
        assertEquals(3000, decision.region.bottom)
    }

    @Test
    fun `after a reset the same face is metered on again`() {
        tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 0)
        tracker.reset()
        assertTrue(tracker.onFaces(listOf(face(1000, 1000, 500)), nowMs = 1000) is MeteringDecision.Meter)
    }
}
