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
- [ ] **V3 Quality.**
  - V3.1 Bitrate per resolution and codec, matched to the stock camera's clips (measure first).
  - V3.2 Audio: 48 kHz, stereo where the mic allows, 192 kbit/s.
  - V3.3 Request tuning while recording: continuous-video AF, high-quality noise reduction and edge where the HAL supports them at the frame rate, video stabilization (check it's really on).
  - V3.4 Device check: record the same scene with stock and rrr at each resolution; compare resolution, fps, bitrate, sharpness, noise and audio.

**Gate:** V1 controls at identical y in Photo and Video; V2 picker matches the probe on back and front cameras; V3 clips at least as sharp and clean as stock at the same resolution.

## Change log
- 2026-11-12 — V1 and V2 done and checked on the vivo (positions identical; back and front both offer 1080p / 2K / 4K at 30 fps — the vivo gives other apps no 60 fps).
