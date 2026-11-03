package com.rrrcamera.app.camera.session

import android.util.Log
import com.rrrcamera.app.data.model.SurfaceToken
import com.rrrcamera.app.data.repository.CameraRepository
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "CameraSession"

/**
 * Owns opening and closing the camera (design doc 02 §3), one per process.
 * The screen only reports facts — visible or not, the preview surface, a
 * capture running — and this decides. Events go through one queue, the
 * [SessionMachine] decides the next step, and only one open or close runs at
 * a time, so late or reordered camera callbacks can't undo a newer decision.
 *
 * Runs on [scope], which must be single-threaded (Main): the repository's
 * state is Main-confined.
 */
class CameraSessionController(
    private val repository: CameraRepository,
    private val scope: CoroutineScope,
    cameraAvailable: Flow<String> = emptyFlow(),
    private val failureOf: (Throwable) -> CameraFailure = ::cameraFailureOf
) {
    private val events = Channel<SessionEvent>(Channel.UNLIMITED)
    private var state = SessionState()

    private val _status = MutableStateFlow<CameraUiStatus>(CameraUiStatus.Starting)
    val status: StateFlow<CameraUiStatus> = _status.asStateFlow()

    private val captureBusy = MutableStateFlow(false)

    init {
        scope.launch { for (event in events) handle(event) }
        scope.launch { repository.sessionConfig.collect { send(SessionEvent.Config(it)) } }
        scope.launch { captureBusy.collect { send(SessionEvent.Busy(it)) } }
        scope.launch { repository.isRecording.collect { send(SessionEvent.Recording(it)) } }
        // The engine only reports losses of its current session; tag them with the one we opened last.
        scope.launch { repository.disconnects.drop(1).collect { send(SessionEvent.Disconnected(state.currentGen)) } }
        scope.launch { cameraAvailable.collect { send(SessionEvent.CameraAvailable(it)) } }
    }

    /** The camera screen is started (ON_START) or stopped (ON_STOP / left). */
    fun setVisible(visible: Boolean) = send(SessionEvent.Visibility(visible))

    /** A new preview surface, or null when the view's surface is destroyed. The controller releases it. */
    fun setSurface(token: SurfaceToken?) = send(SessionEvent.Surface(token))

    /** A photo capture is running: the session isn't torn down under it. */
    fun setCaptureBusy(busy: Boolean) {
        captureBusy.value = busy
    }

    fun retry() = send(SessionEvent.RetryRequested)

    private fun send(event: SessionEvent) {
        events.trySend(event)
    }

    private fun handle(event: SessionEvent) {
        state = SessionMachine.reduce(state, event)
        while (true) {
            val free = SessionMachine.releasable(state)
            if (free.isNotEmpty()) {
                state = SessionMachine.afterRelease(state, free)
                free.forEach { it.surfaceTexture.release() }
            }
            val effect = SessionMachine.reconcile(state) ?: break
            state = SessionMachine.issue(state, effect)
            run(effect)
        }
        _status.value = SessionMachine.uiStatus(state)
    }

    private fun run(effect: SessionEffect) {
        when (effect) {
            is SessionEffect.Open -> scope.launch {
                val token = effect.surface
                Log.d(TAG, "open #${effect.gen} ${effect.config}")
                val result = try {
                    repository.bindPreview(token.surfaceTexture, token.width, token.height)
                    SessionEvent.Opened(effect.gen)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val failure = failureOf(e)
                    Log.w(TAG, "open #${effect.gen} failed: $failure (${e.message})")
                    SessionEvent.OpenFailed(effect.gen, failure)
                }
                send(result)
            }
            is SessionEffect.Close -> scope.launch {
                Log.d(TAG, "close #${effect.gen}")
                // Never cancelled half-way: a recording is being saved, and the surface waits on this.
                withContext(NonCancellable) {
                    try {
                        repository.pauseCamera()
                    } catch (e: Exception) {
                        Log.w(TAG, "close #${effect.gen} failed: ${e.message}")
                    }
                }
                send(SessionEvent.Closed(effect.gen))
            }
            is SessionEffect.ScheduleRetry -> scope.launch {
                delay(effect.delayMs)
                send(SessionEvent.RetryTimerFired(effect.token))
            }
            is SessionEffect.ScheduleBusyGrace -> scope.launch {
                delay(effect.delayMs)
                send(SessionEvent.BusyGraceExpired(effect.token))
            }
        }
    }
}
