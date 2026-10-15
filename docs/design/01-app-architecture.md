# RRR Camera — App architecture

Status: proposal rev 2, 2026-10-15. Covers how the app is split into layers and where those
boundaries should move. The camera session lifecycle and the capture pipeline have their own
docs: [02-camera-session-lifecycle.md](02-camera-session-lifecycle.md),
[03-capture-pipeline.md](03-capture-pipeline.md). Resource ownership across all three is in
[04-ownership-and-concurrency.md](04-ownership-and-concurrency.md). §8 maps the design review's
findings to the changes.

---

## 1. Requirements

**Functional**
- Live preview, with lens switching (front/back, plus zoom-driven physical-lens crossings).
- Photo, Portrait, Night and Video modes. Pro mode is planned (the ModeBar already shows it, disabled).
- Per-shot processing: LUT filters, HDR fusion, night merge + ML denoise, portrait bokeh,
  super-resolution, scene suggestion.
- Persisted settings (DataStore) and an in-app gallery (MediaStore, `RRR_` prefix).

**Non-functional: performance goals (measured, not promised)**

These depend on the HAL, thermal state, storage speed and the stream configs the device
supports. Report each one as p50 and p90, per tier, from Macrobenchmark plus trace markers
on the vivo test phone (HIGH), one MID and one LOW device. A miss is a bug to look into, not
a spec violation.

| Goal | Start marker | End marker | p50 target |
|---|---|---|---|
| Cold start to preview | `Application.onCreate` | First `onCaptureCompleted` of the repeating request after `Opened` | ≤ 500 ms after the splash ends |
| Lens flip | Flip tap | First preview frame on the new camera | ≤ 600 ms |
| Zoom-crossing reopen | Crossing detected | First preview frame on the new camera | ≤ 400 ms |
| Shutter to acquired | Shutter tap | `AcquisitionQuiescent` (doc 03) | No target yet. Baseline first (it's mostly HAL still latency) |
| Shutter to next shutter | Shutter tap | Shutter enabled again | Plain ≤ 300 ms |
| Shutter to saved | Shutter tap | MediaStore row published | Plain ≤ 600 ms (MID) |

- Becoming usable for a plain photo must **not** wait on ML model loading. Models load on first
  lease ([04 §5](04-ownership-and-concurrency.md)). Warming device metadata (`DeviceCameraCache`)
  is measured as its own span, so it isn't confused with camera-open time.
- **Main thread:** 16 ms is the jank (frame) budget. ANRs start much later (5 s input
  dispatch), but long stalls stacking up get there. Both are tracked ([04 §4](04-ownership-and-concurrency.md)).
- Works on LOW / MID / HIGH tier devices (`DeviceCapability`). ML stages are tier-gated.

**Non-functional: robustness.** "Survives process death" splits into four separate guarantees:

| Guarantee | Strength |
|---|---|
| The camera session recovers after backgrounding, Activity recreation, process recreation, and another app taking the camera | **Required** (doc 02) |
| Photos and videos that are already committed are never lost or corrupted | **Required** |
| Incomplete output (pending MediaStore rows, temp files) is never visible as finished media, and is swept on the next start | **Required** (doc 03 §3.4, §3.6) |
| An in-progress capture or processing job (a Night merge, say) finishes even if the process dies | **Best effort only.** Jobs are in memory. If the product needs this, the design has to change (a foreground service plus inputs persisted to disk; see doc 03 trade-offs) |

**Constraints**
- One developer, a single Gradle module, Kotlin 2.2 + Compose. Raw Camera2 (CameraX was
  removed on purpose: OEM lens access and manual control).
- Portrait-locked activity (`AndroidManifest.xml`), minSdk 24, targetSdk 36.
- Dependencies are pinned for compatibility reasons (Coil 3.3, LiteRT 1.4.2; see
  `gradle/libs.versions.toml`).

---

## 2. Current architecture (as built)

```
 MainActivity  (manual DI: `by lazy` fields — Activity-scoped)
   │  builds engine, repos, ML engines, use cases, 5 ViewModel factories
   ▼
 RRRNavHost ── CameraScreen (718 lines) ── Viewfinder (TextureView, gestures,
   │             │                           lifecycle observer, LaunchedEffect
   │             │                           that OPENS THE CAMERA)
   │             ▼
   │   CameraViewModel (405 lines)  VideoViewModel  FilterViewModel  SettingsViewModel
   │     │ capture ×4 modes, focus,    │ record +        │ selection      │
   │     │ open state, settings sync,  │ ticker          │                │
   │     │ scene suggestion            │                 │                │
   │     ▼                             ▼                 ▼                ▼
   │   domain/usecase/*  (CapturePhoto, Hdr, AutoHdr, Night, Portrait, DetectScene,
   │                      RecordVideo, SwitchLens, ApplyFilter [no-op])
   │     │
   │     ▼
   │   CameraRepository ──────────────► CameraEngine (Camera2, 807 lines)
   │     (config StateFlow,               owns device, session, ImageReader,
   │      zoom/lens planning)             HandlerThread, VideoRecorder
   │   GalleryRepository (MediaStore)   SettingsRepository (DataStore)
   │
   └── camera/* pure processing (HdrMerge, NightMerge, BokehBlur, FilterRenderer, …)
       ml/*     LiteRT models (Segmentation, Depth, SceneClassifier, Denoiser, SuperRes)
```

**What works well, keep it**
- Pure, JVM-testable cores: `ZoomMath`, `computePreviewTransform`, `FocusUiState`,
  `CameraOpenTracker`, `*Pixels` functions in the processing objects. That's the right pattern.
- Generation counters in `CameraEngine` against superseded HAL callbacks.
- Tier-gating of ML stages via nullable collaborators.
- Lazy model loading, so the ~63 MB MiDaS model is only mapped when Portrait is used.

---

## 3. Problems with the current boundaries

| # | Problem | Evidence | Consequence |
|---|---|---|---|
| A1 | **The UI owns the camera lifecycle.** A Compose `LaunchedEffect` keyed on ten config fields decides when to reopen the camera | [Viewfinder.kt:78-93](../../app/src/main/kotlin/com/rrrcamera/app/ui/component/shared/Viewfinder.kt#L78-L93) | Reopens happen for non-session changes (e.g. `jpegQuality`), races need generation hacks in three layers, and lifecycle can't be unit-tested. Full redesign in doc 02 |
| A2 | **The object graph is Activity-scoped, but ViewModels outlive the Activity.** | [MainActivity.kt:67-104](../../app/src/main/kotlin/com/rrrcamera/app/MainActivity.kt#L67-L104) | Any recreation (dark-mode toggle, locale, multi-window resize; the portrait lock doesn't stop these) builds a second graph. The retained ViewModels keep the old engine, and anything new that touches the Activity's lazies gets a different engine. ML interpreters are never closed |
| A3 | **`CameraConfig` mixes three kinds of state:** what the user wants (lens, mode, zoom, flash), what the open session reports (sensorOrientation, preview buffer size, exposure range), and device facts (availableZoomRatios) | [CameraConfig.kt](../../app/src/main/kotlin/com/rrrcamera/app/data/model/CameraConfig.kt) | Writing session results back into the same flow that triggers reopens is what caused the restart loop documented at [CameraEngine.kt:93-106](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L93-L106) |
| A4 | **Settings sync runs both ways through the ViewModel.** DataStore → `CameraViewModel.init` → repository, and UI → both repository and DataStore | [CameraViewModel.kt:74-83](../../app/src/main/kotlin/com/rrrcamera/app/viewmodel/CameraViewModel.kt#L74-L83), `setVideoQuality` etc. | Two sources of truth. At cold start, the first DataStore emission changes `jpegQuality` / `videoFps`, which re-keys the Viewfinder effect and causes a second open |
| A5 | **`CameraViewModel` does too much:** open state, focus, four capture paths, timer, scene detection, settings sync | 405 lines | Hard to test, and every new mode adds another `captureXxxPhoto()` copy |
| A6 | **The "domain" layer isn't pure:** use cases call into `Bitmap`, MediaStore URIs and processing objects. `CameraRepository` exposes `SurfaceTexture` | `domain/usecase/*`, [CameraRepository.kt:15](../../app/src/main/kotlin/com/rrrcamera/app/data/repository/CameraRepository.kt#L15) | The labels suggest Clean Architecture, but nothing is enforced. That's fine for one developer, but the naming misleads |
| A7 | **Failures only go to logcat.** Capture, record and scene failures: `onFailure { Log.e(...) }` | CameraViewModel, VideoViewModel | The user taps the shutter and nothing happens |
| A8 | **Recording state lives in `VideoViewModel`, but the session lives in `CameraEngine`.** Nothing stops a pause, gallery navigation or flip from tearing the session down mid-recording or mid-burst | [CameraScreen.kt:464](../../app/src/main/kotlin/com/rrrcamera/app/ui/screen/CameraScreen.kt#L464) (gallery is clickable while capturing), [CameraScreen.kt:479](../../app/src/main/kotlin/com/rrrcamera/app/ui/screen/CameraScreen.kt#L479) (flip only checks `isRecording`) | Lost recordings and failed bursts. Detail in doc 02 |
| A9 | **`CameraEngine` has no interface,** so repositories and ViewModels can't be tested without a device | — | Only pure helpers have tests |

---

## 4. Target architecture

Pragmatic layering for a one-person app. No new modules and no Hilt yet (see trade-offs).

```
┌──────────────────────────── UI (Compose) ────────────────────────────┐
│ CameraScreen  ── renders CameraUiState, sends intents                │
│ Viewfinder    ── provides/withdraws a Surface; forwards gestures      │
│               (does NOT decide when to open the camera)              │
└───────────────▲───────────────────────────────┬──────────────────────┘
                │ StateFlow<UiState>, UiEvent    │ intents
┌───────────────┴───────────── ViewModels ──────▼──────────────────────┐
│ CameraViewModel  — thin: maps controller state → UiState,            │
│                    holds FocusUiState, routes shutter to CaptureCoord│
│ VideoViewModel   — recording UI (ticker) over controller.recording   │
│ Gallery/Settings/Filter VMs — unchanged                              │
└───────────────▲───────────────────────────────┬──────────────────────┘
                │                                │
┌───────────────┴──────── App-scoped services (AppContainer) ──────────┐
│ CameraSessionController  — owns lifecycle state machine (doc 02)     │
│ CaptureCoordinator       — capture queue + processing recipes (doc 03)│
│ SettingsRepository       — single source of truth for persisted prefs │
│ GalleryRepository        — MediaStore I/O                            │
└───────────────▲───────────────────────────────┬──────────────────────┘
                │                                │
┌───────────────┴──────────── Device / compute ─▼──────────────────────┐
│ CameraDevicePort (interface) ◄── Camera2Engine (today's CameraEngine)│
│ processing/* (pure)   ml/* (LiteRT, lazily loaded, closed on trim)   │
└──────────────────────────────────────────────────────────────────────┘
```

### 4.1 Composition root: `AppContainer`

Move every `by lazy` from `MainActivity` into an `AppContainer` owned by `RRRCameraApplication`.
ViewModel factories read from `(application as RRRCameraApplication).container`.

- One engine, one set of ML interpreters per process, whatever happens to the Activity.
- An app-scoped container is **not** a pile of unmanaged resources. It has an explicit lifecycle:
  init order, failure isolation per subsystem, and a test-only `close()` in a fixed order. It owns
  the long-lived camera thread. See [04 §5](04-ownership-and-concurrency.md).
- Each ML interpreter sits behind a `ModelHost` (single owner, mutex, lease). `onTrimMemory`
  asks for eviction, and the actual close waits for any inference in progress. The trim signal
  says the UI is hidden, not that processing has stopped. See [04 §3](04-ownership-and-concurrency.md).
- `DeviceCameraCache.warm()` moves into the container's init. The splash still waits on it, and
  only on it. No model loads at startup.

### 4.2 Split `CameraConfig`

```kotlin
// What the user asked for — written by intents and settings. The ONLY input to reopen decisions.
data class CameraIntent(lens, mode, zoomRatio, flashMode, exposureCompensation,
                        videoQuality, videoFps, stabilizationEnabled, jpegQuality)

// Derived, never written by UI: the COMPLETE output configuration of the session.
// Computed from CameraIntent + device stream configs + the current surface size.
data class SessionConfig(
    val cameraId: String,
    val template: Template,                    // PREVIEW_PHOTO | RECORD
    val previewSize: Size,                     // chosen for the surface's aspect + size
    val stillOutput: StillOutput?,             // format (JPEG), size; later RAW/YUV
    val videoOutput: VideoOutput?,             // size, fps range, codec profile, stabilisation mode
    val fallbackLevel: Int = 0,                // 0 = preferred sizes; >0 after onConfigureFailed (doc 02 §3.3)
)

// The surface INSTANCE is a resource, not part of the value. A new token (same size or not)
// forces the session to be rebuilt with the new output, even if SessionConfig is equal.
class SurfaceToken(val id: Long, val surface: Surface, val size: Size, val release: () -> Unit)

// Reported by the open session — read-only to everyone above the controller.
data class SessionInfo(cameraId, sensorOrientation, isFront, previewSize,
                       exposureRange, exposureStep, zoomRange, availableZoomRatios,
                       capabilities /* MANUAL_SENSOR, READ_SENSOR_SETTINGS, PER_FRAME_CONTROL, … */)
```

A reconfigure happens when, and only when, `SessionConfig` changes **or** the `SurfaceToken` is
replaced (doc 02 §3.6). Everything else is a **control**, and each control goes through the
request path where Camera2 actually applies it, without reopening:

| Control | Request path | Notes |
|---|---|---|
| Zoom (same lens), EV, AF/AE lock, AF region, manual focus | Repeating request | Also copied onto every still request (stills don't inherit repeating state) |
| Torch | Repeating request, `FLASH_MODE_TORCH` | |
| Flash ON / AUTO for a still | Repeating request: `AE_MODE_ON(_AUTO)_FLASH` so preview metering knows about it. Still: **AE precapture sequence** (`CONTROL_AE_PRECAPTURE_TRIGGER`, wait for `AE_STATE` to leave `PRECAPTURE`), then the still | Today's code sets `FLASH_MODE_SINGLE` on the still with no precapture ([IspTuning.kt](../../app/src/main/kotlin/com/rrrcamera/app/camera/IspTuning.kt)). Verify exposure on device |
| `jpegQuality`, `JPEG_ORIENTATION`, JPEG thumbnail | **Still request only** | Never on the repeating request |
| Video quality / fps / stabilisation | Changes `SessionConfig` → reconfigure | |

So the port's API is `applyControls(ControlSet)`, and the port does the routing. There is no
generic "apply anything to the repeating request". This removes problems A1, A3 and A4 at the source.

### 4.3 Settings: one direction

`SettingsRepository` (DataStore) becomes the source of truth for persisted prefs. The
controller *collects* it directly. ViewModels only *write* to `SettingsRepository`, never to the
camera as well. The live session gets the change one emission later (a few ms), which is not
visible. That's an acceptable cost for having only one path.

### 4.4 Slim `CameraViewModel`

- Lifecycle and open state → `CameraSessionController` (doc 02).
- The four capture functions → one `onShutter()` that hands a `CaptureRecipe` to
  `CaptureCoordinator` (doc 03). Mode-specific parameters (bokeh, frame count, filter) go into
  the recipe.
- Keep the `FocusUiState` reducer pattern and use it for the other state too.
- **Durable job state, separate from transient effects** (fixes A7). Jobs outlive the screen
  (doc 03), so a failure can happen when nobody is collecting a `SharedFlow`, and a no-replay
  event would be lost. So:
  - `CaptureCoordinator.jobs: StateFlow<List<CaptureJobStatus>>`, where each entry is
    `Acquiring | Processing(stage) | Saved(uri, thumb) | Failed(reason, acked = false)`. Finished
    entries stay until the UI acknowledges them (failures) or they age out (successes, the last 5).
  - When the camera screen comes back, it renders the thumbnail spinner, the last saved
    thumbnail and any unacknowledged failure from that state, wherever the job finished.
  - A `SharedFlow<UiEvent>` remains only for effects that don't matter if missed (a "Saved" toast,
    haptics). A failure message is *derived* from an unacknowledged `Failed` entry. It is never
    only an event.

### 4.5 Seam for tests: `CameraDevicePort`

Extract an interface for what the controller needs from Camera2: `open(config, surface, gen)`,
`reconfigure(config, surface, gen)`, `close(gen)`, `applyControls(gen, ControlSet)`,
`acquire(jobId, gen, plan): AcquisitionHandle` (with `abort()` and a `quiescent` signal, doc 03 §3.2.3),
`startRecording(gen, output)`, `stopRecording(gen): RecordingResult`, plus a flow of
device events. Every call and every result carries `gen`. `Camera2Engine` implements it, and
`FakeCameraDevice` is used in JVM tests. The fake can hold back, reorder, duplicate and delay
callbacks, which is how the race tests in doc 02 §5 and doc 03 §5 get written. This lets the
controller and coordinator be tested (fixing A9) without Robolectric.

### 4.6 Threading model (made explicit)

| Work | Where | Today |
|---|---|---|
| Compose, state reduction | Main | ✓ |
| Camera2 calls + callbacks, engine mutable state | One long-lived `HandlerThread` ("camera"), exposed as a coroutine dispatcher | Partly. Setters run on Main and callbacks run on a HandlerThread that is recreated for every open. Fields aren't synchronised |
| JPEG decode/encode, MediaStore, file copy | `Dispatchers.IO` | Partly. JPEG decode runs on the camera thread, and the video file copy runs on Main (doc 03) |
| Pixel processing, ML inference | `Dispatchers.Default.limitedParallelism(2)` + memory permits. Inference also goes through the per-model `ModelHost` mutex, and each interpreter's native thread count is set per tier | Partly. `NightMerge.merge`, `BokehBlur.apply` and `SkinToneCorrection` run on Main (doc 03). Every interpreter uses 4 native threads |

The dispatcher assignment says *where* code runs, not *in what order*. What is serialised,
what may overlap, and which completion event hands ownership back is in
[04 §4](04-ownership-and-concurrency.md). The key rule: moving a blocking call (such as
`MediaRecorder.stop()`) to IO doesn't let the controller move on until that call's completion
event arrives.

---

## 5. Trade-offs

| Decision | Chosen | Alternative | Why |
|---|---|---|---|
| DI | Manual `AppContainer` | Hilt / Koin | ~15 objects, one developer. Hilt adds kapt/KSP build time and a learning curve for little gain at this size. Revisit when there are 2+ modules or more people |
| Modules | Stay single-module | `:core:camera`, `:core:processing`, `:feature:*` | Build times are fine. Splitting now costs more than it saves. Do the package boundaries (4.5) first, so a later split is mechanical |
| Domain purity | Rename "domain" to "capture" / "processing" and stop pretending | Make domain Android-free (own image type) | An own image type means copying 16 MP buffers or wrapping Bitmap for no user benefit |
| Settings flow | One direction, controller collects | Keep the dual write for "instant" response | The extra latency isn't visible, and the dual write is causing real double-opens |
| Error UX | Snackbar derived from durable job state | Snackbar from a bare event stream; full error screens | Events are lost when jobs outlive the screen. Only open failure needs a blocking UI, and doc 02 already has that |
| Shared resources | Explicit ownership table + leases (doc 04) | "App-scoped" as the only rule | App scope says how long something lives, not who may close it. The three lifetimes (session, job, model) end on their own and need hand-off rules |

---

## 6. Migration order (each step ships alone)

The order follows the review: safety fixes first, then the contracts that later steps rely on.

1. **Immediate camera and recording safety** (small fixes, minimal structural change): blocking
   work off Main (doc 03 §6 step 1), stop and finalise the recorder before the session closes
   (doc 02 §6 step 2), disable conflicting UI during acquisition and recording, capture timeout
   *with* the abort and drain protocol (doc 03 §3.2.3).
2. `AppContainer` in Application, with the lifecycle from 04 §5 and `ModelHost` around each
   interpreter (04 §3). *Test:* rotate dark mode with the camera open → still one engine (log the
   engine identity hash). Trim during a Portrait inference → no crash.
3. **One authoritative session model:** split `CameraConfig` into `CameraIntent` /
   `SessionConfig` / `SessionInfo` plus `SurfaceToken`. Settings one-direction (A4).
   *Test:* cold start logs exactly one `open(...)`.
4. `CameraDevicePort` interface + a fake that can reorder callbacks (A9).
5. Doc 02 controller with the reconciliation rule, which replaces the Viewfinder effect and
   `CameraOpenTracker`.
6. Race-safe acquisition (job ids, gens, per-frame matching, quiescence; doc 03 §3.2.3).
7. Capture algorithms and platform behaviour: the two HDR paths, video publication per API level,
   EXIF on both paths (doc 03).
8. Resource-aware processing: memory admission, tiled Night after it's validated (doc 03).
9. Durable job state for the UI (§4.4), and the full acceptance matrix (04 §6).

---

## 7. Revisit as the app grows

- **Pro mode** will add manual ISO/shutter/WB. That needs `CameraIntent` to carry a manual-exposure
  block, and `SessionInfo` to report `MANUAL_SENSOR` capability and ranges.
- **More developers or a second app target** (the sibling Flutter app): split
  `:core:camera` + `:core:processing` as modules, and consider Hilt.
- **Billing** (`FilterViewModel` has a hard-coded `isPremiumUser = true`): add an
  `EntitlementRepository`. Don't put billing state into a ViewModel.
- **Gallery growth**: `queryRecentMedia(300)` is fine until people keep thousands of `RRR_`
  shots. Then move to Paging 3.

---

## 8. Design review (rev 2) — where each finding is addressed

| # | Finding | Sev. | Addressed in |
|---|---|---|---|
| 1 | Resource ownership across the three docs is undefined | Critical | New doc 04 §1–2 |
| 2 | Lifecycle controller can run a stale transition (frozen `Draining.next`) | Critical | 02 §3.1–3.2: desired/actual split, `reconcile()` after every completion |
| 3 | Capture timeout doesn't cancel a Camera2 operation | Critical | 03 §3.2.3: acquisition protocol (job id, gen, per-frame matching, abort, quiescence) |
| 4 | `SessionKey` is incomplete; controls routed too broadly | Critical | 01 §4.2: `SessionConfig` + `SurfaceToken` + control-path table. 02 §3.6 |
| 5 | HDR burst vs AE convergence not reconciled | Critical | 03 §3.2.2: two separate algorithms, clamping, staleness |
| 6 | Video publication leaves API 26–28 unspecified | Critical | 03 §3.6: API 29+ pending row; API 24–28 hidden temp + move. Also covers photos (03 §3.4) |
| 7 | App-scoped ML engines not synchronised with jobs | Critical | 04 §3 `ModelHost` |
| 8 | Night memory budget incomplete | High | 03 §3.3: whole-process budget model, per-recipe estimates, measurement |
| 9 | Queue capacity is not a memory limit | High | 03 §3.5: weighted memory permits |
| 10 | Tiled Night needs a quality and fallback contract | High | 03 §3.3: tile rules, merge rejection, validation |
| 11 | SuperRes gate is a heuristic | High | 03 §3.3: configurable gate, off by default until benchmarked |
| 12 | Passthrough orientation and EXIF write path unverified | High | 03 §3.2.4, §3.4 |
| 13 | Draining and recording finalise must be atomic | High | 02 §3.2 rule 3, 03 §3.6 `RecordingResult` |
| 14 | Dispatchers don't define ordering; 16 ms is not the ANR limit | High | 04 §4, 01 §1, §4.6 |
| 15 | Process-death requirement vs losing in-memory jobs | High | 01 §1 robustness table |
| 16 | `AppContainer` shutdown policy | High | 04 §5 |
| 17 | Performance targets need measurement boundaries | Medium | 01 §1 goals table |
| 18 | One-off UI events lost when jobs outlive the screen | Medium | 01 §4.4 durable job state |
