package com.rrrcamera.app.domain.capture

import android.util.Log
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "CaptureCoordinator"

/** Shots taken but not yet saved; past this the shutter waits ("Processing…"). Phase 5 replaces it with a memory budget. */
const val MAX_UNSAVED_SHOTS = 2

/** A shot whose frames are taken: calling it processes and saves them, giving the shot's result. */
typealias Unsaved<R> = suspend () -> R

/**
 * Runs every photo in two parts (design doc 03 §3.1, §3.5): **acquire**
 * needs the camera and blocks the shutter; **process** (decode, merge, ML,
 * save) runs afterwards in the background, one shot at a time, while the
 * next shot is already being taken.
 *
 * App-scoped (AppContainer), not viewModelScope: leaving the camera screen
 * or a configuration change doesn't kill a Night merge half-way (doc 03 P11).
 * If the process dies, an unsaved shot is lost — best effort (doc 01 §1).
 *
 * State lives here, not in the ViewModel (doc 01 §4.4): how many shots are
 * still processing (the thumbnail spinner), the last saved photo, and a
 * failure that stays until the user dismisses it. Confined to [scope]'s
 * thread (Main); processing runs on [processingDispatcher].
 */
class CaptureCoordinator<R>(
    private val scope: CoroutineScope,
    private val processingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val maxUnsaved: Int = MAX_UNSAVED_SHOTS
) {
    private val _isAcquiring = MutableStateFlow(false)
    /** The camera is taking a shot's frames (timer countdown included). Flip, mode and gallery wait for it. */
    val isAcquiring: StateFlow<Boolean> = _isAcquiring.asStateFlow()

    private val _unsaved = MutableStateFlow(0)
    /** Shots taken but not saved yet: waiting for, or in, processing. */
    val processingCount: StateFlow<Int> = _unsaved.asStateFlow()

    /** The shutter is usable: nothing is being taken, and the unsaved-shot limit isn't reached. */
    val canShoot: StateFlow<Boolean> = combine(_isAcquiring, _unsaved) { acquiring, unsaved -> !acquiring && unsaved < maxUnsaved }
        .stateIn(scope, SharingStarted.Eagerly, true)

    /** The shutter is blocked only because earlier shots are still being processed. */
    val isWaitingForProcessing: StateFlow<Boolean> = combine(_isAcquiring, _unsaved) { acquiring, unsaved -> !acquiring && unsaved >= maxUnsaved }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _lastSaved = MutableStateFlow<SavedShot<R>?>(null)
    /** The newest saved shot; [SavedShot.seq] changes for every save, even of an identical-looking result. */
    val lastSaved: StateFlow<SavedShot<R>?> = _lastSaved.asStateFlow()

    private val _failure = MutableStateFlow<ShotFailure?>(null)
    /** The last failed shot, kept until [dismissFailure] — so one that failed while nobody looked isn't lost. */
    val failure: StateFlow<ShotFailure?> = _failure.asStateFlow()

    val hasFailure: StateFlow<Boolean> = _failure.map { it != null }.stateIn(scope, SharingStarted.Eagerly, false)

    private val processing = Mutex()
    private var seq = 0L

    /**
     * Starts a shot named [name] (for logs). Returns false, and does nothing,
     * when the shutter isn't usable ([canShoot]). [acquire] takes the frames
     * (and runs any timer first); a failure there or in processing ends in
     * [failure], never in a stuck shutter.
     */
    fun submit(name: String, acquire: suspend () -> Unsaved<R>): Boolean {
        if (!canShoot.value) return false
        _isAcquiring.value = true
        _unsaved.update { it + 1 }
        scope.launch {
            val pressedAt = System.nanoTime()
            val shot = try {
                acquire().also { Log.i(TAG, "$name: frames taken in ${msSince(pressedAt)} ms") }
            } catch (e: CancellationException) {
                _unsaved.update { it - 1 }
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "$name: taking the frames failed", e)
                _unsaved.update { it - 1 }
                _failure.value = ShotFailure(name, e)
                null
            } finally {
                _isAcquiring.value = false
            }
            if (shot != null) process(name, shot, pressedAt)
        }
        return true
    }

    private suspend fun process(name: String, shot: Unsaved<R>, pressedAt: Long) {
        try {
            val outcome = processing.withLock {
                val startedAt = System.nanoTime()
                withContext(processingDispatcher) { shot() }.also {
                    Log.i(TAG, "$name: processed in ${msSince(startedAt)} ms, saved ${msSince(pressedAt)} ms after the shutter")
                }
            }
            _lastSaved.value = SavedShot(++seq, outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "$name: processing failed", e)
            _failure.value = ShotFailure(name, e)
        } finally {
            _unsaved.update { it - 1 }
        }
    }

    private fun msSince(nanos: Long) = (System.nanoTime() - nanos) / 1_000_000

    fun dismissFailure() {
        _failure.value = null
    }
}

data class SavedShot<R>(val seq: Long, val outcome: R)

data class ShotFailure(val name: String, val error: Throwable)
