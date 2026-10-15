# RRR Camera — Resource ownership and concurrency contracts

Status: proposal rev 2, 2026-10-15. Docs 01–03 each made sensible local choices: an app-scoped
container, a serialised camera controller, and an app-scoped capture coordinator. On their own,
those choices don't say who owns what when the three meet. This doc is that contract. If it
disagrees with 01–03, this doc wins.
Related: [01-app-architecture.md](01-app-architecture.md),
[02-camera-session-lifecycle.md](02-camera-session-lifecycle.md),
[03-capture-pipeline.md](03-capture-pipeline.md).

---

## 1. Three independent lifetimes

| Lifetime | Starts | Ends | Owner |
|---|---|---|---|
| **Camera device + capture session** | `Open` effect succeeds | `Close` / reconfigure effect completes | `CameraSessionController` (doc 02) |
| **Capture job + its buffers** | Shutter accepted (memory reserved, doc 03 §3.5) | Commit succeeds or fails, and every buffer has been released | `CaptureCoordinator` (doc 03) |
| **ML interpreter + processing resources** | First lease after a load | Evicted while idle (§3) | `ModelHost` in `AppContainer` |

Each lifetime ends on its own. None of them ends just because another one did:

- Closing the camera **does not** cancel a job whose frames are fully acquired. From then on the job
  holds only `ByteArray`s and its own bitmaps and never touches the camera again.
- A job that is still **acquiring** holds an *acquisition lease* on the session (§2). The controller
  can't close or reconfigure the session while that lease is held. It can only ask for an abort
  (doc 03 §3.2.3) and wait for `AcquisitionQuiescent`.
- Memory trimming or UI visibility never closes an interpreter a job is using (§3).

## 2. Ownership table

| Resource | Created by | Used by | Released by | Released when |
|---|---|---|---|---|
| Camera `HandlerThread` + `cameraDispatcher` | `AppContainer` init | Controller effects, port callbacks | Nobody in production. `AppContainer.close()` in tests | Process end |
| `CameraDevice` | Controller `Open` effect | Port only | Controller `Close` effect | No acquisition lease held, and recording finalised (§4) |
| `CameraCaptureSession` | Controller `Open` / `Reconfigure` | Port: repeating request, acquisition | Controller | Same as above. Superseded sessions are closed before their surfaces are released |
| Preview `Surface` (from the TextureView's `SurfaceTexture`) | Viewfinder | Session as an output | **Controller**, through the `SurfaceToken.release()` the Viewfinder hands over | After the session that uses it is closed or replaced (doc 02 §3.6) |
| JPEG `ImageReader` | Port, per session | Port's single permanent image listener | Port | With its session. Images still queued are drained and closed first |
| `Image` objects | HAL | Port listener only | Port listener, **straight away** (bytes are copied out) | Never held past the callback |
| Frame `ByteArray`s | Port (copy) | The job that owns that acquisition | The job | When the job finishes, whatever the outcome |
| Decoded bitmaps / tile buffers | Job stages | That job's stages only | The job (`finally` + `recycle()`) | When the stage finishes, whatever the outcome |
| Memory permits | Coordinator admission | — | The job | When the job finishes, whatever the outcome (doc 03 §3.5) |
| `MediaRecorder` + output fd / temp file | Controller `StartRecording` | Port | Controller `StopRecording` | When `RecordingFinalized` is emitted (doc 03 §3.6) |
| MediaStore pending row (photo) | Job commit stage | Job | Job: publish or delete | At the end of commit. Swept on next start (doc 03 §3.4) |
| LiteRT `Interpreter` | `ModelHost` on first lease | One lease holder at a time | `ModelHost` | When evicted while idle (§3) |

Every release path must be **idempotent**: it can run twice (normal path plus a `finally`, or a
timeout racing a completion) without a double-close crash.

## 3. ML interpreters: `ModelHost`

Today every engine owns a `val interpreter` with `numThreads = 4`
([MlEngine.kt](../../app/src/main/kotlin/com/rrrcamera/app/data/datasource/MlEngine.kt)) and a
bare `close()`. A LiteRT `Interpreter` is **not safe for concurrent `run()`**. Closing it during
`run()` is a native use-after-free.

```kotlin
class ModelHost<T : Closeable>(private val scope: CoroutineScope, private val load: () -> T) {
    private val mutex = Mutex()             // single owner: one inference at a time per model
    private var instance: T? = null         // only touched while holding mutex

    suspend fun <R> lease(block: suspend (T) -> R): R = mutex.withLock {
        block(instance ?: load().also { instance = it })
    }

    /** From onTrimMemory. Queues behind any lease in progress (the mutex is FIFO), so it never closes a model in use. */
    fun requestEvict() {
        scope.launch { mutex.withLock { instance?.close(); instance = null } }
    }
}
```

- **Single owner per model, serialised by a mutex.** A pool of two interpreters per model would
  double the memory of a 63 MB model for a rare case (two Portrait jobs at once). The second job waits
  instead. Revisit if benchmarks show real contention.
- **Native threads are budgeted separately from coroutine parallelism.**
  `limitedParallelism(2)` × `numThreads = 4` lets up to 8 native threads compete with the camera
  thread and RenderThread. Per tier: HIGH 4, MID 2, LOW 2 threads per interpreter. Measure on device
  with Perfetto (§6) and adjust the numbers. Don't assume them.
- **Cancellation:** `Interpreter.run()` can't be interrupted. Tiled stages (SuperRes, Denoise) call
  `ensureActive()` between tiles. The lease is released in `finally`, so a cancelled job never leaks it.
- **Trim policy:** `onTrimMemory(TRIM_MEMORY_UI_HIDDEN | TRIM_MEMORY_BACKGROUND)` →
  `requestEvict()` on every model that no *queued* job's recipe needs (the coordinator knows the
  queue). UI visibility is not proof that processing has stopped. Note: from API 34 the
  `RUNNING_*` levels are no longer delivered, so don't rely on them.
- **Load failure** (asset missing, OOM while mapping) disables that stage for the job. The stage
  fallback rule applies (doc 03 §3.3). It must not leave other models half-initialised.

## 4. What is serialised and what runs concurrently

| Domain | Serialised by | Runs concurrently with | Completion event that releases ownership |
|---|---|---|---|
| Session lifecycle (open, reconfigure, close, start/stop recording, abort acquisition) | Controller: **one effect in flight**, chosen by `reconcile()` (doc 02 §3.2) | Processing, encode, commit of earlier jobs | `Opened`, `Closed`, `RecordingFinalized`, `AcquisitionQuiescent` |
| Camera2 calls and engine mutable state | Confinement to `cameraDispatcher` | Nothing else touches that state | — |
| Controls on a live session (zoom, EV, AF/AE lock, torch) | `cameraDispatcher` and the controller's current `gen` | Nothing. A control posted for a stale `gen` is dropped | — |
| Acquisition | Acquisition lease (max 1) | Processing of earlier jobs | `AcquisitionQuiescent(jobId)` |
| Recording finalise (`MediaRecorder.stop()`, publish) | Runs on IO, **awaited by the controller in `Draining`** | Processing of photo jobs | `RecordingFinalized(result)` |
| Pixel processing | `processingDispatcher = Default.limitedParallelism(2)` + memory permits | Other jobs, up to the permits | Job done |
| Inference | `ModelHost` mutex per model | Other models' inference | Lease end |
| JPEG encode, EXIF, MediaStore I/O | `Dispatchers.IO`, per job | Other jobs | Job done |

Rule: **moving a blocking call to another dispatcher doesn't release the controller's ownership.**
The controller stays in `Draining` until the IO work posts its completion event. During that time
it keeps taking events (updating *desired* state), but issues no new effect.

**Main thread:** 16 ms is the **frame (jank) budget**, not the ANR limit (5 s for input dispatch,
roughly 10 s for a broadcast). Main does Compose and state reduction only. A main-thread task over
16 ms drops a frame, and a chain of them gets into ANR territory. Both are tracked (§6).

## 5. `AppContainer` lifecycle

1. **Init order:** camera `HandlerThread` → `DeviceCameraCache.warm()` (the splash waits on this only)
   → repositories → controller → coordinator. `ModelHost`s are constructed but **load nothing**.
   A plain photo never waits on an ML model (doc 01 §1).
2. **Failure isolation:** each subsystem is a `lazy` that returns a usable object or a typed failure.
   If ML fails, only the ML stages are off. If camera warm fails, the open-failed UI shows. Nothing
   is left half-built: a subsystem whose constructor throws is not cached, and its partly created
   resources are closed in that constructor's `catch`.
3. **No production shutdown.** `Application` has no reliable end callback. The container lives as
   long as the process, so "shutdown" in production means only model eviction (§3) and camera close
   on `ON_STOP` (doc 02).
4. **`close()` exists for tests and instrumentation**, in this order: stop admitting jobs →
   await or cancel queued jobs (their `finally` blocks release permits and leases) → controller
   `Close` and await `Closed` → evict all models → `cameraThread.quitSafely()`.

## 6. Production-readiness acceptance matrix

These tests are what "done" means for docs 01–04. JVM tests use `FakeCameraDevice` + virtual time.
Instrumented tests run on the vivo test phone and one LOW-tier device.

| Area | Scenario | Pass condition | Where |
|---|---|---|---|
| Session state | Desired config changes repeatedly during `Opening`, `Draining`, retry backoff and `Interrupted` | No stale session ever becomes `Active`. The final active config equals the latest desired one | JVM, doc 02 §5 |
| Camera ownership | Surface replaced while `Active` | Old surface released only after its session closed. The new surface gets a configured preview | JVM + device |
| Capture cancellation | Timeout halfway through a 6-frame burst | All acquired `Image`s closed, no late frame reaches the next job, `AcquisitionQuiescent` before the shutter is re-enabled | JVM + device, doc 03 §5 |
| Recording | Background while recording, including *during* finalise | A valid clip is published, or a clear failure is shown. Never stuck in `Recording` | Device |
| HDR | No `MANUAL_SENSOR`, or the requested exposure is above the sensor limit | Correct fallback path, achieved EV within limits and logged | JVM + device |
| Memory | Photo + Night + Portrait queued back to back on LOW tier | No OOM, no leaked buffers (LeakCanary + heap dump), permits back to full budget afterwards | Device |
| ML lifecycle | `onTrimMemory` during inference | No close while in use. The next inference works (reloads) | JVM (fake model) + device |
| MediaStore | Inject a failure at each commit stage, photo and video, API 29+ and ≤ 28 | No incomplete public item. Temp files and pending rows cleaned up | Device (API 28 emulator + phone) |
| Image quality | Front/back orientation, tiled Night, SuperRes crop | Correct orientation; seams, ghosting and resolution within doc 03 §5 thresholds | Device + offline scripts |
| Performance | Cold start, lens switch, repeated shots under load | Doc 01 §1 targets met at p50 and p90 per tier | Macrobenchmark |
| Main thread | Every scenario above | No main-thread slice > 16 ms attributable to the app in Perfetto, none > 100 ms at all | Perfetto trace |
