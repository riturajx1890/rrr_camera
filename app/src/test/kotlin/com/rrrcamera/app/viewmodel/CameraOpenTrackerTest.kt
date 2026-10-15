package com.rrrcamera.app.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraOpenTrackerTest {

    @Test
    fun `latest open succeeding makes the camera ready`() {
        val tracker = CameraOpenTracker()
        tracker.succeeded(tracker.begin())
        assertEquals(CameraOpenState.READY, tracker.state)
    }

    @Test
    fun `older open finishing late does not mark ready while a newer one is in flight`() {
        // Regression: two quick lens crossings — the first open's success
        // removed the black overlay during the second switch.
        val tracker = CameraOpenTracker()
        val first = tracker.begin()
        tracker.begin()
        tracker.succeeded(first)
        assertEquals(CameraOpenState.OPENING, tracker.state)
    }

    @Test
    fun `latest open failing is surfaced`() {
        // Regression: a failed open only logged, leaving the overlay black forever.
        val tracker = CameraOpenTracker()
        tracker.failed(tracker.begin())
        assertEquals(CameraOpenState.FAILED, tracker.state)
    }

    @Test
    fun `superseded open failing is ignored`() {
        val tracker = CameraOpenTracker()
        val first = tracker.begin()
        val second = tracker.begin()
        tracker.failed(first)
        assertEquals(CameraOpenState.OPENING, tracker.state)
        tracker.succeeded(second)
        assertEquals(CameraOpenState.READY, tracker.state)
    }

    @Test
    fun `open in flight when the camera is closed cannot mark ready`() {
        val tracker = CameraOpenTracker()
        val open = tracker.begin()
        tracker.invalidate()
        tracker.succeeded(open)
        assertEquals(CameraOpenState.OPENING, tracker.state)
    }

    @Test
    fun `retry after failure starts opening again`() {
        val tracker = CameraOpenTracker()
        tracker.failed(tracker.begin())
        tracker.begin()
        assertEquals(CameraOpenState.OPENING, tracker.state)
    }
}
