package com.rrrcamera.app.camera.session

import com.rrrcamera.app.data.model.SessionConfig
import com.rrrcamera.app.data.model.SurfaceToken

/**
 * The camera session lifecycle as a state machine (design doc 02 §3).
 * Inputs only ever overwrite [Desired]; completions only ever update the
 * actual [Phase]. After every event the controller asks [SessionMachine.reconcile]
 * for the next effect, and only one Open/Close is in flight at a time — so a
 * completion can never act on stale wishes, and three quick lens crossings
 * during one open conflate into at most one more open.
 *
 * Pure (no Android types, no coroutines): unit-tested in SessionMachineTest.
 */

/** Why an open failed, as Camera2 reports it (CameraDevice.StateCallback.ERROR_*, CameraAccessException). */
enum class CameraFailure {
    /** Another app holds the camera (ERROR_CAMERA_IN_USE, or a disconnect while opening). */
    IN_USE,
    /** Too many cameras open system-wide (ERROR_MAX_CAMERAS_IN_USE). */
    MAX_IN_USE,
    /** Device policy forbids the camera (ERROR_CAMERA_DISABLED). */
    DISABLED,
    /** ERROR_CAMERA_DEVICE / ERROR_CAMERA_SERVICE: a HAL or camera-service fault. */
    DEVICE,
    /** CAMERA permission is gone. */
    PERMISSION,
    /** The HAL rejected the stream combination even after the smaller-still retry. */
    CONFIGURE,
    OTHER
}

data class Desired(
    val visible: Boolean = false,
    val surface: SurfaceToken? = null,
    val config: SessionConfig? = null,
    /** A photo capture is running: don't tear the session down under it. */
    val busy: Boolean = false,
    /** A video is recording: a lens/mode change waits, but leaving the app stops and saves it at once. */
    val recording: Boolean = false
) {
    val wantsOpen: Boolean get() = visible && surface != null && config != null
}

sealed interface Phase {
    data object Closed : Phase
    data class Opening(val gen: Int, val config: SessionConfig, val surfaceId: Long) : Phase
    data class Active(val gen: Int, val config: SessionConfig, val surfaceId: Long) : Phase
    data class Closing(val gen: Int) : Phase
    /** The camera belongs to someone else; reopen when it's free (or the app comes back). */
    data class Interrupted(val failure: CameraFailure) : Phase
    /** Waiting [delayMs] before trying again; [token] matches the timer that ends it. */
    data class Backoff(val token: Int, val delayMs: Long, val failure: CameraFailure) : Phase
    data class Failed(val failure: CameraFailure, val retryable: Boolean) : Phase
}

sealed interface SessionEvent {
    // Inputs — facts about what should be.
    data class Visibility(val visible: Boolean) : SessionEvent
    /** A new preview surface, or null when it's gone. */
    data class Surface(val token: SurfaceToken?) : SessionEvent
    data class Config(val config: SessionConfig) : SessionEvent
    data class Busy(val busy: Boolean) : SessionEvent
    data class Recording(val recording: Boolean) : SessionEvent
    data object RetryRequested : SessionEvent
    data class CameraAvailable(val cameraId: String) : SessionEvent

    // Completions — tagged with what they belong to; stale ones are dropped.
    data class Opened(val gen: Int) : SessionEvent
    data class OpenFailed(val gen: Int, val failure: CameraFailure) : SessionEvent
    data class Closed(val gen: Int) : SessionEvent
    /** The open session was lost (another client took the camera, or a device error). */
    data class Disconnected(val gen: Int) : SessionEvent
    data class RetryTimerFired(val token: Int) : SessionEvent
    data class BusyGraceExpired(val token: Int) : SessionEvent
}

sealed interface SessionEffect {
    data class Open(val gen: Int, val config: SessionConfig, val surface: SurfaceToken) : SessionEffect
    data class Close(val gen: Int) : SessionEffect
    data class ScheduleRetry(val token: Int, val delayMs: Long) : SessionEffect
    /** Wait this long for a running capture before closing anyway (doc 02 §3.2, 2 s grace). */
    data class ScheduleBusyGrace(val token: Int, val delayMs: Long) : SessionEffect
}

data class SessionState(
    val desired: Desired = Desired(),
    val phase: Phase = Phase.Closed,
    /** The one Open/Close in flight, if any — reconcile does nothing while it runs. */
    val inFlight: Int? = null,
    val nextGen: Int = 1,
    /** Failed attempts since the last successful open (resets on Opened). */
    val attempts: Int = 0,
    val nextToken: Int = 1,
    /** The Backoff timer has been scheduled. */
    val retryArmed: Boolean = false,
    /** A busy-grace timer is running ([graceToken]), or it ran out ([graceExpired]). */
    val graceToken: Int? = null,
    val graceExpired: Boolean = false,
    /** Surfaces no longer wanted; released once no session uses them (doc 02 §3.6). */
    val retired: List<SurfaceToken> = emptyList(),
    /** The gen of the session currently (or last) using the camera, for tagging device events. */
    val currentGen: Int = 0,
    /** The session was lost: close it (saving any recording), then wait as Interrupted. */
    val interruptOnClose: Boolean = false
)

object SessionMachine {

    const val BUSY_GRACE_MS = 2_000L
    private val IN_USE_BACKOFF_MS = listOf(300L, 1_000L)
    private const val DEVICE_BACKOFF_MS = 500L

    fun reduce(state: SessionState, event: SessionEvent): SessionState = when (event) {
        is SessionEvent.Visibility -> {
            val next = state.copy(desired = state.desired.copy(visible = event.visible))
            // Coming back to the app is a fresh chance after an interruption or a retryable failure.
            if (event.visible && !state.desired.visible) next.restartIfStuck() else next
        }
        is SessionEvent.Surface -> {
            val old = state.desired.surface
            val retired = if (old != null && old !== event.token) state.retired + old else state.retired
            state.copy(desired = state.desired.copy(surface = event.token), retired = retired)
        }
        is SessionEvent.Config -> state.copy(desired = state.desired.copy(config = event.config))
        is SessionEvent.Recording -> state.copy(desired = state.desired.copy(recording = event.recording))
        is SessionEvent.Busy -> if (event.busy) {
            state.copy(desired = state.desired.copy(busy = true))
        } else {
            state.copy(desired = state.desired.copy(busy = false), graceToken = null, graceExpired = false)
        }
        SessionEvent.RetryRequested -> {
            val phase = state.phase
            if (phase is Phase.Failed && phase.retryable) state.copy(phase = Phase.Closed, attempts = 0) else state
        }
        is SessionEvent.CameraAvailable -> when {
            state.phase is Phase.Interrupted -> state.copy(phase = Phase.Closed, attempts = 0)
            // Free again before the cleanup close finished: reopen straight after it.
            state.interruptOnClose && state.phase is Phase.Closing -> state.copy(interruptOnClose = false)
            else -> state
        }

        is SessionEvent.Opened -> {
            val phase = state.phase
            if (phase is Phase.Opening && phase.gen == event.gen) {
                state.copy(phase = Phase.Active(phase.gen, phase.config, phase.surfaceId), inFlight = null, attempts = 0)
            } else state
        }
        is SessionEvent.OpenFailed -> {
            val phase = state.phase
            if (phase is Phase.Opening && phase.gen == event.gen) state.copy(inFlight = null, interruptOnClose = false).afterFailure(event.failure) else state
        }
        is SessionEvent.Closed -> {
            val phase = state.phase
            if (phase is Phase.Closing && phase.gen == event.gen) {
                val next = if (state.interruptOnClose) Phase.Interrupted(CameraFailure.IN_USE) else Phase.Closed
                state.copy(phase = next, inFlight = null, interruptOnClose = false)
            } else state
        }
        // A loss during an open arrives as OpenFailed; this one is a session that is open (or is
        // about to be reported open). It is closed first, then the machine waits as Interrupted.
        is SessionEvent.Disconnected -> when (val phase = state.phase) {
            is Phase.Active -> if (phase.gen == event.gen) state.copy(interruptOnClose = true) else state
            is Phase.Opening -> if (phase.gen == event.gen) state.copy(interruptOnClose = true) else state
            else -> state
        }
        is SessionEvent.RetryTimerFired -> {
            val phase = state.phase
            if (phase is Phase.Backoff && phase.token == event.token) state.copy(phase = Phase.Closed, retryArmed = false) else state
        }
        is SessionEvent.BusyGraceExpired ->
            if (state.graceToken == event.token) state.copy(graceExpired = true) else state
    }

    /**
     * The next effect for [state], or null. Nothing while an Open/Close is in
     * flight; otherwise whatever moves the actual phase toward [Desired].
     */
    fun reconcile(state: SessionState): SessionEffect? {
        if (state.inFlight != null) return null
        val desired = state.desired
        return when (val phase = state.phase) {
            Phase.Closed -> if (desired.wantsOpen) open(state) else null
            is Phase.Active -> {
                val matches = desired.wantsOpen && desired.config == phase.config && desired.surface?.id == phase.surfaceId
                when {
                    state.interruptOnClose -> SessionEffect.Close(phase.gen)
                    matches -> null
                    // A new lens, mode or surface waits for a running capture or
                    // recording to end: the old surface stays alive until then.
                    (desired.busy || desired.recording) && desired.wantsOpen -> null
                    // Leaving the screen mid-photo: wait up to the grace period, then
                    // close anyway (the engine aborts the capture safely). A recording
                    // gets no grace: leaving stops and saves it straight away, and
                    // streaming on after the preview's window is gone hung the
                    // emulator's camera HAL in close().
                    desired.busy && !desired.recording && !state.graceExpired ->
                        if (state.graceToken == null) SessionEffect.ScheduleBusyGrace(state.nextToken, BUSY_GRACE_MS) else null
                    // A new config or surface: open() replaces the session on the device.
                    desired.wantsOpen -> open(state)
                    else -> SessionEffect.Close(phase.gen)
                }
            }
            is Phase.Backoff -> if (!state.retryArmed) SessionEffect.ScheduleRetry(phase.token, phase.delayMs) else null
            is Phase.Opening, is Phase.Closing, is Phase.Interrupted, is Phase.Failed -> null
        }
    }

    /** [state] once [effect] has been started — what the controller stores before running it. */
    fun issue(state: SessionState, effect: SessionEffect): SessionState = when (effect) {
        is SessionEffect.Open -> state.copy(
            phase = Phase.Opening(effect.gen, effect.config, effect.surface.id),
            inFlight = effect.gen,
            nextGen = effect.gen + 1,
            currentGen = effect.gen,
            graceToken = null,
            graceExpired = false
        )
        is SessionEffect.Close -> state.copy(phase = Phase.Closing(effect.gen), inFlight = effect.gen, graceToken = null, graceExpired = false)
        is SessionEffect.ScheduleRetry -> state.copy(retryArmed = true)
        is SessionEffect.ScheduleBusyGrace -> state.copy(graceToken = effect.token, nextToken = effect.token + 1)
    }

    /** Retired surfaces no session uses any more — safe to release now (and drop from the state). */
    fun releasable(state: SessionState): List<SurfaceToken> {
        val inUse = when (val phase = state.phase) {
            // An open replaces the previous session, which may still draw into the old surface
            // until the new one is up; a closing session may draw into any of them.
            is Phase.Opening, is Phase.Closing -> return emptyList()
            is Phase.Active -> phase.surfaceId
            else -> null
        }
        return state.retired.filter { it.id != inUse }
    }

    fun afterRelease(state: SessionState, released: List<SurfaceToken>): SessionState =
        state.copy(retired = state.retired.filterNot { token -> released.any { it === token } })

    /** What the screen shows (doc 02 §3.5). */
    fun uiStatus(state: SessionState): CameraUiStatus = if (state.interruptOnClose) CameraUiStatus.Interrupted else when (val phase = state.phase) {
        is Phase.Active -> {
            val desired = state.desired
            if (desired.config == phase.config && desired.surface?.id == phase.surfaceId) CameraUiStatus.Ready else CameraUiStatus.Starting
        }
        is Phase.Interrupted -> CameraUiStatus.Interrupted
        is Phase.Failed -> CameraUiStatus.Failed(phase.failure, phase.retryable)
        else -> CameraUiStatus.Starting
    }

    private fun open(state: SessionState): SessionEffect.Open =
        SessionEffect.Open(state.nextGen, state.desired.config!!, state.desired.surface!!)

    // Error policy, doc 02 §3.3.
    private fun SessionState.afterFailure(failure: CameraFailure): SessionState = when (failure) {
        CameraFailure.IN_USE, CameraFailure.MAX_IN_USE ->
            if (attempts < IN_USE_BACKOFF_MS.size) backoff(IN_USE_BACKOFF_MS[attempts], failure)
            else copy(phase = Phase.Interrupted(failure), attempts = 0) // wait for onCameraAvailable
        CameraFailure.DEVICE, CameraFailure.CONFIGURE, CameraFailure.OTHER ->
            if (attempts < 1) backoff(DEVICE_BACKOFF_MS, failure) else copy(phase = Phase.Failed(failure, retryable = true))
        CameraFailure.DISABLED, CameraFailure.PERMISSION -> copy(phase = Phase.Failed(failure, retryable = false))
    }

    private fun SessionState.backoff(delayMs: Long, failure: CameraFailure) =
        copy(phase = Phase.Backoff(nextToken, delayMs, failure), nextToken = nextToken + 1, attempts = attempts + 1, retryArmed = false)

    private fun SessionState.restartIfStuck(): SessionState = when (val phase = phase) {
        is Phase.Interrupted -> copy(phase = Phase.Closed, attempts = 0)
        is Phase.Failed -> if (phase.retryable) copy(phase = Phase.Closed, attempts = 0) else this
        else -> this
    }
}

/** The camera's state as the screen shows it (doc 02 §3.5). */
sealed interface CameraUiStatus {
    /** Black overlay while the camera opens. */
    data object Starting : CameraUiStatus
    data object Ready : CameraUiStatus
    /** Another app has the camera; recovers on its own when it's free. */
    data object Interrupted : CameraUiStatus
    data class Failed(val failure: CameraFailure, val canRetry: Boolean) : CameraUiStatus
}
