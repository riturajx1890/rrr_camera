# RRR Camera — Capture pipeline

Status: proposal rev 2, 2026-10-15. Covers everything from the shutter press to the file in
MediaStore: frame acquisition, multi-frame processing, ML stages, encoding, saving, and video.
Related: [01-app-architecture.md](01-app-architecture.md), [02-camera-session-lifecycle.md](02-camera-session-lifecycle.md),
[04-ownership-and-concurrency.md](04-ownership-and-concurrency.md) (resource ownership; wins on conflict).

Rev 2 changes, from the design review (finding numbers as in doc 01 §8):
- Acquisition is a protocol (job id, session gen, per-frame matching, abort, quiescence), not a `withTimeout` (F3).
- HDR has two separate acquisition algorithms, with clamping and staleness rules (F5).
- Video and photo publication are specified per API level; API 26–28 no longer falls through (F6).
- Memory is budgeted for the whole process, and admission uses weighted permits, not queue length (F8, F9).
- Tiled Night has a quality and fallback contract; SuperRes is gated off until benchmarked (F10, F11).
- Passthrough orientation and the EXIF write path are pinned down (F12).
- `RecordingResult` defines when a recording stop is finished (F13).

> **Addendum (2026-10-23, from the vivo teardown — see [05-vivo-reference-and-universal.md](05-vivo-reference-and-universal.md)):**
> Two image-quality findings are tracked in [../PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md](../PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md),
> not yet folded into the sections below: (1) `HdrMerge` is single-scale (no Laplacian pyramid) and
> has no frame alignment → the "painting" look (Phase Q1); (2) the processed path drops the ICC
> colour profile on decode→re-encode (Phase Q2, alongside the §3.2.4 passthrough). Per-device vendor
> extensions (`CameraExtensionSession`) extend §7 as Phase U-Ext.

---

## 1. Requirements

**Functional**
- Modes: Photo (+ optional LUT filter, + super-res when the zoom is a pure digital crop),
  HDR ON/AUTO (3-frame bracket + exposure fusion), Night (N-frame align + median + the
  full-resolution CleanPhoto clean-up; MIRNet was removed 2026-11-08 — it ran on a 400×400 copy
  that was upscaled back, which blurred and blew out every rrr Night photo), Portrait (segmentation + MiDaS depth → graduated bokeh, skin protection),
  Video (H.265 + AAC).
- Timer, AE/AF lock and manual focus carried into the still request.
- Scene suggestion after a shot (Night / Portrait).
- Output: upright JPEG in `DCIM/Camera`, `RRR_` prefix, visible to the system gallery **only once complete**.

**Non-functional** (goals measured as in doc 01 §1, p50/p90 per tier)

| Metric | Target | Notes |
|---|---|---|
| Shutter → plain photo saved | ≤ 600 ms (MID tier) | Thumbnail placeholder shows immediately |
| Shutter → next shutter (plain) | ≤ 300 ms | Processing must not block the next capture |
| HDR / Night end-to-end | ≤ 3 s / ≤ 4 s (6 frames) | User holds still only for the *capture* part, not the processing |
| Main-thread work per shot | No slice > 16 ms | 16 ms is the frame (jank) budget. ANR is much later (5 s input dispatch); see doc 04 §4 |
| Peak process memory | Within the budget model in §3.3 | Measured as Java heap + native heap + graphics, not Java heap alone |
| Image quality | ≤ 1 JPEG re-encode after the HAL's own encode. EXIF kept | |

**Assumptions**
- 12–16 MP back sensors (`MAX_JPEG_PIXELS = 16 MP`). A 16 MP ARGB_8888 bitmap = **64 MB**.
  An `IntArray` copy of it = another 64 MB.
- JPEG from the HAL is ~3–5 MB.
- At most one acquisition at a time (doc 04 §2). Processing may overlap with the next acquisition.

---

## 2. How it works today

```
Shutter ─► CameraViewModel.captureXxx()  [viewModelScope = Main]
             │ isCapturing=true ; delay(timer)
             ▼
          UseCase (Photo / Hdr / AutoHdr / Night / Portrait)
             │
             ├─ per frame: CameraRepository.capturePhoto(name)
             │     └─ CameraEngine.captureSingleFrame()
             │          TEMPLATE_STILL_CAPTURE → ImageReader(JPEG)
             │          JPEG bytes → BitmapFactory decode + EXIF rotate   [camera HandlerThread]
             │     └─ GalleryRepository.writeNewPhoto(bitmap)  JPEG encode #2 → MediaStore  [IO]
             │
             ├─ processing (if any): readPhotoBitmap(uri) decode #2  [IO]
             │     → process (SuperRes / Filter / HdrMerge / NightMerge+Denoise / Portrait)
             │     → overwritePhoto(uri)  JPEG encode #3, delete brackets/burst frames
             ▼
          readPhoto(uri) → lastCapturedPhoto ; DetectScene(uri): decode #3 full-res → 256² model
```

Video: `startVideoRecording` closes the preview session → new `TEMPLATE_RECORD` session with
preview + JPEG reader + MediaRecorder surface → record to a cache file → `stop()` copies the file
into MediaStore → reopen the preview session.

### Problems found

| # | Problem | Evidence | Impact |
|---|---|---|---|
| P1 | **Heavy pixel work on the main thread.** `NightMerge.merge`, `BokehBlur.apply` and `SkinToneCorrection.*` are plain functions called from use cases running on `viewModelScope` (Main). Only HdrMerge, FilterRenderer and the ML engines switch to `Default` | [CaptureNightUseCase.kt:51](../../app/src/main/kotlin/com/rrrcamera/app/domain/usecase/CaptureNightUseCase.kt#L51), [CapturePortraitUseCase.kt:48](../../app/src/main/kotlin/com/rrrcamera/app/domain/usecase/CapturePortraitUseCase.kt#L48) | Multi-second UI freeze on 16 MP. ANR risk on LOW tier |
| P2 | **Video file copy on the main thread.** `VideoViewModel` → `RecordVideoUseCase.stop` → `CameraEngine.stopVideoRecording` → `VideoRecorder.stop()` → `saveToGallery` → `copyTo`, with no `withContext(IO)` anywhere on that path | [VideoRecorder.kt](../../app/src/main/kotlin/com/rrrcamera/app/camera/VideoRecorder.kt) `saveToGallery` | A 1-minute 4K clip ≈ 375 MB copied on Main → **ANR**. Also needs 2× the storage while it copies |
| P3 | **Up to 3 JPEG generations + EXIF loss.** The HAL's JPEG is decoded and re-encoded even for a plain photo. The HAL EXIF (time, exposure, ISO, focal length, make/model) is dropped because `Bitmap.compress` writes none | `CameraRepositoryImpl.capturePhoto`, `GalleryRepositoryImpl.writeNewPhoto` | Visible quality loss at q < 95, ~150–300 ms extra per shot, and photos sort by "date added" with no camera metadata |
| P4 | **Intermediate frames go through the public gallery.** Each HDR bracket and each Night frame is inserted into MediaStore (without `IS_PENDING`), read back, then deleted | `CaptureHdrUseCase`, `CaptureNightUseCase` | Burst frames flash up in Google Photos and can get backed up. If the process is killed mid-job, orphan `RRR_NIGHT_*` files are left behind |
| P5 | **Night peak memory.** N full-res bitmaps are decoded at once, then N `IntArray` copies, then aligned copies | `CaptureNightUseCase`, `NightMerge.merge` | 6 frames × 16 MP: 384 MB of bitmaps alone. A known OOM source (the code comments say so) |
| P6 | **JPEG decode runs on the camera HandlerThread** | `CameraEngine.captureSingleFrame` | Blocks capture callbacks, the AE-lock callback and the next frame's `onCaptureStarted` for ~100–250 ms |
| P7 | **Bursts are sequential single requests.** HDR uses `setExposureCompensation` + a fixed `delay(400)` per bracket. Night uses N back-to-back `captureSingleFrame` calls | [CaptureHdrUseCase.kt](../../app/src/main/kotlin/com/rrrcamera/app/domain/usecase/CaptureHdrUseCase.kt) | Longer hold-still time, so more motion between frames. The ±4 *index* bracket is ±1.33 EV on a 1/3-step device but only ±0.67 EV on a 1/6-step one |
| P8 | **No capture timeout.** If the HAL never delivers an image whose timestamp matches, `captureSingleFrame` waits forever, and `isCapturing` stays true with the shutter dead | `captureSingleFrame` | Stuck shutter until the app restarts |
| P9 | **Full-res decodes just to make thumbnails/proxies.** AutoHDR decodes 16 MP to build a 160×160 proxy. DetectScene decodes 16 MP for a 256² model, after *every* shot | `CaptureAutoHdrUseCase.readProxyPixels`, `DetectSceneUseCase` | ~64 MB + ~200 ms of waste per shot. `inSampleSize` would give the same input at 1/16 the cost |
| P10 | **Super-res lowers resolution at low digital zoom.** It downscales the shot to 400×300, then upscales ×4 to a 1600×1200 output (1.9 MP) | [SuperResEngine.kt](../../app/src/main/kotlin/com/rrrcamera/app/ml/SuperResEngine.kt) class doc | At 1.5×–2.5× digital zoom on 12 MP, the crop still has 2–5 MP of real detail, so the saved photo is *worse* than not upscaling at all |
| P11 | **Processing is bound to `viewModelScope` and blocks the shutter.** `isCapturing` covers capture + processing + save | `CameraViewModel.capturePhoto` | Can't take the next shot until the Night denoise finishes. Leaving the screen can cancel the job |
| P12 | **Filters are skipped for HDR / Night / Portrait.** There's no common "post" stage | `CameraViewModel.capturePhoto` comment | The feature works inconsistently across modes |
| P13 | **One interpreter used from two coroutines.** Scene detection runs after each shot outside `isCapturing`, on the same `SegmentationEngine` Portrait uses | `CameraViewModel.detectSceneAfterCapture` | Concurrent `Interpreter.run()` is unsafe (native crash or garbage mask) |
| P14 | **Photo save broken on API 24–28.** `RELATIVE_PATH` is an API 29 column, and `WRITE_EXTERNAL_STORAGE` is never requested | `GalleryRepositoryImpl.writeNewPhoto`, `MainActivity` | Every capture fails on Android 7–9 |

---

## 3. Target design

### 3.1 Shape: recipe → acquire → process → encode → commit

```
 Shutter
   │  CaptureRecipe (built by ViewModel from mode + settings)
   ▼
 CaptureCoordinator  (app-scoped; SupervisorJob; doc 04 owns the lifetimes)
   │
   ├─(0) ADMIT     reserve memory permits for the recipe (§3.5); none free → shutter shows "Processing…"
   │
   ├─(1) ACQUIRE   take the acquisition lease from the controller (doc 02/04)
   │       CameraDevicePort.acquire(jobId, gen, plan) → AcquisitionHandle   (§3.2.3)
   │       → frames as JPEG bytes + CaptureResult
   │       → AcquisitionQuiescent(jobId) releases the lease ⇒ shutter re-enabled HERE
   │
   ├─(2) PROCESS   processingDispatcher = Default.limitedParallelism(2); models via ModelHost (doc 04 §3)
   │       stages: decode → [merge] → [ml] → [bokeh] → [superRes] → [filter]
   │
   ├─(3) ENCODE    zero encodes (passthrough, §3.2.4) or one, EXIF copied from the reference frame (§3.4)
   │
   └─(4) COMMIT    pending item → write → publish (§3.4); permits released in finally
           updates CaptureCoordinator.jobs (doc 01 §4.4)
```

```kotlin
data class CaptureRecipe(
    val frames: List<FrameSpec>,          // per-frame EV / exposure / same-settings
    val merge: Merge?,                    // null | HdrFusion | NightMedian
    val stages: List<Stage>,              // Denoise, Portrait(intensity), SuperRes, Filter(profile)
    val sceneDetect: Boolean = true,
)
// Built per mode, so every mode gets the same post stages (fixes P12):
//   PHOTO   -> frames=[same], stages=[SuperRes?, Filter?]
//   HDR     -> frames=[ev-, ev0, ev+], merge=HdrFusion, stages=[Filter?]
//   NIGHT   -> frames=[same × n], merge=NightMedian, stages=[Denoise?, Filter?]
//   PORTRAIT-> frames=[same], stages=[Portrait(intensity), Filter?]
```

Recipes are plain data, so "mode X runs stages Y" is unit-testable, and Pro/RAW later become new recipes, not new
ViewModel functions.

### 3.2 Acquire

#### 3.2.1 Frames stay as bytes

Frames stay as JPEG `ByteArray`s (~4 MB each) until processing. No MediaStore round trip, no decode
on the camera thread (fixes P4, P6). Each frame keeps its `TotalCaptureResult` for EXIF and exposure.
Night (same settings for every frame) uses one `captureBurst`, so frames come back as close together
as the sensor allows.

#### 3.2.2 HDR brackets: two separate algorithms

The port picks one from `SessionInfo.capabilities`. Both target ±2 EV around the metered exposure,
and both log the EV they actually achieved.

**A. Manual-sensor burst** (needs `MANUAL_SENSOR` and `READ_SENSOR_SETTINGS`):
1. Meter: take `SENSOR_EXPOSURE_TIME` (t) and `SENSOR_SENSITIVITY` (iso) from the latest preview
   `TotalCaptureResult`. If that result is older than 500 ms, or the AE state is `SEARCHING`, wait for
   the next result with AE `CONVERGED`/`FLASH_REQUIRED` (cap 800 ms); if none, fall back to algorithm B.
2. For each bracket compute the target exposure product `t × iso × 2^ev`, then split it:
   - exposure time first, clamped to `SENSOR_INFO_EXPOSURE_TIME_RANGE` and to a motion-blur cap
     (1/15 s handheld; HIGH tier with OIS 1/8 s);
   - the remainder goes to sensitivity, clamped to `SENSOR_INFO_SENSITIVITY_RANGE`;
   - frame duration ≥ exposure time, within `SENSOR_INFO_MAX_FRAME_DURATION`.
3. The achieved EV is `log2(t'·iso' / (t·iso))`. If either bracket achieves less than ±1 EV after
   clamping, the scene doesn't need (or can't get) HDR from this sensor: capture `[ev0]` only and log it.
4. Submit one `captureBurst` with `CONTROL_AE_MODE_OFF` on all three requests. Nothing has to converge,
   because the exposure is set explicitly on every request.

**B. AE-compensation, sequential** (everything else, including LIMITED/LEGACY):
1. Steps come from EV, not index: `steps = round(ev / CONTROL_AE_COMPENSATION_STEP)`.
2. Clamp **symmetrically**: if `base ± steps` leaves `CONTROL_AE_COMPENSATION_RANGE`, shrink `steps`
   for both brackets until both fit (an uneven bracket breaks the fusion weights).
3. For each bracket, in order ev−, ev0, ev+: set compensation on the repeating request, wait until a
   result for that request reports AE `CONVERGED` **and** carries the new compensation value (cap 800 ms;
   on timeout use the frame anyway and log `aeTimeout`), then issue one still request with the same
   compensation. This is sequential on purpose: a single burst with different compensation values gives
   AE no time to converge for each one.
4. AE lock is released before bracketing (a locked AE ignores compensation) and restored after.

*Tests:* EV→steps for 1/2, 1/3, 1/6; symmetric clamp at both range limits; exposure-time clamping with
the motion cap; stale/missing preview result → fallback B; AE timeout path.

#### 3.2.3 Acquisition protocol (cancellation that actually stops Camera2)

A coroutine timeout cancels the coroutine, not the HAL. So acquisition is a small protocol owned by the
port, run on the camera dispatcher:

1. **Identity.** Every acquisition has a `jobId` and the session `gen` it was started on. The port
   refuses an `acquire` whose `gen` isn't the current one.
2. **One permanent image listener per session.** It acquires and **closes every `Image` straight away**,
   copying the bytes out. It never changes per shot, so the reader can't fill up with unread images.
3. **Per-frame matching.** Each request is tagged (`setTag(FrameTag(jobId, index))`). `onCaptureStarted`
   records `timestamp → FrameTag`. An image is delivered to a job only if its timestamp maps to a tag of
   that job **and** the job is still active. An image that arrives before its `onCaptureStarted` is held in a
   small bounded buffer (≤ 4, oldest dropped) until it's matched or evicted.
4. **Timeout.** `frames × 1.5 s + 1 s`, measured from submit. On timeout, session loss or cancellation:
   mark the job cancelled (its late images are now dropped and closed by rule 3), call
   `session.abortCaptures()` if any of its requests is still in flight, and re-issue the repeating request
   (abort also clears it).
5. **Quiescence.** The handle's `quiescent` completes only when every request of the job has reached a
   terminal callback (`onCaptureCompleted` / `onCaptureFailed` / `onCaptureSequenceAborted`) or the abort
   has returned and `onCaptureSequenceAborted`/`onReady` arrived. Only then does the controller get
   `AcquisitionQuiescent(jobId)` and accept another acquisition (doc 02 §3.2 rule 3).
6. **Idempotent cleanup.** Cancelling twice, a timeout racing a completion, or a partial burst (frame 3 of 6
   failed) all run the same `finally`: drop the job's buffered bytes, release the lease once.
7. **Partial bursts.** Night with ≥ 3 frames acquired may continue with what it has; HDR needs all three
   (or falls back to the ev0 frame alone).

*Tests (JVM, `FakeCameraDevice`):* timeout halfway through a 6-frame burst → all images closed, late frames
of that job never reach the next job, `AcquisitionQuiescent` before the shutter is re-enabled; image before
`onCaptureStarted`; duplicated callback; abort racing completion.

#### 3.2.4 Plain Photo passthrough and orientation

A Photo with no stages writes the HAL JPEG bytes as they are: no decode, no re-encode (fixes P3 for most
shots). Orientation rules:
- The still request sets `JPEG_ORIENTATION` (from sensor orientation + device rotation, mirrored for the
  front camera). HALs either rotate the pixels and write `Orientation = 1`, or keep the pixels and write the
  matching EXIF tag. **Passthrough keeps whatever the HAL wrote** and never adds a tag of its own, so the
  two cases can't be combined into a double rotation.
- The processed path decodes, applies the EXIF rotation to the pixels, and then writes `Orientation = 1`
  (§3.4).

*Tests (device, front + back, both portrait orientations):* passthrough file displays upright in the system
gallery and in `GalleryScreen`; EXIF orientation tag equals what the HAL wrote.

### 3.3 Process

**Budget model (whole process, not decoded frames only).** Per tier, from `ActivityManager.memoryClass`
(largeHeap) and a measured baseline:

```
budget = min(heapLimit, tierCap) − baseline − previewAndCamera − mlResident − headroom(15%)
```

- `baseline`: Java + native heap measured on the camera screen with no job running.
- `previewAndCamera`: ImageReader buffers (3 × max JPEG) + preview buffers.
- `mlResident`: models currently leased or cached (MiDaS ~63 MB mapped, MIRNet ~37 MB).
- Each recipe has an estimated working set (§3.5 table). A job is admitted only if its estimate fits the
  remaining budget. If even the cheapest fallback can't fit (one output bitmap), the job saves the
  reference JPEG as-is (passthrough) and reports `Degraded(memory)`.
- Bitmaps live in native/graphics memory on API 26+, so measurement uses `Debug.getNativeHeapAllocatedSize()`
  + Java heap + `dumpsys meminfo` graphics, on the vivo phone (HIGH) and one LOW device.

**Tiled Night merge** (fixes P5): keep the N frames as JPEG bytes. Align once on a ¼-scale luma (as
`NightMerge.alignFrames` does). For each 512×512 output tile, plus a margin of `maxShift + 8` px, decode just
that region from every frame with `BitmapRegionDecoder`, apply the frame's shift, take the median, write into
the output. Peak ≈ output (64 MB) + N × tile (≈ 1.5 MB each). `mergePixels` / `medianMerge` are reused per tile.

Quality contract for tiling:
- Margins cover the largest shift, so every output pixel sees the same frames as in the full-frame merge.
- Pixels with fewer than `ceil(N/2)` valid samples after shifting (frame edges) take the reference frame's pixel.
- Region decode is aligned to the JPEG MCU (16 px for 4:2:0) so chroma upsampling matches the full decode.
- **Reject the merge** and save the reference frame when: fewer than 3 frames were acquired, any shift hits
  the search radius (motion too large), or the median residual against the reference exceeds a threshold
  (ghosting). Rejection is logged and reported as `Degraded(merge)`.
- Validation before it replaces the current merge: synthetic fixtures (tiled == full-frame bit-exact without
  shifts, ≤ 1 LSB with shifts) and ≥ 20 real burst sets compared against the full-frame result for seams
  (gradient discontinuity at tile borders), ghosting and noise (flat-patch σ).

> Trade-off: `BitmapRegionDecoder` re-parses the entropy-coded data per region, ~1.5–2× the CPU of decoding
> each frame once. Acceptable: it runs after the shutter is re-enabled, and the alternative is OOM.

**Rules for the stages**
- Every stage is `suspend` and runs on the processing dispatcher. No stage is a plain function called
  from Main. `BokehBlur`, `SkinToneCorrection` and `NightMerge` get the same `withContext(Default)` as
  `HdrMerge` (fixes P1 right away, before the refactor).
- Proxies for ML and heuristics use `inSampleSize` decodes or come from the already-decoded frame (fixes P9).
- **SuperRes gate:** a heuristic, not evidence. Until benchmarked it runs only when the digital zoom factor
  ≥ 2.5× *and* the tier isn't LOW — below 2.5× the current 1600×1200 output has fewer pixels than the crop,
  so it can only lose detail (fixes P10). The gate is a setting, not a constant. The target version applies
  the model to the **crop region at native resolution** (50×50 input tiles with 8 px overlap, feathered
  seams; a 4× crop of 12 MP is ~0.75 MP ≈ 300 tiles). It ships only if it beats a Lanczos upscale of the same
  crop on fine-detail and artifact metrics (and by eye) at 2.5×, 4× and 8×, within the latency goal.
- **Fallback chain:** if a stage throws (OOM included), drop that stage and continue with its input. If merge
  fails or is rejected, save the reference frame. The user always gets *a* photo.

### 3.4 Encode + commit

- **Processed shot:** one `Bitmap.compress(JPEG, q)` into the pending item. Then EXIF is written with
  `ExifInterface` opened on a **seekable `"rw"` file descriptor of the pending item** (`ExifInterface(FileDescriptor)`
  supports `saveAttributes()` only for seekable fds; a stream does not). Copied from the reference frame's HAL
  EXIF: `DateTimeOriginal`, `ExposureTime`, `ISOSpeedRatings`, `FNumber`, `FocalLength`, `Make`, `Model`,
  `WhiteBalance`. Set `Orientation = 1` (pixels are already upright) and `Software = "RRR Camera"`.
  If the EXIF save throws, the photo is still published (metadata loss is logged, not fatal).
- **Pending, then publish, on every API level:**
  - API 29+: insert with `IS_PENDING = 1`, write, then `IS_PENDING = 0`. Any failure deletes the row.
  - API 24–28 (no `IS_PENDING`): write to a temp file in the app's cache dir, then move it into
    `DCIM/Camera` under a `.tmp` name, rename it to the final name (atomic on the same volume), and insert the
    MediaStore row with `DATA` = final path. The media scanner never sees a half-written `.jpg`. Needs
    `WRITE_EXTERNAL_STORAGE` (runtime permission on 23–28).
  - Intermediate frames (Phase 1 only, before in-memory frames exist) use the same pending items and are
    discarded, never published.
- **Startup sweep** (process start, before any job): delete our own pending `RRR_` rows (API 29+, query with
  pending included) and leftover temp / `.tmp` files. MediaStore would also expire stale pending rows after 7
  days on its own.
- The thumbnail is a downscaled copy of the processed bitmap, so the gallery button updates without a MediaStore read.

*Tests (device):* inject a failure at each step (insert, write, EXIF, publish) on API 29+ and an API 28
emulator → no public item, no temp/pending leftovers; EXIF fields present on processed and passthrough shots.

### 3.5 Concurrency and the shutter

```
time ─────────────────────────────────────────────────────────────►
shot 1:  [acquire]─[process.........]─[encode]─[commit]
shot 2:            [acquire]─[process.........]─[encode]─[commit]
                   ▲ shutter re-enabled once acquire is quiescent and shot 2's permits are free
```

- **Admission is by memory, not queue length.** The coordinator holds a weighted semaphore sized to the §3.3
  budget (in MB). Each job reserves its recipe's estimated working set *before* acquiring, and releases it in
  `finally`. A job that can't get its permits waits; the shutter shows "Processing…". This bounds the total
  memory of queued **and** running jobs, including their intermediates.

  | Recipe | Estimate (16 MP) |
  |---|---|
  | Plain passthrough | ~5 MB (bytes only) |
  | Photo + filter / SuperRes | ~140 MB (decode + output) |
  | Portrait | ~200 MB (decode + blur buffers + mask/depth) |
  | HDR (3 frames, full-frame fuse) | ~260 MB |
  | Night tiled (N frames) | ~70 MB + N × 5 MB |

  Estimates scale with `width × height`, and are replaced by measured peaks after Phase 5.
- No more than `limitedParallelism(2)` jobs hold decoded frames at once, whatever the permits allow.
- The coordinator is **app-scoped**, not `viewModelScope`, so leaving the camera screen or a config change
  doesn't kill a Night merge (fixes P11). If the process dies, an unfinished job is lost (doc 01 §1, best effort).
- `isCapturing` splits into `isAcquiring` (blocks flip/mode/gallery, doc 02) and per-job state in
  `CaptureCoordinator.jobs` (doc 01 §4.4: spinner, last thumbnail, unacknowledged failure).

### 3.6 Video

**Publication per API level** (the API check is about `IS_PENDING`, not about `setOutputFile(fd)`):
- **API 29+:** insert a `video/mp4` row with `IS_PENDING = 1`, open its `ParcelFileDescriptor`, record with
  `MediaRecorder.setOutputFile(fd)`. The row stays hidden while recording. On success, `IS_PENDING = 0`.
- **API 24–28:** record to a temp file in the app's cache dir. On success, move it into `DCIM/Camera` as
  `.tmp`, rename, insert the row (as photos, §3.4). Copy and rename run on IO. Never record straight into a
  public path on these versions, because nothing can hide it until it's finished.
- **Every API level:** if `stop()` throws (clip too short, encoder error) or publishing fails, delete the
  pending row / temp file. The recorder is always `reset()` + `release()`d.

**`RecordingResult`** — `stopRecording(gen)` completes only after all of this, in order:
1. `MediaRecorder.stop()` returned or threw (on IO; it can block for hundreds of ms while it writes the moov atom).
2. The recorder is reset and released.
3. The output is published (`Saved(uri)`) or deleted (`Discarded(reason)`) / `Failed(error)`.
4. Recording state is reset.

The controller stays in `Draining` until this result is posted (doc 02 §3.2 rule 3, doc 04 §4), and only then
closes or reconfigures the session. So backgrounding, navigation, a flip or `onDisconnected` during recording
all save the clip first. Because the UI reads "Recording" only from the session state, a failed stop can't
leave it stuck.

*Tests:* stop throws → pending row deleted, state not Recording; background during finalise (device check);
API 28 emulator publication.

Later: switch to `MediaCodec` + `MediaMuxer` when pause/resume, live bitrate or timestamp-accurate
stabilisation is needed. `MediaRecorder` is fine for what the app does today.

---

## 4. Trade-offs

| Decision | Chosen | Alternative | Why |
|---|---|---|---|
| Frame format for multi-frame | JPEG bytes + region decode | `YUV_420_888` ImageReader | YUV skips the HAL's lossy encode and decode cost, but needs an extra stream (session combos on LIMITED devices), YUV→RGB code and ~24 MB per frame held. JPEG keeps the session shape simple. Revisit for Pro/RAW and for quality work on Night |
| Where intermediate frames live | Memory (`ByteArray`) | App-private cache files | ~4 MB × 6 fits easily. Use files only if Night goes past ~12 frames |
| Plain photo | HAL JPEG passthrough | Always decode to make the upright bitmap | Passthrough keeps EXIF and quality and is the fastest. We trust the HAL's own orientation handling, which every gallery app respects |
| Processing scope | App-scoped coroutine | WorkManager / foreground service | Inputs are in-memory buffers of hundreds of MB, and serialising them for WorkManager costs more than the risk. A short foreground-service promotion only if users report losing Night shots when they switch apps |
| HDR bracketing | Manual-sensor burst when available, AE-compensation sequential otherwise | One burst with mixed EV compensation | A mixed-compensation burst gives AE no time to converge per frame. Manual exposure gives real stops where the sensor allows; sequential AE keeps LIMITED/LEGACY working |
| Admission control | Weighted memory permits | Channel capacity per tier | Queue length says nothing about a Night job vs a passthrough; permits bound queued + running memory together |
| Parallelism | 2 processing threads, native threads per model per tier | All cores | Leaves CPU for the preview + Compose + camera thread. Coroutine parallelism does not cap LiteRT's own threads, so those are set separately (doc 04 §3) |
| Night merge memory | Tiled, behind a validation gate | Keep full-frame with fewer frames | Tiling keeps the frame count a quality choice, not a memory limit — but only once it matches full-frame quality |
| Older-API publication | Temp file + rename + insert | Write straight into DCIM | No `IS_PENDING` before API 29, so the only way to keep incomplete files out of the gallery is to not create them there |

---

## 5. Testing

- **Pure / JVM:** recipe builder per mode. EV→steps conversion and symmetric clamping (1/2, 1/3, 1/6). Manual
  exposure split with clamping. Frame matcher (late frame of a cancelled job, image before start, bounded
  buffer). Tile iterator covering the frame exactly once with correct margins. Tiled median == full-frame
  median on a synthetic image (reuses the `NightMergeTest` fixtures). SuperRes gate thresholds. Weighted
  permits (a Night job blocks while a Portrait holds the budget; permits return after failure/cancel).
  `inSampleSize` choice.
- **Coordinator + `FakeCameraDevice`:** §3.2.3 cases. A stage throwing → fallback saves the reference frame.
  Session lost mid-burst → `Failed`, with no MediaStore rows left behind.
- **Instrumented (device):** a passthrough photo has HAL EXIF (`ExposureTime` present). No `RRR_HDR_UNDER` /
  `RRR_NIGHT_n` row is ever visible in MediaStore during a burst (query in a loop while capturing). Record 60 s
  of 4K → stop → no main-thread block > 100 ms (StrictMode + a `Choreographer` frame-time check). §3.4/§3.6
  failure injection on API 29+ and an API 28 emulator.
- **Benchmarks:** Macrobenchmark for shutter→saved and shutter→next-shutter per mode on the vivo test phone +
  one LOW-tier device. Record peak native + Java heap + graphics per mode. SuperRes vs Lanczos.

---

## 6. Migration (small fixes first, then the structure)

Tracked step by step in [../PLAN_DESIGN_REVIEW_FIXES.md](../PLAN_DESIGN_REVIEW_FIXES.md).

1. **Quick wins, no redesign:** `NightMerge`, `BokehBlur`, `SkinToneCorrection` on `Default` (P1). Video
   stop + copy on IO (P2). `inSampleSize` for the AutoHDR proxy and scene detection (P9). Per-frame timeout
   with a permanent listener and timestamp matching (P8). SuperRes gate ≥ 2.5× (P10). Model mutex (P13).
   Pending-then-publish on every API level, including API 24–28 photos (P4, P14).
2. Decode off the camera thread (P6).
3. In-memory frames for HDR/Night: no gallery round trip at all (P4).
4. Passthrough path + EXIF copy (P3).
5. `CaptureRecipe` + `CaptureCoordinator`, app-scoped, with weighted permits (P11, P12).
6. Acquisition protocol for bursts + the two HDR algorithms (P7).
7. Tiled Night merge with the budget model, after validation (P5).
8. Record video straight into the pending MediaStore row on API 29+ (P2, the full fix).

Each step gets its own commit and the device checks from §5.

---

## 7. Revisit as the app grows

- **RAW / DNG** (there's already a `RawSetting` in the UI): add a `RAW_SENSOR` stream + `DngCreator`
  as a recipe output. Needs `RAW` capability and a session-shape change (doc 02).
- **Zero-shutter-lag**: a ring buffer of the last N YUV/PRIVATE frames, with `TEMPLATE_ZERO_SHUTTER_LAG`
  and reprocessing. This is the next big step for shutter latency, once the pipeline is recipe-based.
- **GPU processing** (RenderScript is gone): FilterRenderer/BokehBlur on AGSL/OpenGL ES or a
  Vulkan compute path would be 10–50× faster than CPU `IntArray` loops. Worth it once
  Portrait/Night times are measured as the main complaint.
- **Live preview filters**: needs an OpenGL preview path (SurfaceTexture → GL → display), which
  replaces TextureView's matrix transform.
- **Vendor/Extensions** (`CameraExtensionSession`): OEM Night/HDR/Bokeh could outperform ours on
  HIGH devices. It's a recipe that skips our merge entirely.
