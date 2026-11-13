# Plan: design-review fixes (docs 01–04 + the code behind them)

Started 2026-10-15. Follows [WORKING_WITH_CLAUDE.md](WORKING_WITH_CLAUDE.md). Source: the external
design review of docs 01–03 (18 findings), plus a read-only check of today's code against each one.

Status: **Phase 0 done. Phase 1 coded and committed; 113 unit tests pass and lint is clean of
errors. No Phase 1 box is ticked until the device checklist below passes** (none of it has run on
a phone yet). Phases 2–5 are not started (each needs the previous gate).

---

## Step 1 — 5W + H

| | |
|---|---|
| **What** | The review found 18 gaps in the design docs. Checking the code showed most of them are also real bugs today: a shared ML interpreter used from two coroutines, no capture timeout, recordings lost on backgrounding, heavy work on Main, intermediate frames in the public gallery, super-res lowering resolution, and photo saving broken on API 24–28 |
| **Why** | Lost or corrupt photos/videos, stuck shutter, ANRs, native crashes |
| **Where** | `camera/CameraEngine`, `camera/VideoRecorder`, `ml/*`, `domain/usecase/Capture*`, `data/repository/*`, `viewmodel/*`, `ui/screen/CameraScreen`, `ui/component/shared/Viewfinder`, `docs/design/03` |
| **When** | Now. Phase 1 before any redesign work |
| **Who** | All users. Owner signs off each phase after its device checks |
| **How (done)** | Each phase's exit gate below is met, with unit tests for the logic and the device checklist for anything that needs the real HAL |

## Step 2 — Evidence (read-only)

Each finding against today's code. "Design" = only a doc problem; "Code" = also a bug today.

| # | Finding | Status in code (before this plan) | Fixed in |
|---|---|---|---|
| F1 | Resource ownership undefined | Code: Activity-scoped graph, jobs on `viewModelScope`, interpreters never closed | P1 (models), P2 (container) |
| F2 | Stale transition during Draining | Design only (no state machine yet) | P3 |
| F3 | Timeout ≠ Camera2 cancellation | Code: no timeout at all; `captureSingleFrame` can wait forever; ImageReader listener swapped per shot | P1 (per-frame), P4 (bursts) |
| F4 | `SessionKey` incomplete | Code: reopen on `jpegQuality`; TextureView frees the surface while the session may still use it | P1 (keys, surface), P2 (`SessionConfig`) |
| F5 | HDR burst vs AE convergence | Code: ±4 index steps (not EV), fixed 400 ms, one-sided clamping near the EV limit | P1 (EV steps, symmetric), P4 (two algorithms) |
| F6 | Video publication API 26–28 | Code: API ≤ 28 copies straight into public DCIM; orphan pending row on API 29+ failure | P1 |
| F7 | ML engines not synchronised | Code: **live race** — scene detection and the next Portrait shot share one `SegmentationEngine` interpreter | P1 |
| F8 | Night memory budget | Code: N full-res bitmaps decoded at once, then N `IntArray`s | P1 (streamed decode), P5 (tiled + budget) |
| F9 | Queue ≠ memory limit | Code: no queue, but full-res scene-detect decode overlaps the next shot | P1 (proxy decode), P5 (permits) |
| F10 | Tiled Night quality contract | Design only | P5 |
| F11 | SuperRes gate heuristic | Code: output is 1600×1200 at any digital zoom > 1.05× (lower than the crop) | P1 (gate ≥ 2.5×), P5 (benchmark) |
| F12 | Passthrough orientation / EXIF | Code: orientation correct; all HAL EXIF dropped | P4 |
| F13 | Draining + recording finalise | Code: `close()` never stops `MediaRecorder`; UI stuck in Recording | P1 |
| F14 | Dispatchers ≠ ordering | Code: close + `join()` on Main, setters race the camera thread, NightMerge/Bokeh/video copy on Main | P1 |
| F15 | Process death vs in-memory jobs | Code: orphan bracket/burst rows left in the gallery, never swept | P1 |
| F16 | AppContainer shutdown policy | Code: no container | P2 |
| F17 | Perf targets need boundaries | Design only (doc 01 §1 already fixed) | P5 |
| F18 | One-off UI events lost | Code: failures only logged; the user sees nothing | P1 (durable error state) |
| X1 | *(not in review)* Photo save on API 24–28 | Code: `RELATIVE_PATH` (API 29 column) always set; `WRITE_EXTERNAL_STORAGE` never requested | P1 |
| X2 | *(not in review)* Mode bar / gallery active mid-burst or mid-recording | Code | P1 |
| X3 | *(not in review)* Doc 03 never updated to rev 2; docs 01/02/04 cite sections that don't exist | Docs | P0 |

## Step 3 — Plan

### Phase 0 — Docs agree with each other
**Exit gate:** doc 03 is rev 2, every section the other docs cite exists, and this plan is committed.

- [x] **0.1** Doc 03 rev 2: acquisition protocol (§3.2.3), two HDR algorithms (§3.2.2), passthrough orientation (§3.2.4), whole-process memory model + tiled-merge contract + SuperRes gate (§3.3), EXIF write path (§3.4), memory permits (§3.5), video per API level + `RecordingResult` (§3.6).
- [x] **0.2** This plan file.
  Sign-off: Claude / 2026-10-15 / docs only. Owner: ____

### Phase 1 — Safety fixes in today's code (no redesign)
**Exit gate:** all unit tests pass, and every Phase 1 device check below passes on the vivo phone.

- [x] **1.1 Serialise each ML model (F7, F1).** New `ModelHost`: one mutex per model, lazy load on first lease, failed loads not cached, `evict()` waits for the lease in progress. Every engine runs inference through it. Native threads per tier (HIGH 4, MID/LOW 2).
  *Tests:* `ModelHostTest` — leases never overlap, evict waits, reload after evict, failed load retried.
- [x] **1.2 Camera thread confinement (F14, L6, L7).** One long-lived camera `HandlerThread` per engine; every engine call runs on it (`withContext(cameraDispatcher)` / `post`). No `join()` and no `CameraDevice.close()` on Main. JPEG decode moves off the camera thread. Lifecycle calls (open, close, record start/stop, still capture) are serialised by one mutex, so a close can't interleave with an open or a frame.
- [ ] **1.3 Capture timeout + race-safe frame matching (F3, P8).** One permanent ImageReader listener per session closes every `Image` straight away. A pure `FrameMatcher` pairs frames with requests by sensor timestamp and job id; a timed-out job is cancelled, so its late frame is dropped. Timeout 4 s per frame → failure, shutter released.
  *Tests:* `FrameMatcherTest` — late frame from a cancelled job never reaches the next one, image-before-start ordering, bounded buffer.
- [ ] **1.4 Recording is finalised before close (F13, L2, L4).** `pauseCamera()` / dispose / `onDisconnected` stop and save the recording first, then close. `MediaRecorder.stop()` and the file copy run on IO. Recording state lives in the engine; `VideoViewModel` reads it, so it can't stay stuck on Recording. A forced stop still publishes the clip.
- [x] **1.5 Safe publication on every API level (F6, X1, F15, P4).** Photos and videos are written *pending* and published only when complete: API 29+ `IS_PENDING` rows; API 24–28 a temp file in app cache, then moved into `DCIM/Camera` via a `.tmp` name + rename + MediaStore insert. HDR brackets, Night frames and AutoHDR's trial shot stay pending and are discarded, never shown. Any failure deletes the pending item. Startup sweep removes our leftover pending rows and temp files. `WRITE_EXTERNAL_STORAGE` requested at runtime on API ≤ 28.
- [x] **1.6 Heavy work off Main (F14, P1, P9).** `NightMerge`, `BokehBlur`, `SkinToneCorrection` run on `Default`. AutoHDR proxy and scene detection decode with `inSampleSize`. Night decodes one frame at a time into its pixel array (peak no longer holds N bitmaps). LOW tier caps Night at 4 frames.
  *Tests:* `sampleSizeFor` cases.
- [x] **1.7 HDR brackets in EV, clamped symmetrically (F5 part).** ±2 EV converted with the device's step, shrunk evenly so both brackets fit the range.
  *Tests:* `HdrBracketTest` — 1/2, 1/3, 1/6 steps; base near either limit; tiny range.
- [x] **1.8 SuperRes never lowers resolution (F11 part, P10).** Runs only at ≥ 2.5× pure digital zoom.
  *Tests:* gate thresholds.
- [x] **1.9 UI gating + reopen keys (X2, F4 part, L1).** Flip, mode bar and gallery are disabled while capturing or recording (both layouts). Viewfinder no longer reopens on `jpegQuality` / video quality, and on video fps/stabilisation only in Video mode. The SurfaceTexture is released only after the camera has closed (`onSurfaceTextureDestroyed` returns `false`).
- [ ] **1.10 Failures reach the user (F18, A7).** Capture/record failures set a durable `captureError` state, shown until dismissed, so a failure isn't lost if no one was listening.
  Sign-off: ____ / ____ / ____

### Phase 2 — One graph, one session model (doc 01 §6 steps 2–4)
**Exit gate:** dark-mode toggle with the camera open → one engine (identity hash in logcat); cold start logs exactly one `open(`; trim during Portrait inference → no crash.

- [x] 2.1 `AppContainer` in `RRRCameraApplication` with the lifecycle in doc 04 §5; `onTrimMemory` → `ModelHost.evict()` for models no queued job needs.
- [x] 2.2 Split `CameraConfig` → `CameraIntent` / `SessionConfig` / `SessionInfo` + `SurfaceToken`. Settings one-direction.
- [x] 2.3 `CameraDevicePort` interface + `FakeCameraDevice` that can delay, reorder and duplicate callbacks.

#### Phase 2 — 5W + H (2026-10-23)
| | |
|---|---|
| **What** | One object graph per process instead of per Activity; one session model where "what the user wants", "what the session is" and "what the open camera reports" are separate types; a test seam in front of Camera2 |
| **Why** | Phase 3 (session controller) and Phase 4 (capture coordinator) are built on these three contracts. Today: models are never evicted on trim, settings reach the camera by two paths (A4), session results are written back into the same flow that decides reopens (A3), and nothing above `CameraEngine` can be tested without a phone (A9) |
| **Where** | `RRRCameraApplication`, `MainActivity`, new `AppContainer`; `data/model/CameraConfig`, `CameraRepository(Impl)`, `CameraViewModel` settings sync, `Viewfinder` reopen keys; new `camera/CameraDevicePort`, test `FakeCameraDevice` |
| **When** | Now; Phase 1 is committed (`4c69306`), check 3 still open but it doesn't touch these files |
| **Who** | All users; owner signs off on the vivo phone |
| **How (done)** | The exit gate above, measured with `dumpsys media.camera` CONNECT counts (vivo hides `Log.d`, so the engine identity line is `Log.i`) |

#### Phase 2 — evidence (read-only)
- `MainActivity` builds the whole graph as `by lazy` fields (engine, 3 repos, 5 ML engines, 9 use
  cases, 5 ViewModel factories). No `configChanges` in the manifest, so a dark-mode / locale /
  font-size change recreates the Activity. ViewModels survive and keep the first graph; only code
  that reads the new Activity's lazies would get a second engine. Nothing does today, so this is a
  latent bug, not a live one — the gate proves it stays that way.
- `onTrimMemory` is wired nowhere; every engine has `close() = model.evict()` that nobody calls.
- `CameraConfig` (17 fields) mixes intent (lens, mode, zoom, flash, EV, video quality/fps/stab,
  JPEG quality), device facts (zoom range, available ratios) and session output (sensor
  orientation, preview buffer size, EV range/step, activeCameraId). 15 files read it.
- Settings: `CameraViewModel.init` copies DataStore into the repository; setters write both.
- `CameraEngine` (1011 lines) has no interface. Tests: JUnit only, no `kotlinx-coroutines-test`.

#### Phase 2 — plan (one commit per step)
- **2.1 `AppContainer`.** New `AppContainer(app)` built in `RRRCameraApplication.onCreate`; every
  `by lazy` moves there unchanged (same tier gating, same thread counts). `MainActivity` factories read
  `(application as RRRCameraApplication).container`. The splash still waits only on
  `DeviceCameraCache.warm()`. `onTrimMemory(UI_HIDDEN or higher)` → `container.evictModels()`:
  evicts every `ModelHost`; a lease in progress finishes first (existing `ModelHost` contract), the
  next lease reloads. No coordinator exists yet, so "models no queued job needs" = all of them, and
  a running Portrait job keeps its lease. `CameraEngine` logs `Log.i("CameraEngine", "engine@<hash>")`
  once at construction.
  *Tests:* `AppContainerTest` isn't possible without Robolectric (it needs a Context) — the
  container is a plain wiring class; the eviction contract is already covered by `ModelHostTest`
  (evict waits for a lease, reload after evict). New: one `ModelHostTest` case for evict-during-lease
  from a second coroutine while the lease suspends (the trim path).
  *Device:* dark mode on/off ×3 with the camera open → one `engine@` line; `adb shell am send-trim-memory
  <pkg> RUNNING_CRITICAL`/`UI_HIDDEN` during a Portrait shot → photo saved, no crash; next Portrait works.
- **2.2 Split the config — minimal-blast-radius version.**
  - New types in `data/model/`: `CameraIntent` (lens, mode, zoomRatio, flashMode,
    exposureCompensation, videoQuality, videoFps, stabilizationEnabled, jpegQuality),
    `SessionInfo` (cameraId, sensorOrientation, isFront, previewSize, exposure range + step,
    zoom range, availableZoomRatios), `SessionConfig` (cameraId, template PREVIEW_PHOTO|RECORD,
    previewSize, video fps/stabilisation only in RECORD) + pure `sessionConfigFor(intent, lenses,
    viewSize)`, and `SurfaceToken(id, surfaceTexture, size)`.
  - `CameraRepositoryImpl` holds `intent` and `sessionInfo` as two flows; `config` stays as a
    **read-only combined view** for the 15 readers, so UI files don't change in this phase (Phase 3
    rewrites them against the controller anyway).
  - **Viewfinder's reopen effect is keyed on `SessionConfig` + `SurfaceToken` only** (replacing the
    hand-picked list of 8 keys). That is the rule doc 02 §3.6 states, and it can't drift when a field
    is added.
  - **Settings one direction:** the repository collects `SettingsRepository` itself; the ViewModel
    setters only write DataStore. The `init` sync block and the dual writes are deleted.
  *Tests:* `SessionConfigTest` — jpegQuality / flash / EV / zoom within one lens don't change the
  SessionConfig; lens crossing, mode Photo↔Video, and in Video fps/stabilisation do; a new
  SurfaceToken with an equal config is still "different". Fails-before: the "jpegQuality doesn't
  reopen" case is the bug fixed by hand in Phase 1.9 — now it's a rule.
  *Device:* cold start → exactly one CONNECT; change JPEG quality / video fps in Photo mode → none;
  fps in Video mode → one.
- **2.3 `CameraDevicePort` + `FakeCameraDevice`.** Interface with today's engine surface
  (`open`, `close`, `applyControls`-style setters, `captureStill`, start/stop recording, event
  flows), every call carrying `gen` as doc 01 §4.5 says. `CameraEngine` implements it; the
  repository depends on the port. `FakeCameraDevice` (test source set) records calls and can hold,
  reorder, duplicate and delay callbacks. Adds `kotlinx-coroutines-test` (test-only) for virtual time.
  *Tests:* `FakeCameraDeviceTest` (the fake does what the Phase 3 race tests will need) +
  `CameraRepositoryTest` against the fake: stale-gen open result ignored, close during open, lens
  crossing re-seeds zoom relative to the lens actually opened (the 2026-10-15 zoom bug, now testable
  above the pure helper).

**Production risk:** 2.2 changes when the camera reopens — a missed key means a stale session
(e.g. wrong fps in Video), an extra key means a black flash. Mitigation: the SessionConfig tests
are the reopen rules; device check per step. 2.1/2.3 are wiring only. **Rollback:** `git revert`
per step; no data or settings migration (DataStore keys unchanged).

**What am I missing?** (1) `SurfaceToken` ownership moves fully to the controller only in Phase 3;
here it just carries identity, release stays where Phase 1.9 put it. (2) Process-death restore:
`CameraIntent` isn't saved across process death today either — unchanged, logged. (3) The "one
engine" gate is already true by accident (see evidence); the container makes it true by design.

#### Phase 2 — results (2026-10-23)
- **2.1** (`f998608`): one `engine@` line through dark mode ×4 (vivo) and dark mode + font scale
  (API 28 emulator), same pid, camera stays open. Trim: Home during a Portrait shot → photo saved,
  "evicting 3 model host(s)", next Portrait reloads the models and succeeds (emulator; inference
  there is ~1 s so the eviction landed just after it — the overlap itself is `ModelHostTest`).
- **2.2**: **cold start opened the camera twice** before (emulator: two `open(` 70 ms apart — the
  first open wrote `activeCameraId`, which re-keyed the Viewfinder effect). Now `SessionConfig` is
  derived from `CameraIntent` only; vivo: cold start = 1 CONNECT, 3 of 3. Reopens per action
  (vivo CONNECT deltas): JPEG quality +0, flash +0, Photo→Night→Portrait→Photo +0 each (**they all
  reopened before** — the engine builds the same session for every photo mode), zoom 1x→2x +0,
  2x→3x (tele) +1, 3x→1x +1, Photo→Video +1, Video→Photo +1, Video fps 30→60 +1. Portrait shot
  after a no-reopen mode switch: saved. *Tests:* `SessionConfigTest` 6 cases; 156 unit tests pass.
  Deviation from doc 02 §3.6: a view **size** change keeps the SurfaceToken (Video's 16:9 resize
  follows the mode change that already reopens; a new token would open twice per switch).
  `DeviceCameraCache.warm()` moved into `AppContainer` init (doc 04 §5); the splash waits on its
  `warmed` flow.
- **Found, not fixed (U2):** swipe-to-change-mode does nothing on device — `Modifier.modeSwipe` is on
  the box around the Viewfinder, whose own gesture detector consumes single-finger drags first.
  Logged in PLAN_UI_REDESIGN U2.2.
- **2.3**: `CameraDevicePort` = today's engine surface one-for-one (no `gen` yet — Phase 3's
  controller is what uses it). `CameraEngine` implements it; `CameraRepositoryImpl` takes the port
  plus the lens list / front id / "lenses ready" as parameters (defaults from `DeviceCameraCache`,
  which now also finds the front camera in `warm()`), so it has no Context. Test-only:
  `kotlinx-coroutines-test`, `unitTests.isReturnDefaultValues`, `FakeCameraDevice` (records calls,
  holds opens and releases them in any order, fails the next open, pushes disconnect / recording
  events). `CameraRepositoryTest` 7 cases: an open never changes its own session config; settings
  reach the camera without a reopen; a lens crossing sends no zoom to the old session; zoom re-seeded
  relative to the lens actually opened; a failed open reports nothing; lens detection finishing
  recomputes the config; the fake's out-of-order release. 163 unit tests, lint 0 errors.
- **Found while checking 2.3 on the emulator: cold start still opened twice** — not via the config
  this time but via `resumeTrigger`: the first `ON_RESUME` arrives just after the first open starts,
  re-keys the effect, cancels that open and starts another (on the vivo the cancelled open never
  reached the camera service, which is why its CONNECT count read 1). Now only a resume that follows
  a pause reopens. Emulator: cold start 1 `open(` ×3, Home → return still reopens once.

### Phase 3 — Session controller (doc 02)
**Exit gate:** doc 02 §5 JVM race cases 1–7 pass; device checks 02 §5.1–6 pass.

- [x] 3.1 `reduce` + `reconcile` with the desired/actual invariant, absorbing `CameraOpenTracker` and its tests.
- [x] 3.2 App-scoped controller replaces the Viewfinder effect, `resumeTrigger`, the tracker and the ViewModel's open/close plumbing (`sessionGeneration` stays: it only resets the focus UI).
- [x] 3.3 Error policy + `AvailabilityCallback` (L5); `ON_STOP` visibility (L9); `Interrupted` UI.

#### Phase 3 — results (2026-11-04, API 28 emulator)
- JVM: `SessionMachineTest` (20, incl. race cases 1–7) + `CameraSessionControllerTest` (8, real repository + `FakeCameraDevice`, virtual time). 213 unit tests pass, lint 0 errors.
- Cold start: **one** open. Home → return: one close, one open. Flip ×10: 10 opens, no errors, ends on the right lens.
- Another camera app takes the camera: engine reports the loss → clean close → reopen hits `CAMERA_IN_USE` → 300 ms backoff → retry (seen in the log). Full recovery-on-release and split screen not run (owner: split screen not needed).
- Record → Home → return: **found and fixed** — the 2 s busy grace kept streaming after the preview's window was gone, the emulator HAL hung in `CameraDevice.close()` and the app was killed (FinalizerWatchdog). Owner's rule: leaving while recording stops and saves it at once. Now: recording → no grace (close saves the clip); a photo capture still gets ≤ 2 s; a lens/mode change waits for either to end. Re-run: clip saved, preview back, app alive.
- Changes from the plan: a lost session is closed (saving any recording) before showing Interrupted; recording and capture are separate inputs.
- Open: the photo-capture grace has the same HAL risk in theory (short, rare; Phase 4 moves captures off the session). vivo run later.

#### Phase 3 — 5W + H (2026-11-04)
| | |
|---|---|
| **What** | The camera lifecycle becomes one state machine (`CameraSessionController`): inputs set *desired* (visible, surface, session config, retry), completions set *actual*, and after every event `reconcile` picks at most one effect. Replaces the Viewfinder `LaunchedEffect` + `resumeTrigger`, `CameraOpenTracker`, and the ViewModel's open/close plumbing |
| **Why** | Today the lifecycle is a side effect of recomposition; races are patched by three generation counters. Open bugs this fixes: L4 (camera taken by another app → frozen/"failed" until a tap), L5 (`CAMERA_IN_USE` on return from another camera app → "tap to retry" instead of a short auto-retry), L9 (split screen: losing focus closes the camera, preview goes black) |
| **Where** | new `camera/session/` (pure reducer + controller), `AppContainer`, `CameraEngine` (typed open errors, availability callback), `CameraRepositoryImpl` (effect runner), `CameraViewModel`, `Viewfinder`, `CameraScreen` overlay |
| **Who / How (done)** | Gate above. Device checks run on the **emulator** (owner: "test on the dummy phone") — API 28 `rrr_api28` has a second camera app (`com.android.camera2`) for the "camera in use" cases; vivo later |

#### Phase 3 — plan
- **3.1 Pure state machine** (`SessionMachine.kt`): `Desired`, `Phase` (Closed / Opening / Active(Idle·Busy) / Closing / Interrupted / Backoff / Failed), `reduce(state, event)`, `reconcile(state): Effect?` exactly as doc 02 §3.1–3.3, generations owned here; stale completions dropped. `CameraOpenTracker` + its tests absorbed (ported cases first).
  *Tests:* table tests for every reconcile row + error-policy row; doc 02 §5 race cases 1–6 on the pure machine; case 7 as "no Close while busy".
- **3.2 Controller** (`CameraSessionController`, app-scoped): one `Channel<Event>` consumer; effects run through the repository (`bindPreview` / `pauseCamera`) and post completions back. Viewfinder only reports `SurfaceToken` / `Lost` and visibility; `resumeTrigger`, `CameraOpenTracker`, the ViewModel's `openJob` go away. Recording and captures stay where they are (Phase 4 moves captures): the controller treats "capturing or recording" as **Busy** and won't tear the session down until it ends (capture: ≤ 2 s grace, then close — the engine's capture timeout/abort from Phase 1.3 makes that safe; recording: `close()` already finalises the clip first, Phase 1.4). Surface release after the session closes moves into the controller (doc 02 §3.6).
  *Tests:* `CameraSessionControllerTest` against `FakeCameraDevice` + virtual time: race cases 1–7 end to end.
- **3.3 Errors + visibility**: engine reports typed open errors (in use / max in use / disabled / device / service) and `onDisconnected`; policy per doc 02 §3.3 (Backoff 300 ms → 1 s → `Interrupted` + `CameraManager.AvailabilityCallback` → reopen on `onCameraAvailable`; device/service: one retry then "tap to retry"; disabled: not retryable). Visibility from `ON_START`/`ON_STOP` (L9). UI: `CameraUiStatus` (Starting / Ready / Interrupted("Camera in use by another app") / Failed(canRetry)), mapped purely in the ViewModel and tested.
  *Device (emulator):* 02 §5.1 cold start one open; §5.2 record → Home → return; §5.4 other camera app takes the camera → "in use" → recovers without a tap; §5.5 flip 10×; split screen keeps the preview (L9).

**Production risk:** this replaces the whole open/close path — a wrong reconcile row means a black preview or a camera that never closes (battery). Mitigation: every row is a unit test; the engine's own generation guard stays as an inner safety net; one commit per step, each revertable. **Rollback:** `git revert` per step.

### Phase 4 — Capture coordinator + acquisition (doc 03 §3.1–3.2, §3.4)
**Exit gate:** doc 03 §5 coordinator tests pass; passthrough photo keeps HAL EXIF on device; no `RRR_HDR_*`/`RRR_NIGHT_*` row ever visible during a burst.

- [x] 4.1 App-scoped `CaptureCoordinator`, durable state (unsaved count, last saved, failure until dismissed) (doc 01 §4.4).
- [x] 4.2 In-memory frames (no MediaStore round trip), burst abort protocol + quiescence (doc 03 §3.2.3).
- [x] 4.3 EXIF copy on the processed path; HAL JPEG passthrough when nothing develops a shot or its decode fails (doc 03 §3.2.4, §3.4).
- [x] 4.4 Two HDR algorithms: manual-sensor burst and AE-compensation sequential (doc 03 §3.2.2). Flash precapture sequence.

#### Phase 4 — 5W + H (2026-11-04)
| | |
|---|---|
| **What** | A shot is split into *taking the frames* (camera, blocks the shutter) and *processing* (decode → stages → one save, in the background). HDR/Night frames stay in memory; HDR brackets from the real exposure |
| **Why** | The shutter was blocked through processing (~4 s Photo, ~40 s HDR); burst frames went through MediaStore and back; HDR waited a fixed 400 ms per bracket. Owner: "click photos one after another, processing in background" |
| **Where** | `domain/capture/CaptureCoordinator`, the five capture use cases (`acquire()` → `PendingShot`), `CameraEngine` (`captureBurst`, `captureBracket`, preview meter, precapture), `CameraRepository` frame API, `CameraViewModel`, `CameraScreen` |
| **Who / How** | Owner decisions: keep CleanPhoto on every photo (passthrough only as fallback); device checks on the **vivo**; all of 4.1–4.4 |

**Decisions / changes from the plan:**
- `CaptureRecipe` as data was not needed: each use case's `acquire()` returns its processing half (`PendingShot`); the coordinator is generic over the result.
- Admission is a count (≤ 2 unsaved shots), processing one at a time; the memory budget stays in Phase 5.
- No exposure-slider sweep during HDR any more (the engine brackets internally).
- Plain Photo is not a passthrough by default (owner: CleanPhoto stays).

**JVM:** `CaptureCoordinatorTest` (6), `CaptureAcquireTest` (7, the gallery fails the test if touched while taking frames), `HdrBracketPlanTest` (10). 236 tests, lint 0 errors.

#### Phase 4 — vivo results (2026-11-08, V2548, debug build)
| Check | Result |
|---|---|
| Shoot again while processing | Frames taken in 136–282 ms; two shots 0.7 s apart both accepted and both saved (one row each) |
| Photo timing | Found: CleanPhoto ran on one core, **8.2 s**. Now strips on 4 cores (same output, unit-tested): **2.7–3.3 s**; saved ~4.7 s after the shutter (decode 0.5 s, encode + write 0.35–0.45 s) |
| Night, vendor extension (1x) | Taken in 2.5 s, saved 52 ms later as the HAL's JPEG, one row |
| Night, rrr burst (0.6x, no extension) | `burst: 6 of 6 frames` in **0.53 s**, one row. Merge + denoise **30.5 s** in the background → Phase 5 |
| HDR | `bracket A`: 1/200 s ISO 362 (−2.00 EV), 1/50 s ISO 362 (0), 1/15 s ISO 434 (+2.00 EV); frames in **0.64 s** (was 3 × 400 ms waits + shots). Fused result upright, no ghosting. Fusion **37 s** in the background → Q1 / Phase 5 |
| EXIF | Processed Photo, rrr Night and HDR carry the camera's Make/Model; the vendor Night JPEG keeps its own EXIF |
| Flash AUTO | `precapture: entered=true settled=2 in 371 ms`, ZSL off, saved |
| Home 0.6 s after the shutter | Processing finished in the background (13 s, background CPU limits), photo saved |
| Note | vivo resets `log.tag` to `I`: run `adb shell setprop log.tag V` and restart the app to see debug lines |

**Open (not Phase 4 gates):** rrr Night merge 30 s and HDR fusion 37 s — speed work for Phase 5 / Q1.

### Phase 5 — Resource-aware processing + measurement (doc 03 §3.3, §3.5; doc 01 §1)
**Exit gate:** doc 04 §6 matrix rows Memory, ML lifecycle, Image quality, Performance pass on the vivo phone + one LOW device.

- [x] 5.1 Weighted memory permits per recipe (doc 03 §3.5). Built 2026-11-13, not yet checked on a device. The shutter now pauses on the **bytes** of frames waiting (12 % of the heap limit, 16–96 MB; at most 6 shots), not on "2 unsaved shots". Each `PendingShot` declares what its HAL JPEGs hold. Many quick photos (~4 MB each) fit; a second 12-frame Night burst waits. Heavy stages (`clean`, `HDR fuse`) check the free heap first and are skipped instead of running into an OutOfMemoryError (`stageOrNull(needsBytes)`); the Night merge uses the same `freeHeapBytes()`. `CaptureCoordinatorTest` +3.
- [x] 5.2 Tiled Night merge (`TiledNightMerge`), built 2026-11-13. It doesn't replace the full-frame merge. It runs only when the full frames don't fit (before, the burst was trimmed to what fit), or when `NIGHT_ALWAYS_TILED` forces it for a side-by-side check. How it works:
  - Shifts come from 1/8-size decodes.
  - Each band of rows is decoded per frame with `BitmapRegionDecoder`, from the stored JPEG rectangle that becomes those rows after the EXIF rotation, so the frame is never rotated whole.
  - The band memory follows the free heap (`bandRowsFor`, at least 32 rows).
  - **Synthetic check:** `NightMergeTest` shows the band median equals the full-frame shift + median exactly, for any band height, and that the rotation/rectangle mapping is exact for 0/90/180/270°.
  - **Open (device):** the same burst through both paths on the vivo (`NIGHT_ALWAYS_TILED = true`), compared by eye and timed.
- [x] 5.3 Native-resolution super-res (`SuperResEngine.upscaleNative`), built 2026-11-13; the gate stays off (`SUPER_RES_ENABLED`). How it works:
  - The zoomed crop is shrunk back to its real sensor pixels.
  - ESRGAN upscales it 4× in overlapping 50-px tiles (each tile's 4-px border is dropped, so no seams), and each tile is drawn straight into a full-size output, so no 4× image is held.
  - More than 600 tiles: the stage is skipped.
  - It also runs after the multi-frame zoom merge when enabled.
  - **Baseline:** `Lanczos` (Lanczos-3, pure, `LanczosTest`). Debug builds save ESRGAN and Lanczos centre crops of the same native crop to `cache/superres_debug/` and log both timings.
  - The old 400×300-proxy `upscale` is removed.
  - **Open (device):** turn the gate on in a debug build, shoot at ≥ 2.5× digital zoom, and compare the crops and timings.
- [x] 5.4 Trace markers (`CaptureTrace`): `rrr:<shot>:take`, `rrr:<shot>:process` and `rrr:stage:<name>` async slices, visible in a Perfetto / Studio system trace. **Macrobenchmark module** `:benchmark`:
  - Tests: `CaptureBenchmark` startup, photo ×3 and night, reporting p50/p90 of those slices plus peak memory.
  - Drives the release-built `profile` app (now `<profileable>`); the shutter got a content description for UiAutomator.
  - Run: `./gradlew :benchmark:connectedProfileAndroidTest`.
  - **Open (device):** the runs on the vivo plus a low-RAM emulator, i.e. the Phase 5 exit gate.

### Production risks (Phase 1)
- The camera engine's threading changes touch every camera call. Risk: a deadlock or a call that silently does nothing. Mitigation: one mutex only for lifecycle calls (never taken inside a camera callback), controls posted to the handler, device checks below.
- Pending-then-publish changes when a photo appears in the gallery (only once complete). Risk: a bug leaves photos pending (invisible). Mitigation: every path publishes or deletes in `finally`; startup sweep; device check 7.
- API 24–28 path can't be checked on the vivo phone (it's newer). Needs an API 28 emulator (device check 8).

### Rollback
Phase 0 and Phase 1 are one commit each on `main` (Phase 1's steps share the engine rewrite, so
they don't revert separately). Revert the commit (`git revert <sha>`), rebuild, reinstall. No data
migrations; the startup sweep only deletes pending rows / temp files this app created, and only
ones older than the current process.

## Step 4 — What am I missing?
- `GalleryScreen` reads the same MediaStore rows — pending rows are excluded by MediaStore by default, so nothing to change there.
- The thumbnail spinner uses `isCapturing`; unchanged.
- `CameraOpenTracker` stays until Phase 3.
- EXIF loss (F12) is left for Phase 4 on purpose: it needs the passthrough path to fix properly.

## Device test checklist (Phase 1 gate — vivo phone, back + front)

1. Night 6-frame burst, then Portrait straight after, 5× in a row → no crash (F7).
2. Start recording → home → return: clip is in the gallery, UI is not on "recording". Repeat with home pressed right after tapping stop.
3. Start recording → open the stock camera app in split screen (forces `onDisconnected`) → clip saved, overlay shows "tap to retry", retry works.
4. During a Night burst: flip, mode bar and gallery are greyed out.
5. Flip 10× quickly; pinch across lens boundaries quickly → no crash, ends on the last lens.
6. Change JPEG quality in settings → no reopen (no black flash, one `open(` in logcat only at start).
7. While a Night burst is processing, watch Google Photos / Files in split screen → no `RRR_NIGHT_*` or `RRR_HDR_*` frames ever appear; one final photo does.
8. API 28 emulator: take a photo, an HDR shot and a 5 s video → all three appear in the gallery; no `.tmp` files left in `DCIM/Camera`.
9. Record 60 s of 4K → stop → UI stays responsive (no frozen frame > 100 ms in a Perfetto trace).
10. Zoom to 2× (pure digital) → photo keeps full resolution; zoom to 3× → super-res output (MID/HIGH).
11. HDR with EV slider at +3 → three different exposures saved (check by eye / histogram).
12. Cover the lens + Night + kill the app mid-processing (adb `am kill`) → relaunch → no leftover `RRR_` pending files.

## Phase 1 — what was verified locally
- Unit tests: 113 pass (88 existing + 25 new: `ModelHostTest` 6, `FrameMatcherTest` 6, `CaptureMathTest` 13).
- Fails-before check: with the mutex removed from `ModelHost`, 2 of its 6 tests fail (overlap and
  evict-while-in-use); restored, all pass. The `CaptureMathTest` regressions (EV steps, symmetric
  clamp, SuperRes gate) encode values the old constants got wrong.
- `lintDebug`: 0 errors. Lint flagged 3 new issues while this was built (unchecked `openCamera`
  permission, `setIncludePending` API level) and they were fixed.
- **Not verified:** anything that needs the Camera2 HAL, MediaStore or a real device — that's the
  device checklist.

## Phase 1 — device results (2026-10-23, vivo V2548 API 36 over adb + API 28 emulator)
Driven over adb (taps, `dumpsys media.camera` CONNECT events, MediaStore queries, `ls` of
`DCIM/Camera` incl. `.pending-*` files, `dumpsys gfxinfo`, `dumpsys activity exit-info`).

| # | Result | Evidence |
|---|---|---|
| 1 | ✅ 2 rounds (owner: "2 images each is enough") | Night 6f → Portrait straight after, ×2 (+ a 3rd Night): same pid throughout, no exit-info entry, no OOM / "night merge failed" in logcat; Night JPEGs ~2.1 MB (merged) vs 3.6 MB for the unmerged frame before the fix |
| 2 | ✅ | Home mid-recording → clip published (1080p); stop + Home at once → published; UI idle on return |
| 3 | **Needs owner** — vivo ignores adb split-screen/freeform launches | Full-screen stock camera: clip saved, then our backgrounded process was LMK-killed (`LOW_MEMORY`, not a crash). `onDisconnected` while visible not exercised |
| 4 | ✅ flip / mode bar / gallery / swipe blocked mid-burst. **Found:** Night frame picker (3f–12f) still active → fixed; re-check ✅ (12f tapped during each burst, stayed on 6f) | taps during burst: same camera id, same mode, app stayed resumed |
| 5 | ✅ (preset taps; pinch not scriptable) | 11 fast flips → front (cam 1), upright; 11 fast lens taps → ends on the last tapped lens, same pid |
| 6 | ✅ | JPEG 100→95→97: CONNECT count unchanged (3 → 3); setting persisted |
| 7 | ✅ | burst frames only ever `.pending-…RRR_NIGHT_n` on disk, 0 visible rows until the one final photo |
| 8 | ✅ after a fix (below) | API 28 emulator: storage permission asked; photo + HDR + 5.4 s video in DCIM, no `.tmp`, app cache empty |
| 9 | ✅ | 60 s 4K (3840×2160, 395 MB) → stop: worst frame 57 ms, 99th pct 48 ms (gfxinfo instead of Perfetto) |
| 10 | ✅ full-res part | 2x (main, digital) and 6x (tele + 2x digital) both 3072×4096. Super-res half n/a on this phone: 3x is optical, the ≥2.5× digital gate starts past 7.5x |
| 11 | ✅ at 0 EV, ✗ at +3 EV | 0 EV: brackets mean luma 85 / 123 / 188. +3 EV (range ±4, step 1/10 → ±1 EV room): UNDER not darker than normal — AE hadn't settled in the fixed 400 ms (Phase 4.4) |
| 12 | ✅ | force-stop mid-Night left 6 `.pending` frames; relaunch: "swept 6 pending row(s)", nothing visible |

**Bugs found on device and fixed (same commit as this table):**
- **Night never merged on the vivo phone** — `night merge failed, skipped: OutOfMemoryError`; the
  user silently got one unmerged frame. A 6-frame 12 MP burst held 6 frame arrays + up to 5 shifted
  copies + a median array + the output bitmap (~550 MB of a 512 MB heap). Now: alignment shifts in
  place, the median is written into frame 0, the other frames are dropped before the output bitmap,
  and `nightFramesThatFit` trims the burst to the free heap (9f/12f never fit). After: 6 frames merge
  on device, no OOM. *Tests:* `NightMergeTest` +2 (in-place shift = copying shift for every
  direction incl. clamped edges; in-place median = new-array median), `CaptureMathTest` +3.
- **Video failed on any device without an HEVC encoder** (`useH265 = true` hard-coded; API 28
  emulator: "Failed to create video encoder"). `VideoRecorder` now uses HEVC only if
  `MediaCodecList` has an encoder for that size and fps, else H.264.
- Night frame picker enabled mid-burst (above); "HDR·ON" wrapped onto two lines in its 48 dp box →
  ON is "HDR" in the active colour.

After the fixes, a 1080p clip on the vivo is still HEVC (`hvc1` box), and the HDR label fits on one line.

**Still open:** check 3 by hand (put rrr and the stock camera in split screen, record in rrr, open
the stock camera's preview → clip saved, "tap to retry", retry works). Step 1.4 stays unticked until
then. 1.3 (capture timeout) and 1.10 (durable error state) have no device check that forces their
failure path; covered by unit tests and left unticked rather than claimed.

## Side task A — preview framing (found on device, 2026-10-23)
Not a review finding; both bugs predate Phase 1 (transform from 2026-08-25, `1c7b4da`).

- [ ] **A.1 Zoomed preview in every mode.** `computePreviewTransform` used Camera2Basic's
  landscape-only fill scale (view height ÷ buffer height); in this portrait-locked app that crops
  every preview 1.33×. Now `previewFillScale` pairs the upright content with the view.
  *Tests:* 6 in `PreviewTransformTest`; 4 of them fail with the old formula (checked).
- [ ] **A.2 Video preview 16:9.** Engine picks a 16:9 preview in Video (4:3 otherwise) via
  `choosePreviewSize`; the Video screen shows a full-width 16:9 frame below the top bar with the
  controls over its bottom edge (`fitPreview`), like the stock camera. Tap-to-focus maps through
  the preview's sensor crop (`previewSensorCrop`).
  *Tests:* `PreviewGeometryTest` 8, `CameraLayoutTest` +3.
- **Device check (gate):** our app next to the vivo camera at 1x, Photo and Video, back and front →
  same field of view, nothing stretched; Video frame is 16:9; tap-to-focus lands where tapped near
  the frame edges; record a clip → what was framed is what's in the clip.
  Sign-off: ____ / ____ / ____
- 2026-10-23: owner reports the preview fixes work; adb screenshot on the vivo V2548 shows the Video
  frame at 16:9 (1627 × 916 px). Awaiting the sign-off line.
- **Side task B (vivo look)** is superseded by [PLAN_UI_REDESIGN.md](PLAN_UI_REDESIGN.md).

## Loose ends (not in this plan)
- `decodeUprightJpeg` still decodes 16 MP for every frame (now off the camera thread); goes away with passthrough (Phase 4).
- Flash ON/AUTO still has no precapture sequence (Phase 4.4).
- HDR still waits a fixed 400 ms per bracket instead of watching `CONTROL_AE_STATE` (Phase 4.4).
- Opens are serialised by the engine lock; three fast lens crossings cancel the stale opens in the
  ViewModel, but a crossing that arrives mid-HAL-open waits for it (bounded by an 8 s open timeout).
  The doc 02 controller (Phase 3) replaces this.
- The camera thread is never quit; fine while the engine is Activity-scoped and touched once, owned
  properly by the AppContainer in Phase 2.
- `onTrimMemory` → `ModelHost.evict()` isn't wired yet (needs the AppContainer, Phase 2.1).

## Change log
- 2026-10-15 — Plan written. Phase 0 done (doc 03 rev 2).
- 2026-10-23 — Phase 1 steps 1.1–1.10 coded with unit tests; lint clean; device checks pending.
- 2026-10-23 — Side task A (preview zoom + 16:9 video) coded; 130 unit tests pass, lint 0 errors; device check pending.
- 2026-10-23 — Phase 1 device checklist run over adb (vivo + API 28 emulator): 2, 5–10, 12 pass;
  11 passes at 0 EV only (Phase 4.4); 1 (2 rounds) and the 4 re-check pass; 3 needs the owner (split screen). Fixed on the way: Night OOM (never
  merged), HEVC-only video, frame picker gating, HDR label wrap. 1.1, 1.2, 1.5–1.9 ticked; 1.3, 1.4, 1.10 open. 150 unit
  tests, lint 0 errors.
