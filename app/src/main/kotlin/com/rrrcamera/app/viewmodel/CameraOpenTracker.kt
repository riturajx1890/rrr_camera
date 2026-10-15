package com.rrrcamera.app.viewmodel

enum class CameraOpenState { OPENING, READY, FAILED }

/**
 * Tracks the camera (re)open lifecycle with a generation number, so only the
 * LATEST open may decide ready/failed. Several opens can overlap (two quick
 * lens crossings, resume + surface change); without this, an older open that
 * finished late flipped "ready" on while a newer one was still in flight,
 * and a failure only got logged, leaving the black overlay up forever.
 * Pure — unit-tested in CameraOpenTrackerTest.
 */
class CameraOpenTracker {
    var state: CameraOpenState = CameraOpenState.OPENING
        private set

    private var generation = 0

    /** Starts a new open; returns its generation for [succeeded]/[failed]. */
    fun begin(): Int {
        generation++
        state = CameraOpenState.OPENING
        return generation
    }

    /** The camera was closed (app backgrounded) — any open still in flight is now stale. */
    fun invalidate() {
        begin()
    }

    fun succeeded(openGeneration: Int) {
        if (openGeneration == generation) state = CameraOpenState.READY
    }

    fun failed(openGeneration: Int) {
        if (openGeneration == generation) state = CameraOpenState.FAILED
    }
}
