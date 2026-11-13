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
private const val MB = 1024L * 1024L

/**
 * A shot whose frames are taken. [heldBytes] is what its frames (the HAL
 * JPEGs) hold while it waits; [process] decodes, develops and saves them.
 */
class Taken<R>(val heldBytes: Long, val process: suspend () -> R)

/**
 * How much may wait to be processed before the shutter pauses (design doc 03
 * §3.5, plan Phase 5.1). Shots are processed one at a time, so the processing
 * peak is one shot's working set (each heavy stage checks the heap itself);
 * what grows while the user keeps shooting is the frames waiting their turn.
 * So the limit is in bytes: many quick photos (~4 MB each) fit, but not a
 * pile of 12-frame Night bursts (~50 MB each). [maxShots] keeps the wait for
 * the last one reasonable.
 */
data class QueueLimits(val maxBytes: Long, val maxShots: Int) {
    companion object {
        /** From the app's heap limit: 12 % of it for waiting frames, at least 16 MB, at most 96 MB. */
        fun forHeap(maxHeapBytes: Long) = QueueLimits(
            maxBytes = (maxHeapBytes * 12 / 100).coerceIn(16 * MB, 96 * MB),
            maxShots = 6
        )
    }
}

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
    private val limits: QueueLimits = QueueLimits.forHeap(Runtime.getRuntime().maxMemory()),
    private val processingDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private data class Unsaved(val shots: Int = 0, val bytes: Long = 0L)

    private val _isAcquiring = MutableStateFlow(false)
    /** The camera is taking a shot's frames (timer countdown included). Flip, mode and gallery wait for it. */
    val isAcquiring: StateFlow<Boolean> = _isAcquiring.asStateFlow()

    private val unsaved = MutableStateFlow(Unsaved())

    /** Shots taken but not saved yet: waiting for, or in, processing. */
    val processingCount: StateFlow<Int> = unsaved.map { it.shots }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The shutter is usable: nothing is being taken, and the waiting shots are within [limits]. */
    val canShoot: StateFlow<Boolean> = combine(_isAcquiring, unsaved) { acquiring, waiting -> !acquiring && waiting.fits() }
        .stateIn(scope, SharingStarted.Eagerly, true)

    /** The shutter is blocked only because earlier shots are still being processed. */
    val isWaitingForProcessing: StateFlow<Boolean> = combine(_isAcquiring, unsaved) { acquiring, waiting -> !acquiring && !waiting.fits() }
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

    private fun Unsaved.fits() = shots < limits.maxShots && bytes < limits.maxBytes

    /**
     * Starts a shot named [name] (for logs). Returns false, and does nothing,
     * when the shutter isn't usable ([canShoot]). [acquire] takes the frames
     * (and runs any timer first); a failure there or in processing ends in
     * [failure], never in a stuck shutter.
     */
    fun submit(name: String, acquire: suspend () -> Taken<R>): Boolean {
        if (!canShoot.value) return false
        _isAcquiring.value = true
        unsaved.update { it.copy(shots = it.shots + 1) }
        scope.launch {
            val pressedAt = System.nanoTime()
            val shot = try {
                CaptureTrace.section("$name:take") { acquire() }.also { taken ->
                    unsaved.update { it.copy(bytes = it.bytes + taken.heldBytes) }
                    Log.i(TAG, "$name: frames taken in ${msSince(pressedAt)} ms (${taken.heldBytes / 1024} KB; waiting ${unsaved.value.bytes / MB} MB)")
                }
            } catch (e: CancellationException) {
                unsaved.update { it.copy(shots = it.shots - 1) }
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "$name: taking the frames failed", e)
                unsaved.update { it.copy(shots = it.shots - 1) }
                _failure.value = ShotFailure(name, e)
                null
            } finally {
                _isAcquiring.value = false
            }
            if (shot != null) process(name, shot, pressedAt)
        }
        return true
    }

    private suspend fun process(name: String, shot: Taken<R>, pressedAt: Long) {
        try {
            val outcome = processing.withLock {
                val startedAt = System.nanoTime()
                CaptureTrace.section("$name:process") { withContext(processingDispatcher) { shot.process() } }.also {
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
            unsaved.update { Unsaved(it.shots - 1, it.bytes - shot.heldBytes) }
        }
    }

    private fun msSince(nanos: Long) = (System.nanoTime() - nanos) / 1_000_000

    fun dismissFailure() {
        _failure.value = null
    }
}

data class SavedShot<R>(val seq: Long, val outcome: R)

data class ShotFailure(val name: String, val error: Throwable)
