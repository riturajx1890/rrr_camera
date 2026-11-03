package com.rrrcamera.app.camera.session

import android.graphics.SurfaceTexture
import com.rrrcamera.app.data.model.SessionConfig
import com.rrrcamera.app.data.model.SessionTemplate
import com.rrrcamera.app.data.model.SurfaceToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The session state machine (design doc 02 §3): reconcile rows, error policy,
 * and the doc 02 §5 race cases, driven event by event with completions
 * delivered whenever the test chooses — late, reordered or not at all.
 */
class SessionMachineTest {

    private fun config(cameraId: String) = SessionConfig(cameraId, SessionTemplate.PHOTO, null, null)
    private fun surface() = SurfaceToken(SurfaceTexture(0), 1080, 1440) // inert JVM stub

    /** Applies events, starts each effect reconcile asks for, and keeps a log of them. */
    private class Driver {
        var state = SessionState()
        val effects = mutableListOf<SessionEffect>()
        val released = mutableListOf<SurfaceToken>()

        fun send(event: SessionEvent): Driver {
            state = SessionMachine.reduce(state, event)
            while (true) {
                val free = SessionMachine.releasable(state)
                if (free.isNotEmpty()) {
                    released += free
                    state = SessionMachine.afterRelease(state, free)
                }
                val effect = SessionMachine.reconcile(state) ?: break
                effects += effect
                state = SessionMachine.issue(state, effect)
            }
            return this
        }

        val opens get() = effects.filterIsInstance<SessionEffect.Open>()
        val closes get() = effects.filterIsInstance<SessionEffect.Close>()
        fun lastOpen() = opens.last()
    }

    private fun started(config: SessionConfig = config("0"), token: SurfaceToken = surface()) = Driver()
        .send(SessionEvent.Config(config))
        .send(SessionEvent.Surface(token))
        .send(SessionEvent.Visibility(true))

    @Test
    fun `nothing opens until visible with a surface and a config`() {
        val d = Driver()
        d.send(SessionEvent.Config(config("0"))).send(SessionEvent.Surface(surface()))
        assertTrue(d.effects.isEmpty())
        d.send(SessionEvent.Visibility(true))
        assertEquals(1, d.opens.size)
        assertEquals(CameraUiStatus.Starting, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `an open completes to ready`() {
        val d = started()
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
        assertNull(d.state.inFlight)
    }

    // ── Ported from CameraOpenTrackerTest ────────────────────────────────

    @Test
    fun `a stale success is ignored`() {
        val d = started()
        val first = d.lastOpen().gen
        d.send(SessionEvent.Config(config("4"))) // changes while the first open runs
        d.send(SessionEvent.Opened(first)) // first open lands → second open issued
        val second = d.lastOpen().gen
        d.send(SessionEvent.Opened(first)) // a duplicate of the stale result
        assertEquals(CameraUiStatus.Starting, SessionMachine.uiStatus(d.state))
        d.send(SessionEvent.Opened(second))
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `a stale failure is ignored`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.OpenFailed(gen, CameraFailure.DEVICE)) // late, for an open that already succeeded
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `stopping closes, and a result from before the stop changes nothing`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Visibility(false))
        assertEquals(SessionEffect.Close(gen), d.effects.last())
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Closed(gen))
        assertEquals(Phase.Closed, d.state.phase)
    }

    // ── Doc 02 §5 race cases ─────────────────────────────────────────────

    @Test
    fun `race 1 - three config changes during one open give exactly two opens, ending on the last`() {
        val d = started(config("0"))
        val first = d.lastOpen().gen
        d.send(SessionEvent.Config(config("2")))
        d.send(SessionEvent.Config(config("4")))
        d.send(SessionEvent.Config(config("0b")))
        d.send(SessionEvent.Opened(first))
        assertEquals(2, d.opens.size)
        assertEquals(config("0b"), d.lastOpen().config)
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `race 2 - busy on A, switch to B then C, open C once busy ends (never B)`() {
        val d = started(config("A"))
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        d.send(SessionEvent.Busy(true)) // recording / capture running
        d.send(SessionEvent.Config(config("B")))
        d.send(SessionEvent.Config(config("C")))
        assertEquals(1, d.opens.size) // nothing torn down under it
        d.send(SessionEvent.Busy(false))
        assertEquals(config("C"), d.lastOpen().config)
        assertTrue(d.opens.none { it.config == config("B") })
    }

    @Test
    fun `race 3 - stopped then started again while busy causes no close-open churn`() {
        val d = started()
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        d.send(SessionEvent.Busy(true))
        d.send(SessionEvent.Visibility(false))
        d.send(SessionEvent.Visibility(true))
        d.send(SessionEvent.Busy(false))
        assertEquals(1, d.opens.size)
        assertTrue(d.closes.isEmpty())
    }

    @Test
    fun `race 4 - a retry timer that fires after stop opens nothing`() {
        val d = started()
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.IN_USE))
        val timer = d.effects.last() as SessionEffect.ScheduleRetry
        d.send(SessionEvent.Visibility(false))
        d.send(SessionEvent.RetryTimerFired(timer.token))
        assertEquals(1, d.opens.size)
    }

    @Test
    fun `race 5 - camera available while stopped opens nothing, until started`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Disconnected(gen)) // another app took it
        assertEquals(SessionEffect.Close(gen), d.effects.last()) // cleanup first (saves a recording)
        d.send(SessionEvent.Closed(gen))
        assertEquals(CameraUiStatus.Interrupted, SessionMachine.uiStatus(d.state))
        d.send(SessionEvent.Visibility(false))
        d.send(SessionEvent.CameraAvailable("0"))
        assertEquals(1, d.opens.size)
        d.send(SessionEvent.Visibility(true))
        assertEquals(2, d.opens.size)
    }

    @Test
    fun `race 6 - a new surface reopens once, and the old one is released only after`() {
        val old = surface()
        val d = started(token = old)
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        val replacement = surface()
        d.send(SessionEvent.Surface(replacement))
        assertEquals(2, d.opens.size)
        assertTrue("old surface must wait for the new session", d.released.isEmpty())
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        assertEquals(replacement.id, (d.state.phase as Phase.Active).surfaceId)
        assertTrue(d.released.any { it === old })
    }

    @Test
    fun `race 7 - a capture in progress gets a grace period before the camera closes`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Busy(true))
        d.send(SessionEvent.Visibility(false))
        val grace = d.effects.last() as SessionEffect.ScheduleBusyGrace
        assertEquals(SessionMachine.BUSY_GRACE_MS, grace.delayMs)
        assertTrue("no close while busy", d.closes.isEmpty())
        d.send(SessionEvent.BusyGraceExpired(grace.token))
        assertEquals(SessionEffect.Close(gen), d.effects.last())
    }

    @Test
    fun `a lens or mode change waits for a recording however long it runs`() {
        val d = started(config("A"))
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        d.send(SessionEvent.Recording(true))
        d.send(SessionEvent.Config(config("B")))
        assertTrue("no grace timer for a config change", d.effects.none { it is SessionEffect.ScheduleBusyGrace })
        assertEquals(1, d.opens.size)
        d.send(SessionEvent.Recording(false))
        assertEquals(config("B"), d.lastOpen().config)
    }

    @Test
    fun `leaving while recording closes at once, with no grace`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Recording(true))
        d.send(SessionEvent.Visibility(false))
        assertEquals(SessionEffect.Close(gen), d.effects.last())
        assertTrue(d.effects.none { it is SessionEffect.ScheduleBusyGrace })
    }

    @Test
    fun `a disconnect while busy still closes at once`() {
        val d = started()
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Busy(true))
        d.send(SessionEvent.Disconnected(gen))
        assertEquals(SessionEffect.Close(gen), d.effects.last())
    }

    @Test
    fun `a stale disconnect from an older session changes nothing`() {
        val d = started()
        val first = d.lastOpen().gen
        d.send(SessionEvent.Opened(first))
        d.send(SessionEvent.Config(config("4")))
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        d.send(SessionEvent.Disconnected(first))
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `a lost surface closes the camera and releases the surface after`() {
        val token = surface()
        val d = started(token = token)
        val gen = d.lastOpen().gen
        d.send(SessionEvent.Opened(gen))
        d.send(SessionEvent.Surface(null))
        assertEquals(SessionEffect.Close(gen), d.effects.last())
        assertTrue(d.released.isEmpty())
        d.send(SessionEvent.Closed(gen))
        assertTrue(d.released.any { it === token })
    }

    // ── Error policy, doc 02 §3.3 ────────────────────────────────────────

    @Test
    fun `camera in use backs off twice, then waits for the camera to be free`() {
        val d = started()
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.IN_USE))
        val first = d.effects.last() as SessionEffect.ScheduleRetry
        assertEquals(300L, first.delayMs)
        d.send(SessionEvent.RetryTimerFired(first.token))
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.IN_USE))
        val second = d.effects.last() as SessionEffect.ScheduleRetry
        assertEquals(1_000L, second.delayMs)
        d.send(SessionEvent.RetryTimerFired(second.token))
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.IN_USE))
        assertEquals(CameraUiStatus.Interrupted, SessionMachine.uiStatus(d.state))
        d.send(SessionEvent.CameraAvailable("0"))
        assertEquals(4, d.opens.size) // recovered without a tap
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        assertEquals(CameraUiStatus.Ready, SessionMachine.uiStatus(d.state))
    }

    @Test
    fun `a device error retries once, then offers tap to retry`() {
        val d = started()
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.DEVICE))
        val timer = d.effects.last() as SessionEffect.ScheduleRetry
        assertEquals(500L, timer.delayMs)
        d.send(SessionEvent.RetryTimerFired(timer.token))
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.DEVICE))
        assertEquals(CameraUiStatus.Failed(CameraFailure.DEVICE, canRetry = true), SessionMachine.uiStatus(d.state))
        d.send(SessionEvent.RetryRequested)
        assertEquals(3, d.opens.size)
    }

    @Test
    fun `a camera disabled by policy is not retried`() {
        val d = started()
        d.send(SessionEvent.OpenFailed(d.lastOpen().gen, CameraFailure.DISABLED))
        assertEquals(CameraUiStatus.Failed(CameraFailure.DISABLED, canRetry = false), SessionMachine.uiStatus(d.state))
        d.send(SessionEvent.RetryRequested)
        d.send(SessionEvent.Visibility(false)).send(SessionEvent.Visibility(true))
        assertEquals(1, d.opens.size)
    }

    @Test
    fun `controls never reopen - only the session config does`() {
        val d = started()
        d.send(SessionEvent.Opened(d.lastOpen().gen))
        d.send(SessionEvent.Config(config("0"))) // same config again (a flash or EV change upstream)
        assertEquals(1, d.opens.size)
    }
}
