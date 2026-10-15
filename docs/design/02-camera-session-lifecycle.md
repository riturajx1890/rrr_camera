# RRR Camera — Camera session lifecycle

Status: proposal rev 2, 2026-10-15. Covers opening, reconfiguring, pausing and recovering the
Camera2 session. It builds on the work in progress `CameraOpenTracker` and replaces it in the end.
Related: [01-app-architecture.md](01-app-architecture.md), [03-capture-pipeline.md](03-capture-pipeline.md),
[04-ownership-and-concurrency.md](04-ownership-and-concurrency.md) (resource ownership; wins on conflict).

Rev 2 changes, from the design review (finding numbers as in doc 01 §8):
- The controller keeps *desired* and *actual* state apart and re-derives the next step after
  every completion. `Draining` no longer carries a frozen `next` (F2).
- `SessionKey` is replaced by the complete `SessionConfig` plus a `SurfaceToken` resource (F4).
- Draining waits for a finalised recording and for a quiescent acquisition, not for a coroutine
  return (F3, F13).

---

## 1. Requirements

**Functional**
- Open the right physical camera for the current lens + zoom, with the right output
  configuration (photo: preview + JPEG reader; video: record template + encoder surface).
- Reconfigure when, and only when, the `SessionConfig` changes or the preview surface instance
  is replaced.
- Close when the app stops being visible, and reopen on return.
- Never tear down a session while an acquisition or a recording is in progress without first
  finishing or cleanly aborting it, and without waiting for the platform to confirm.
- Recover from: open errors, `onDisconnected` (another app or higher-priority client took the
  camera), the surface being destroyed or replaced, and HAL errors during a session.
- Tell the UI exactly one of: opening / ready / busy / interrupted / failed (with reason and whether
  a retry can help).

**Non-functional**
- Lens flip and zoom-crossing reopen: measured goals in doc 01 §1 (p50 ≤ 600 ms / ≤ 400 ms).
- At most one `open()` per real change. Zero redundant opens at cold start.
- Lifecycle logic unit-testable on the JVM, including races (callbacks reordered or delayed).
- No main-thread blocking on `CameraDevice.close()` / `HandlerThread.join()`.

---

## 2. How it works today

```
Viewfinder LaunchedEffect(lifecycleOwner, surfaceTexture, resumeTrigger, lens, mode,
                          videoQuality, videoFps, stabilization, jpegQuality, activeCameraId)
      │  any key changes → effect restarts
      ▼
CameraViewModel.startCamera()  ── CameraOpenTracker.begin() → gen N, state OPENING
      │ viewModelScope.launch
      ▼
CameraRepositoryImpl.bindPreview() ── sessionGeneration++ ; seeds activeCameraId (!)
      ▼
CameraEngine.open() ── closeInternal() [Main: close device, join HandlerThread]
                      ── openGeneration++ ; new HandlerThread ; openCamera(...)
                      ── onOpened → createCaptureSession → onConfigured → setRepeatingRequest
                      ── resume(CameraOpenInfo)
      ▼
tracker.succeeded(N) / failed(N) → isCameraReady / cameraOpenFailed → black overlay

ON_PAUSE / onDispose → CameraViewModel.pauseCamera() → engine.close(), tracker.invalidate()
ON_RESUME            → resumeTrigger++ → effect re-runs
```

Three generation counters (engine `openGeneration`, repository `sessionGeneration`,
ViewModel `CameraOpenTracker`) each patch a race that comes from the same root cause:
**the camera lifecycle is a side effect of recomposition, not a state machine of its own.**

### Failure modes found

| # | Scenario | What happens | Where |
|---|---|---|---|
| L1 | Settings DataStore emits at cold start with a `jpegQuality` / `videoFps` that differs from the defaults | A second full open right after the first | [Viewfinder.kt:78-93](../../app/src/main/kotlin/com/rrrcamera/app/ui/component/shared/Viewfinder.kt#L78-L93) keys on `jpegQuality` / video params even in Photo mode |
| L2 | App backgrounded while **recording** | `engine.close()` tears down the session under a running `MediaRecorder`. `VideoRecorder` isn't stopped, the file is lost or corrupt, and `VideoViewModel.isRecording` stays `true` | `closeInternal` never touches `videoRecorder`, [CameraEngine.kt:777](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L777) |
| L3 | Tap the gallery thumbnail or flip during a Night/HDR burst | Viewfinder is disposed → `pauseCamera()`, or the lens changes → reopen. The burst's next `captureSingleFrame` fails with "Camera not open" | [CameraScreen.kt:464](../../app/src/main/kotlin/com/rrrcamera/app/ui/screen/CameraScreen.kt#L464), [:479](../../app/src/main/kotlin/com/rrrcamera/app/ui/screen/CameraScreen.kt#L479) |
| L4 | Another app (or a video call) takes the camera while we're previewing | `onDisconnected` only resumes a continuation that has already completed (no-op). The UI stays "ready" on a frozen frame, with no recovery until the next resume | [CameraEngine.kt:207-211](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L207-L211) |
| L5 | `ERROR_CAMERA_IN_USE` at open (e.g. returning from another camera app that hasn't released yet) | FAILED → "tap to retry". A short automatic retry would have worked | — |
| L6 | Every open/close | `closeInternal()` runs on **Main**: `CameraDevice.close()` blocks until the HAL releases, and `HandlerThread.join()` waits for in-flight work (including JPEG decode). That can take hundreds of ms on a lens flip | [CameraEngine.kt:777-806](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L777-L806) |
| L7 | Engine fields (`captureSession`, `previewRequestBuilder`, …) are written on the camera HandlerThread and read from Main setters (`setZoomRatio`, `focusAt`) without synchronisation | Rare torn reads. A setter can race `closeInternal` | `CameraEngine` throughout |
| L8 | Recording start/stop rebuilds the session without checking `openGeneration` | A pause between `close()` and `onConfigured` can write a stale `captureSession` | [CameraEngine.kt:664-718](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L664-L718) |
| L9 | Multi-window: our window loses focus but stays visible | `ON_PAUSE` closes the camera, so the visible preview goes black | Viewfinder observer |

---

## 3. Design: `CameraSessionController`

An app-scoped object (in `AppContainer`) that owns the session lifetime (doc 04 §1). It keeps
two things apart:

- **Desired**: what the inputs say *should* be true right now. Inputs only ever overwrite it.
- **Actual**: what the camera *is* doing: the phase, plus at most one effect in flight.

After **every** event, `reconcile(desired, actual)` picks the next effect, but only if no effect is
in flight. Completions update *actual*. They never carry a pre-computed "next" state.

```
 inputs (facts only)                                 completions (tagged with gen / effect id)
 ┌──────────────────────────────────────────┐        ┌──────────────────────────────────────────┐
 │ visibility: Started | Stopped            │        │ Opened(gen, info) | OpenFailed(gen, err) │
 │ surface: SurfaceToken | Lost             │        │ Reconfigured(gen) | Closed(gen)          │
 │ config: SessionConfig (doc 01 §4.2)      │        │ RecordingFinalized(gen, result)          │
 │ device: Disconnected(gen) | Error(gen,c) │        │ AcquisitionQuiescent(gen, jobId)         │
 │         | CameraAvailable(id)            │        │ RetryTimerFired(token)                   │
 │ activity: AcquireRequested(jobId) |      │        └───────────────────┬──────────────────────┘
 │           AcquireDone(jobId) | RecordReq │                            │
 │ user: Retry                              │                            │
 └────────────────────┬─────────────────────┘                            │
                      ▼                                                  ▼
          reduce(state, event) → state'           (pure; one Channel<Event> consumer)
                      ▼
          reconcile(state') → Effect?             (pure; null if an effect is in flight)
                      ▼  run on cameraDispatcher; its completion is posted back as an event
     Open | Reconfigure | Close | StartRecording | StopRecording | AbortAcquisition | ScheduleRetry
                      ▼
               CameraDevicePort  ──►  StateFlow<SessionState>  →  CameraViewModel → UiState
```

### 3.1 State

```kotlin
data class Desired(
    val visible: Boolean,
    val surface: SurfaceToken?,          // null = Lost
    val config: SessionConfig?,          // null until device facts + intent are known
    val recording: Boolean,              // user wants to record
    val retryRequested: Boolean,
)

sealed interface Phase {
    data object Closed : Phase
    data class Opening(val gen: Int, val config: SessionConfig, val surfaceId: Long) : Phase
    data class Active(val gen: Int, val config: SessionConfig, val surfaceId: Long,
                      val info: SessionInfo, val activity: Activity) : Phase  // Idle | Acquiring(jobId) | Recording
    data class Draining(val gen: Int, val waitingFor: DrainKind) : Phase       // RecordingFinalize | AcquisitionQuiescent
    data class Closing(val gen: Int) : Phase
    data class Interrupted(val reason: Reason) : Phase                         // camera taken by another client
    data class Backoff(val token: Int, val attempts: Int, val reason: Reason) : Phase
    data class Failed(val reason: Reason, val retryable: Boolean) : Phase
}

data class SessionState(val desired: Desired, val phase: Phase, val inFlight: EffectId?)
```

`Draining` doesn't say where it goes next. Where it goes is decided when it ends, from
whatever `desired` is at that moment.

### 3.2 Reconciliation

**Invariant: an asynchronous completion may update the actual state, but it must never override
the latest desired state.**

`reconcile()` runs after every event and does nothing while `inFlight != null`. Otherwise:

| Actual phase | Desired | Effect |
|---|---|---|
| `Closed` / `Interrupted` (camera available) / `Backoff` timer fired | visible ∧ surface ∧ config | `Open(nextGen, config, surface)` |
| `Opening` | — | none (wait for the completion) |
| `Active(Idle)` | config ≠ actual config, or surface id ≠ actual | `Reconfigure` if the camera id is the same and only the outputs changed; else `Close` then `Open`. Reopen for Photo↔Video stays for now (§4) |
| `Active(Idle)` | ¬visible ∨ surface Lost | `Close` |
| `Active(Recording)` | anything except "same config, same surface, visible, recording" | `StopRecording` → phase `Draining(RecordingFinalize)` |
| `Active(Acquiring)` | anything except "same config, same surface, visible" | wait for `AcquireDone` up to 2 s, then `AbortAcquisition` → `Draining(AcquisitionQuiescent)` |
| `Active(Idle)` | recording ∧ config is video | `StartRecording` |
| `Draining` | — | none until the drain completion arrives. Then phase = `Active(Idle)` with the same gen (or `Interrupted` if a `Disconnected(gen)` arrived during the drain), and reconcile again |
| `Failed` | retryRequested | `Open` (and clear the request) |

Rules that matter:

1. **Reconfigure only for a real output change.** Flash, EV, zoom within a lens, `jpegQuality`
   and AF/AE lock are controls. They go through `applyControls(gen, ControlSet)`, which routes
   each one to its correct request path (doc 01 §4.2 table), and never reconfigure. (Fixes L1.)
2. **Conflation falls out of the invariant.** During `Opening`, key changes only update
   `desired`. When `Opened(gen)` arrives, reconcile compares against the *latest* desired: either
   it matches, or one `Reconfigure`/`Close` is issued. Three quick lens crossings = at most two
   opens. The same holds in `Draining`, `Backoff`, `Interrupted`, and for device-recovery callbacks:
   *recording on A → switch to B → switch to C before the stop completes → open C*, never B.
3. **Drain before teardown, waiting for the platform.**
   - Recording: `StopRecording` completes only once the recorder has stopped, the output is
     published or discarded, and the recorder is released (doc 03 §3.6 `RecordingResult`). The
     blocking `MediaRecorder.stop()` runs on IO. The controller **stays in `Draining`** until
     `RecordingFinalized` is posted, and runs no other effect against that session in the meantime.
     (Fixes L2.)
   - Acquisition: the controller owns the acquisition lease (doc 04 §2). After the 2 s grace period,
     `AbortAcquisition` runs the doc 03 §3.2.3 protocol. The drain ends on
     `AcquisitionQuiescent`, not when the job's coroutine is cancelled. (Fixes L3.)
   - The UI disables flip/mode/gallery while `activity != Idle`. Draining is the backstop.
4. **Generations live in one place.** The controller assigns `gen` for each Open/Reconfigure. Every
   port result carries the `gen` it was started for, and the reducer drops anything stale.
   Retry timers carry a `token`, and a timer whose token isn't the current `Backoff.token` is dropped.
   The engine's `openGeneration` stays as a defensive inner guard. The repository's
   `sessionGeneration` and `CameraOpenTracker` go away. `FocusUiState` resets when `Active.gen` changes.
5. **Visibility = `ON_START`/`ON_STOP`, not pause/resume.** Since Android 10, a visible but
   unfocused multi-window app gets `ON_PAUSE`. Use `ON_STOP` to close, and handle
   losing the camera to a higher-priority client through `Disconnected` → `Interrupted`.
   (Fixes L9.)
6. **The surface is an input and a resource** (§3.6).

### 3.3 Error policy

| Camera2 signal | Classification | Action |
|---|---|---|
| `ERROR_CAMERA_IN_USE`, `ERROR_MAX_CAMERAS_IN_USE` at open | retryable | `Backoff` 300 ms, then 1 s. After that, `Interrupted` + register `CameraManager.AvailabilityCallback`, and reconcile on `onCameraAvailable(id)` (fixes L5) |
| `ERROR_CAMERA_DEVICE`, `ERROR_CAMERA_SERVICE` | retryable once | One `Backoff` of 500 ms, then `Failed(retryable = true)` → "tap to retry" |
| `ERROR_CAMERA_DISABLED` (device policy) | not retryable | `Failed(retryable = false)` → "Camera disabled by device policy" |
| `onDisconnected` mid-session | interrupted | If recording: the recorder is finalised first (its output may still be valid), then `Interrupted`, availability callback, reconcile when free and visible (fixes L4) |
| `onConfigureFailed` | retryable once | Retry with `SessionConfig.fallbackLevel + 1` (smaller preview / JPEG size), derived by the config builder. If that also fails, then `Failed` |
| `CameraAccessException` / `IllegalStateException` from a superseded open | stale | Dropped by the gen check. Not an error |
| Permission revoked while running | not retryable | `Failed` + permission rationale (MainActivity re-checks on `ON_START`) |

Every one of these goes through `reduce` → `reconcile`. A retry or recovery callback never opens
directly. It opens whatever `desired` says at that moment, which may be nothing at all (the app is
now stopped). The retry budget resets on every successful `Opened`.

### 3.4 Threading

See doc 04 §4 for the full table of what is serialised. For the controller:

- One **long-lived** camera `HandlerThread`, owned by the container and exposed as
  `cameraDispatcher = handler.asCoroutineDispatcher()`. It is not recreated per open, so there's no `join()`
  on Main. (Fixes L6.)
- **Single event consumer:** one `Channel<Event>` read by one coroutine on `cameraDispatcher`.
  `reduce` and `reconcile` run there. Ordering comes for free, with no mutex.
- **Effects don't block the consumer.** An effect is launched, and its result comes back as an
  event. While it's in flight, the consumer keeps taking inputs (updating `desired`), but
  `reconcile` returns nothing.
- Every engine field is touched only on `cameraDispatcher`. (Fixes L7.) Public setters
  (`setZoom`, `focusAt`) become `applyControls` events, tagged with the current gen.
- `CameraDevice.close()` runs on the camera thread. The UI shows the black "Opening" overlay
  straight away, so a slow HAL close isn't visible as jank.
- Blocking work that isn't a Camera2 call (`MediaRecorder.stop()`, the MediaStore publish) runs on IO
  *inside* the effect. The effect's completion event is what moves the controller on.

### 3.5 UI contract

```kotlin
sealed interface CameraUiStatus {
    data object Starting : CameraUiStatus                 // black overlay, no text
    data object Ready : CameraUiStatus
    data class Busy(val what: BusyKind) : CameraUiStatus  // Acquiring/Recording/Draining: disable flip, mode bar, gallery
    data class Interrupted(val message: String) : CameraUiStatus  // "Camera in use by another app" — auto-recovers
    data class Failed(val message: String, val canRetry: Boolean) : CameraUiStatus
}
```

`CameraViewModel` maps `SessionState` → `CameraUiStatus`. It's a pure function, and tested.
"Recording" in the UI comes from `Phase.Active(Recording)` and nothing else. Once the phase leaves
`Recording` (finalised, failed or interrupted), the UI can't stay stuck in Recording.

### 3.6 The surface as a resource

- Viewfinder wraps each `SurfaceTexture` it gets in a `SurfaceToken(id, surface, size, release)`
  and reports it. On `onSurfaceTextureDestroyed`, it reports `Lost` and returns **`false`**: the
  TextureView doesn't release the texture. The controller does that, by calling `token.release()`
  once the session that used it has closed (`Closed` / `Reconfigured` completion).
- A new token while `Active` (same size or not) → `desired.surface.id ≠ actual.surfaceId` →
  `Reconfigure` with the new output on the open device. If the size changed, the config builder
  may pick a different `previewSize`, so `SessionConfig` changes too, and that goes through the same path.
- Navigating to the gallery destroys the TextureView → `Lost` → drain, then close, through the same
  path as backgrounding.

---

## 4. Trade-offs

| Decision | Chosen | Alternative | Why |
|---|---|---|---|
| Who owns lifecycle | App-scoped controller | Keep it in Compose and add keys/guards | The guards are already in three layers and still miss L2–L5. A state machine makes the cases explicit and testable |
| How transitions are chosen | Desired/actual split, `reconcile()` after every event | Transitions that carry a `next` state | A stored `next` goes stale while the effect runs (review F2). Reconciliation always acts on the latest facts, and conflation needs no special case |
| Close trigger | `ON_STOP` | `ON_PAUSE` (Camera2Basic style) | Correct in multi-window and in the picture-in-picture-like OEM overlays. The cost: we hold the camera a little longer while a dialog-style activity covers us. Disconnect handling covers contention |
| Reducer + effects | Hand-rolled sealed classes | MVI library / Orbit / Mobius | Around 250 lines and no dependency, and it matches the existing `FocusUiState` / `CameraOpenTracker` style |
| Draining an acquisition | Wait ≤ 2 s, then abort, then wait for quiescence | Always abort immediately | Most bursts finish in under 2 s, and losing a Night shot because of a stray thumbnail tap is worse than a short delay. The UI also disables those buttons, so this is a backstop |
| Auto-retry | Bounded (≤ 2 fast + availability callback) | Unbounded backoff | Unbounded retries fight the system camera arbiter and drain battery. The availability callback is the signal the platform provides for this |
| Surface release | Controller releases after its session closes | TextureView releases on destroy (`return true`) | Releasing a surface while a session still targets it gives HAL errors on some devices. Handing over ownership makes the order explicit |
| Reconfigure vs reopen for Photo↔Video | Keep reopen (today's behaviour) for now | Same device, new session only (`createCaptureSession` without `close()`) | Session-only switching saves ~150–250 ms but needs per-config surface management. Surface replacement (§3.6) already uses `Reconfigure`, so this is the natural second step |

---

## 5. Testing

- **Reducer + reconcile table tests** (JVM): every row of §3.2 and §3.3 as `given state + event → expected
  state + effect`. Port the cases in `CameraOpenTrackerTest` (stale success, stale failure,
  invalidate) first, so nothing already fixed regresses.
- **Reconciliation property test** (JVM): random sequences of inputs, with completions delayed and
  reordered by `FakeCameraDevice`. After the sequence and once everything is quiescent:
  `phase` matches `desired` (Active with the latest config + surface, or Closed). At no point did
  an `Opened` for a config other than the desired one at that time lead to an `Active` that stayed.
- **Named race cases** (JVM, virtual time):
  1. Three config changes during one open → exactly two `open` calls, ending on the third config.
  2. Recording on A → switch to B → switch to C → `RecordingFinalized` → open C (never B).
  3. Recording → `Stopped` during finalise → `Started` before it finishes → after finalise, reopen; no close/open churn.
  4. `Backoff` timer fires after `Stopped` → nothing opens.
  5. `CameraAvailable` while `Stopped` → nothing opens. On `Started` → one open.
  6. Surface replaced while `Active` → one `Reconfigure` with the new surface. The old token is released only after `Reconfigured`.
  7. Acquisition timeout during drain → no `Close` before `AcquisitionQuiescent`.
- **Device checks** (manual, vivo test phone, back + front):
  1. Cold start → logcat shows exactly one `open(`.
  2. Start recording → home button → return: the clip is in the gallery and the UI isn't stuck on "recording".
     Repeat with the home button pressed *right after* tapping stop (backgrounding during finalise).
  3. Night burst → tap the gallery thumbnail: it's disabled. Force it via adb `am start` of another camera app: the burst
     aborts cleanly, no stray `RRR_NIGHT_*` files, and the preview recovers when we return.
  4. Open the stock camera app in split screen → our preview shows "Camera in use by another app" → close it
     → our preview recovers without a tap.
  5. Flip 10× quickly → no crash, ends on the last chosen lens.
  6. Resize in multi-window (new surface size) → preview reconfigures with correct framing, no black frame left behind.

---

## 6. Migration (incremental, each step reverts alone)

1. Long-lived camera thread + dispatcher. Move `closeInternal` off Main (L6, L7).
2. Stop and finalise the recorder in `close()`, awaited before the device closes. Add `onDisconnected` →
   event plumbing (L2, L4). A small fix that's worth shipping before the refactor.
3. Disable flip/mode/gallery while `isCapturing || isRecording` (L3). Also a small fix that can ship first.
4. Introduce `SessionConfig` + `SurfaceToken`, and key Viewfinder's effect on them alone (L1).
5. Extract `reduce` + `reconcile` (absorbing `CameraOpenTracker` + its tests), run them inside the ViewModel first.
6. Move it to the app-scoped controller with the `CameraDevicePort` effect runner. Viewfinder only reports
   surface tokens. Delete `resumeTrigger`, `sessionGeneration` and the tracker.
7. Error policy + availability callback (L5).
8. `ON_STOP`-based visibility (L9).

---

## 7. Revisit as the app grows

- **Concurrent streams** (live scene detection, histogram, focus peaking for Pro): needs a
  third YUV `ImageReader` stream → `SessionConfig` gains a stream set, and the hardware level
  (`INFO_SUPPORTED_HARDWARE_LEVEL`, LEGACY/LIMITED) decides which combinations are allowed.
- **Logical multi-camera** devices: open the logical id and let `CONTROL_ZOOM_RATIO` switch
  physical lenses in the HAL, with no reopen on crossings. Where the device supports it, this removes most
  zoom-crossing reopens. `LensDetector` exists because many OEMs hide lenses, so keep
  both paths.
- **Session-only reconfigure** for Photo↔Video (see trade-offs).
- **Extensions API** (`CameraExtensionSession`: Night/HDR/Bokeh by the OEM): a different
  session type. `SessionConfig.template` is where it would plug in.
