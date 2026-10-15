# RRR Camera — Capture pipeline

Status: proposal, 2026-10-15. Covers everything from the shutter press to the file in
MediaStore: frame acquisition, multi-frame processing, ML stages, encoding, saving, and video.
Related: [01-app-architecture.md](01-app-architecture.md), [02-camera-session-lifecycle.md](02-camera-session-lifecycle.md).

---

## 1. Requirements

**Functional**
- Modes: Photo (+ optional LUT filter, + super-res when the zoom is a pure digital crop),
  HDR ON/AUTO (3-frame bracket + exposure fusion), Night (N-frame align + median + optional
  MIRNet denoise), Portrait (segmentation + MiDaS depth → graduated bokeh, skin protection),
  Video (H.265 + AAC).
- Timer, AE/AF lock and manual focus carried into the still request.
- Scene suggestion after a shot (Night / Portrait).
- Output: upright JPEG in `DCIM/Camera`, `RRR_` prefix, visible to the system gallery.

**Non-functional**

| Metric | Target | Notes |
|---|---|---|
| Shutter → plain photo saved | ≤ 600 ms (MID tier) | Thumbnail placeholder shows immediately |
| Shutter → next shutter (plain) | ≤ 300 ms | Processing must not block the next capture |
| HDR / Night end-to-end | ≤ 3 s / ≤ 4 s (6 frames) | User holds still only for the *capture* part, not the processing |
| Main-thread work per shot | < 16 ms | No ANR (Android's limit is 5 s, but jank starts at 16 ms) |
| Peak heap per job | ≤ 256 MB on HIGH, ≤ 128 MB on LOW | `largeHeap` is on, but OEMs cap it at 256–512 MB |
| Image quality | ≤ 1 JPEG re-encode after the HAL's own encode. EXIF kept | |

**Assumptions**
- 12–16 MP back sensors (`MAX_JPEG_PIXELS = 16 MP`). A 16 MP ARGB_8888 bitmap = **64 MB**.
  An `IntArray` copy of it = another 64 MB.
- JPEG from the HAL is ~3–5 MB.
- One capture job at a time is enough for capture. Processing may overlap with the next capture.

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
| P3 | **Up to 3 JPEG generations + EXIF loss.** The HAL's JPEG is decoded and re-encoded even for a plain photo. The HAL EXIF (time, exposure, ISO, focal length, make/model) is dropped because `Bitmap.compress` writes none | [CameraRepositoryImpl.kt:114](../../app/src/main/kotlin/com/rrrcamera/app/data/repository/CameraRepositoryImpl.kt#L114), `GalleryRepositoryImpl.writeNewPhoto` | Visible quality loss at q < 95, ~150–300 ms extra per shot, and photos sort by "date added" with no camera metadata |
| P4 | **Intermediate frames go through the public gallery.** Each HDR bracket and each Night frame is inserted into MediaStore (without `IS_PENDING`), read back, then deleted | `CaptureHdrUseCase`, `CaptureNightUseCase` | Burst frames flash up in Google Photos and can get backed up. N × (encode + write + read + decode). If the process is killed mid-job, orphan `RRR_NIGHT_*` files are left behind |
| P5 | **Night peak memory.** N full-res bitmaps are decoded at once, then N `IntArray` copies, then aligned copies | `CaptureNightUseCase`, `NightMerge.merge` | 6 frames × 16 MP: 384 MB of bitmaps alone. A known OOM source (the code comments say so) |
| P6 | **JPEG decode runs on the camera HandlerThread** | [CameraEngine.kt:557](../../app/src/main/kotlin/com/rrrcamera/app/camera/CameraEngine.kt#L557) | Blocks capture callbacks, the AE-lock callback and the next frame's `onCaptureStarted` for ~100–250 ms |
| P7 | **Bursts are sequential single requests.** HDR uses `setExposureCompensation` + a fixed `delay(400)` per bracket. Night uses N back-to-back `captureSingleFrame` calls | [CaptureHdrUseCase.kt:83](../../app/src/main/kotlin/com/rrrcamera/app/domain/usecase/CaptureHdrUseCase.kt#L83) | Longer hold-still time, so more motion between frames. 400 ms may be too short or too long depending on the device. The ±4 *index* bracket is ±1.33 EV on a 1/3-step device but only ±0.67 EV on a 1/6-step one |
| P8 | **No capture timeout.** If the HAL never delivers an image whose timestamp matches, `captureSingleFrame` waits forever, and `isCapturing` stays true with the shutter dead | `captureSingleFrame` | Stuck shutter until the app restarts |
| P9 | **Full-res decodes just to make thumbnails/proxies.** AutoHDR decodes 16 MP to build a 160×160 proxy. DetectScene decodes 16 MP for a 256² model, after *every* shot | `CaptureAutoHdrUseCase.readProxyPixels`, `DetectSceneUseCase` | ~64 MB + ~200 ms of waste per shot. `inSampleSize` would give the same input at 1/16 the cost |
| P10 | **Super-res lowers resolution at low digital zoom.** It downscales the shot to 400×300, then upscales ×4 to a 1600×1200 output (1.9 MP) | [SuperResEngine.kt](../../app/src/main/kotlin/com/rrrcamera/app/ml/SuperResEngine.kt) class doc | At 1.5×–2.5× digital zoom on 12 MP, the crop still has 2–5 MP of real detail, so the saved photo is *worse* than not upscaling at all |
| P11 | **Processing is bound to `viewModelScope` and blocks the shutter.** `isCapturing` covers capture + processing + save | `CameraViewModel.capturePhoto` | Can't take the next shot until the Night denoise finishes. Leaving the screen can cancel the job |
| P12 | **Filters are skipped for HDR / Night / Portrait.** There's no common "post" stage | `CameraViewModel.capturePhoto` comment | The feature works inconsistently across modes |

---

## 3. Target design

### 3.1 Shape: recipe → acquire → process → encode → commit

```
 Shutter
   │  CaptureRecipe (built by ViewModel from mode + settings)
   ▼
 CaptureCoordinator  (app-scoped; SupervisorJob + Dispatchers.Default)
   │
   ├─(1) ACQUIRE   on camera dispatcher, session must be Active(Idle) → set Capturing (doc 02)
   │       CameraDevicePort.captureBurst(requests) → List<Frame(jpegBytes, captureResult)>
   │       withTimeout(frames × 1.5 s + 1 s)
   │       → release Capturing  ⇒ shutter re-enabled HERE, preview keeps running
   │
   ├─(2) PROCESS   Dispatchers.Default.limitedParallelism(2), per-tier memory budget
   │       stages: decode → [merge] → [ml] → [bokeh] → [superRes] → [filter]
   │
   ├─(3) ENCODE    one JPEG encode (or zero: passthrough), EXIF copied from the reference frame
   │
   └─(4) COMMIT    MediaStore insert with IS_PENDING=1 → write → IS_PENDING=0  (IO)
           emits CaptureEvent.Saved(uri, thumbnail) / Failed(reason)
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

- **`captureBurst`, not N × `capture`.** All frame requests go to the HAL in one call, so the frames
  come back as close together as the sensor allows. For Night this means less hand motion between frames.
- **HDR brackets**, in order of preference:
  1. If `REQUEST_AVAILABLE_CAPABILITIES` has `MANUAL_SENSOR`: read the metered
     `SENSOR_EXPOSURE_TIME` / `SENSOR_SENSITIVITY` from the latest preview `CaptureResult`, then
     burst with AE off at ×0.25 / ×1 / ×4 exposure time (±2 EV, real stops on every device).
  2. Otherwise, EV-comp brackets in **EV, not index**: `steps = round(evTarget / exposureStep)`.
     Wait for `CONTROL_AE_STATE == CONVERGED` (with a 600 ms cap) instead of a fixed `delay(400)`.
     This fixes P7.
- **Frames stay as JPEG bytes** (`ByteArray`, ~4 MB each) until processing. No MediaStore round trip,
  no decode on the camera thread (fixes P4, P6). The `CaptureResult` is kept for EXIF and for
  exposure values.
- **Timeout + cancellation:** `withTimeout`. On timeout or session loss, return `Failed(Timeout)` and
  release `Capturing` (fixes P8). Doc 02's `Draining` waits on this job.
- **Plain Photo with no stages = passthrough:** HAL JPEG bytes → MediaStore directly. If the HAL
  physically rotated the pixels or tagged EXIF orientation, keep its tag as it is. No decode and no re-encode.
  This is the common case and becomes the fastest path (fixes P3 for most shots).

### 3.3 Process

**Memory budget** (from `DeviceCapability` tier + `ActivityManager.memoryClass`):

| Tier | Max decoded full-res frames at once | Night strategy |
|---|---|---|
| HIGH | 4 | Full-frame align on a ¼-scale luma, then **tiled median** |
| MID | 2 | Tiled median |
| LOW | 1 | Tiled median, frame count capped at 4, no Denoise |

**Tiled merge** (fixes P5): keep the N frames as JPEG bytes. For each 512×512 tile (plus the
alignment margin), decode just that region from every frame with `BitmapRegionDecoder`, apply the
per-frame shift (computed once from downscaled luma, as `NightMerge.alignFrames` already does),
median, and write into the output. Peak ≈ output (64 MB) + N × tile (≈ 1 MB each). The existing
`mergePixels` / `medianMerge` pure functions are reused per tile, so their tests stay valid.

> Trade-off: `BitmapRegionDecoder` on JPEG re-parses the entropy-coded data per region, which is
> ~1.5–2× slower in total CPU than decoding each frame once. That's acceptable: it runs after the
> shutter is re-enabled, and the alternative is OOM.

**Rules for the stages**
- Every stage is `suspend` and runs on the processing dispatcher. No stage may be a plain
  function called from Main. `BokehBlur`, `SkinToneCorrection` and `NightMerge` get the same
  `withContext(Default)` wrapper as `HdrMerge` (fixes P1 right away, before the refactor).
- Proxies for ML and heuristics use `inSampleSize` decodes, or are taken from the already-decoded
  frame (fixes P9). Scene detection takes the 256² proxy the pipeline already made, so it never
  re-reads the saved file.
- **SuperRes gate:** run only when the digital zoom factor ≥ 2.5× *and* the tier is not LOW. Apply it to the
  **crop region at native resolution** (tile the crop with 50×50 inputs, which is bounded because a 4×
  crop of 12 MP is only ~0.75 MP ≈ 300 tiles), or fall back to bicubic. Never output fewer pixels than
  the crop actually contains (fixes P10).
- **Fallback chain:** if a stage throws (OOM included), drop that stage and continue with its input. If
  merge fails, save the reference frame. The user always gets *a* photo. (Today's
  behaviour of "keep the normal frame" is preserved, just without the gallery dance.)

### 3.4 Encode + commit

- One `Bitmap.compress(JPEG, q)` per processed shot. Then write EXIF with `ExifInterface` on the
  pending file descriptor, copying `DateTimeOriginal`, `ExposureTime`, `ISOSpeedRatings`, `FNumber`,
  `FocalLength`, `Make`, `Model` from the reference frame's HAL EXIF. Set `Orientation = NORMAL`
  (pixels are already upright) and add `Software = "RRR Camera"`.
- MediaStore: insert with `IS_PENDING = 1`, write, set `IS_PENDING = 0` (API 29+). On API 24–28,
  write to a temp file, then insert it. A crash leaves at most one pending row, which MediaStore cleans up
  itself after 7 days. On next app start, delete our own pending `RRR_` rows.
- Emit `Saved(uri, thumbnail)`. The thumbnail is a downscaled copy of the processed bitmap, so the
  gallery button updates without a MediaStore read.

### 3.5 Concurrency and the shutter

```
time ─────────────────────────────────────────────────────────────►
shot 1:  [acquire]─[process.........]─[encode]─[commit]
shot 2:            [acquire]─[process.........]─[encode]─[commit]
                   ▲ shutter re-enabled as soon as acquire ends
```

- `CaptureCoordinator` holds a `Channel<Job>(capacity = tier.maxQueued)` (HIGH 3, MID 2, LOW 1).
  When the queue is full, the shutter is disabled and shows "Processing…". This is the backpressure that keeps
  memory bounded.
- The coordinator is **app-scoped**, not `viewModelScope`, so leaving the camera screen or a config
  change doesn't kill a Night merge (fixes P11). If the process dies, an unfinished job is lost.
  That's accepted (see trade-offs).
- `isCapturing` splits into `isAcquiring` (blocks flip/mode/gallery, doc 02) and
  `pendingJobs: Int` (shows the spinner on the thumbnail).

### 3.6 Video

- **Record straight into MediaStore**: insert a `video/mp4` row with `IS_PENDING = 1`, open its
  `ParcelFileDescriptor`, `MediaRecorder.setOutputFile(fd)` (API 26+). On stop, set `IS_PENDING = 0`.
  No cache file, no copy (fixes P2). On API 24–25, keep the cache file + copy, but on `Dispatchers.IO`.
- `stop()` runs on IO. `MediaRecorder.stop()` can block for several hundred ms while it finalises the
  moov atom.
- If the clip is too short (`stop()` throws), delete the pending row.
- Lifecycle interaction (doc 02): `Draining` calls `stopRecording` before any close, so backgrounding
  saves the clip instead of losing it.
- Later: switch to `MediaCodec` + `MediaMuxer` when pause/resume, live bitrate or
  timestamp-accurate stabilisation is needed. `MediaRecorder` is fine for what the app does today.

---

## 4. Trade-offs

| Decision | Chosen | Alternative | Why |
|---|---|---|---|
| Frame format for multi-frame | JPEG bytes + region decode | `YUV_420_888` ImageReader | YUV skips the HAL's lossy encode and decode cost, but needs an extra stream (session combos on LIMITED devices), YUV→RGB code and ~24 MB per frame held. JPEG keeps the session shape simple. Revisit for Pro/RAW and for quality work on Night |
| Where intermediate frames live | Memory (`ByteArray`) | App-private cache files | ~4 MB × 6 fits easily. Use files only if Night goes past ~12 frames |
| Plain photo | HAL JPEG passthrough | Always decode to make the upright bitmap | Passthrough keeps EXIF and quality and is the fastest. The cost: we trust the HAL's EXIF orientation, which every gallery app respects |
| Processing scope | App-scoped coroutine | WorkManager / foreground service | Inputs are in-memory buffers of hundreds of MB, and serialising them for WorkManager costs more than the risk. A short foreground-service promotion only if users report losing Night shots when they switch apps |
| HDR bracketing | Manual-sensor burst when available, EV + AE-converged otherwise | Always EV comp | Manual exposure gives real, device-independent stops. Falling back keeps LIMITED/LEGACY devices working |
| Parallelism | 2 processing threads | All cores | Leaves CPU for the preview + Compose + camera thread. LiteRT already uses 4 threads internally |
| Night merge memory | Tiled | Keep full-frame with fewer frames | Tiling keeps the frame count a quality choice, not a memory limit |

---

## 5. Testing

- **Pure / JVM:** recipe builder per mode. EV→index conversion for 1/2, 1/3 and 1/6 steps. Tile
  iterator covering the frame exactly once with correct margins. Tiled median == full-frame median
  on a synthetic image (reuses the `NightMergeTest` fixtures). SuperRes gate thresholds.
  Queue backpressure (full queue → shutter disabled).
- **Coordinator + `FakeCameraDevice`:** timeout releases `Capturing`. A stage throwing → fallback
  saves the reference frame. Session lost mid-burst → `Failed`, with no MediaStore rows left behind.
- **Instrumented (device):** a passthrough photo has HAL EXIF (`ExposureTime` present). No `RRR_HDR_UNDER`
  / `RRR_NIGHT_n` row is ever visible in MediaStore during a burst (query in a loop while
  capturing). Record 60 s of 4K → stop → no main-thread block > 100 ms (StrictMode + a
  `Choreographer` frame-time check).
- **Benchmarks:** Macrobenchmark for shutter→saved and shutter→next-shutter per mode on the vivo
  test phone + one LOW-tier device. Record peak `Debug.getNativeHeapAllocatedSize()` +
  Java heap per mode.

---

## 6. Migration (small fixes first, then the structure)

1. **Quick wins, no redesign:** wrap `NightMerge.merge`, `BokehBlur.apply` and `SkinToneCorrection`
   in `withContext(Default)` (P1). Move `VideoRecorder.stop()` to IO (P2). Use `inSampleSize` for the AutoHDR proxy and
   scene detection (P9). Add `withTimeout` on `captureSingleFrame` (P8). Gate SuperRes at ≥ 2.5× (P10).
2. Decode on IO, not the camera thread (P6).
3. In-memory frames for HDR/Night: no gallery round trip, a single commit with `IS_PENDING` (P4).
4. Passthrough path + EXIF copy (P3).
5. `CaptureRecipe` + `CaptureCoordinator`, app-scoped, with the queue (P11, P12).
6. `captureBurst` + manual-sensor / AE-converged HDR (P7).
7. Tiled Night merge with tier budgets (P5).
8. Record video straight into MediaStore (P2, the full fix).

Each step gets its own commit and the device checks from §5. Step 1 alone removes both ANR
risks.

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
