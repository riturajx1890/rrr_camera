# Plan — Video

Status: in progress, 2026-11-12. Owner asked: (1) the UI misaligns when switching to Video, (2) options
1080p / 2K / 4K and 30 / 60 fps only where supported, (3) good-quality video.

---

## Step 1 — 5W + H

| | |
|---|---|
| **What** | Video mode looks like the other modes; the picker offers only what the camera can record; recordings match the stock camera's quality |
| **Why** | Every control jumped when switching Photo ↔ Video; the picker offered 720p/1080p/4K and 30/60 regardless of support and silently recorded something smaller; 1080p was encoded at 10 Mbit/s (stock ≈ 16–20) |
| **Where** | `CameraScreen` (layout), `VideoOptions` + `DeviceCameraCache` (capabilities), `CameraRepositoryImpl` (effective settings), `VideoResolutionPicker`, `VideoRecorder` (bitrate, audio), `CameraEngine` (video request tuning) |
| **Who / How** | Owner signs off by eye; device check on the vivo: same control positions in every mode, picker contents per camera, recorded clips' real resolution / fps / bitrate against the stock camera |

## Step 2 — Evidence

- **V1 layout:** Video had its own layout: zoom chips at y≈1512 (Photo ≈1355), mode labels at ≈1600 on top of the picture (Photo ≈1562 on black), shutter row over the picture (vivo screenshots 2026-11-12).
- **V2 options:** `VideoResolutionPicker` listed HD/FHD/UHD and 30/60 fixed; `CameraEngine.bestVideoSize` quietly took the largest listed size not above the request.
- **vivo V2548 capabilities** (dumpsys media.camera): camera 0 AE target ranges 8–15, 10–15, 15, 24, 8–30, 30 — **no 60 fps for third-party apps**; high-speed (slow-motion) config 1920×1080 at 30–120 only.
- **V3 quality:** `VideoRecorder` bitrate 10 Mbit/s at ≤1080p, 20 at 1440p, 50 at 2160p (×2 above 30 fps); AAC 44.1 kHz / 128 kbit/s mono default.

## Step 3 — Plan

- [x] **V1 One layout for every mode.** Video uses the Photo layout; its 16:9 preview (full width, or narrower when it wouldn't fit — never cut off) runs on under the bottom panel, which turns translucent over it. Zoom, exposure/focus, mode bar and shutter sit at the same height in every mode.
- [x] **V2 Supported options only.** `VideoQuality` = 1080p / 2K (2560×1440) / 4K. At start-up `DeviceCameraCache` probes each camera: exact MediaRecorder size listed; per frame rate an AE range covering it, the size's minimum frame duration ≤ 1/fps, and an HEVC or AVC encoder accepting that size at that rate (`VideoOptions.probe`). The picker shows only those; a choice the current camera can't record falls back to the closest below (`VideoOptions.effective`), the user's own choice is kept for cameras that can. An old saved "720p" becomes 1080p.
  - [x] **V2.1 60 fps through the high-speed session** (owner: "my phone supports 60 fps"). The vivo's normal session stops at 30, but its *high-speed* configuration lists 1080p (and 720p) with ranges 60–120 and 60–240. `VideoOptions.highSpeedRange` picks a range starting at the chosen rate (fixed [60,60] if listed, else 60–120), so the sensor never runs slower than 60. The probe offers 60 when the normal session can't but this can (API 29+, encoder able). The engine records through `createConstrainedHighSpeedCaptureSession` (preview + encoder only, both at the video size; every repeating/one-off request goes through `repeatPreview`/`captureOnce`, which turn them into high-speed bursts so zoom, exposure and tap-to-focus keep working). MediaRecorder can't drop frames, so these clips go through `CodecRecording` (MediaCodec + MediaMuxer, `KEY_MAX_FPS_TO_ENCODER` = 60, AAC 48 kHz stereo timed on the camera's clock). On the vivo that means 1080p at 30/60; 2K and 4K stay at 30. Not yet checked on the device: the clip's real frame rate, audio sync, and preview during recording.
- [~] **V3 Quality.**
  - [x] V3.1 Bitrate (`VideoBitrate`): anchored on the stock camera's own clips — vivo 1080p30 is **H.264 at ~17 Mbit/s** (avc1; 16–19 across the owner's clips). rrr: H.264 18 / H.265 14 Mbit/s at 1080p30, × pixels^0.75 (2K ≈ ×1.5, 4K ≈ ×2.8), ×1.5 at 60 fps (was 10 / 20 / 50, ×2). Unit-tested.
  - [x] V3.2 Audio: stock is AAC **48 kHz stereo**; rrr was 44.1 kHz mono from the `MIC` source. Now `CAMCORDER` source, 2 channels, 48 kHz, 192 kbit/s.
  - [x] V3.3 Request tuning: video preview and recording now use `IspTuning.applyToVideo` — **continuous-video AF** (the photo AF mode had overridden TEMPLATE_RECORD's), **FAST** noise reduction and edge (HIGH_QUALITY may lower the frame rate), OIS following the stabilization toggle; a flash change keeps the video tuning.
  - [ ] V3.4 Device check with motion: the same moving scene with stock and rrr at 1080p and 4K — compare bitrate, sharpness, noise, focus smoothness and audio by eye/ear.

  *vivo 2026-11-12:* a 2K clip is H.265 (hvc1) with AAC 48 kHz, 2 channels — audio now matches stock. Static indoor scenes come out at 8–9 Mbit/s at 2K (old builds: 1–3 Mbit/s at 1080p): the encoder is variable-bitrate and spends up to the target only with motion, which is why V3.4 needs a moving scene.

**Gate:** V1 controls at identical y in Photo and Video; V2 picker matches the probe on back and front cameras; V3 clips at least as sharp and clean as stock at the same resolution.

## Change log
- 2026-11-12 — V1 and V2 done and checked on the vivo (positions identical; back and front both offer 1080p / 2K / 4K at 30 fps — the vivo gives other apps no 60 fps).
