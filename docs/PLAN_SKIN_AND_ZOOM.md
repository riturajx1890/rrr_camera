# Plan — Skin, faces and zoom

Status: proposal, 2026-11-08. Owner asked: "use ready-made ML that helps zoom, skin tone etc." (not our own
trained model). Tracked like the other plans: phases with exit gates, numbered steps, sign-off lines.

---

## Step 1 — 5W + H

| | |
|---|---|
| **What** | Faces exposed well, natural skin colour for every skin tone, skin that is clean but not plastic, and zoomed photos with real detail |
| **Why** | These are where stock cameras (vivo, Samsung, Pixel) visibly beat rrr today. rrr has no face awareness at all, and its zoom upscaler throws most of the photo's detail away (below) |
| **Where** | Camera2 face detection and metering (`CameraEngine`), a skin/face model (`ml/`), `CleanPhoto` (skin-aware tuning), `CapturePhotoUseCase` / Portrait, a new multi-frame zoom path |
| **When** | After Phase 5 of the design-review plan, or before it if the owner prefers |
| **Who** | Owner takes the reference photos (people, zoom) with the vivo stock camera and rrr; signs off by eye |
| **How (done)** | Side-by-side with the vivo stock camera on the same scenes: faces not darker, skin hue within a small ΔE of stock, no visible plastic skin, zoom detail (edge/text measures) at or above stock at 2x / 6x / 10x |

## Step 2 — Evidence (read-only)

- **No face awareness.** Nothing reads `STATISTICS_FACE_DETECT_MODE`; AE/AF regions come only from taps. Backlit faces are metered with the whole frame.
- **Skin code is Portrait-only.** `SkinToneCorrection` only stops the background blur from bleeding onto skin; its own doc says it never adjusts tone. Photo, HDR and Night treat skin like any other texture (same denoise, same sharpening).
- **Zoom upscaler loses detail.** `SuperResEngine` downscales the *whole photo* to 400×300, upscales ×4 to 1600×1200, and that is saved (its class doc says so). It runs from 2.5x digital zoom. Same failure class as MIRNet in Night, removed 2026-11-08 after it blurred every rrr Night photo.
- **Already available:** the burst + per-frame matching protocol (Phase 4.2), frame alignment (`NightMerge`), selfie segmentation (`selfie_segmenter.tflite`), MiDaS depth, LiteRT.

## Step 3 — Plan

### Phase S0 — Baseline (owner + Claude)
- [ ] S0.1 Owner takes the same scenes with stock and rrr: a person indoors (warm light), outdoors (shade), backlit by a window; zoom 2x, 6x, 10x on text/detail. Two people with different skin tones if possible.
- [ ] S0.2 Measure: face brightness, skin hue/chroma (mean Lab over the face), skin noise, text edge strength at each zoom. Write the numbers here.

**Gate:** numbers recorded; the gaps to close are clear.

### Phase S1 — Find faces (free, no model)
- [~] S1.1 Turn on Camera2 face detection (`STATISTICS_FACE_DETECT_MODE`, SIMPLE or FULL where offered). Every phone that supports it reports face rectangles in each preview result, with no model and no cost.
- [~] S1.2 Face metering: when a face is found and the user hasn't tapped, set AE/AF regions on the largest face. Backlit faces come out exposed.
- [x] S1.3 *(done in S2: the face count at the shutter; face boxes not needed so far)* Pass the face rectangles of the still into processing (for S2/S3). Fallback where the HAL has no face detection: a small face detector model on the still (MediaPipe Face Detector, ~1 MB).

*S1.1–S1.2 code done 2026-11-12:* FULL/SIMPLE face detection when the camera offers it and has AE regions; `FaceMeteringTracker` (largest face with score ≥ 50, padded 20 %, moves only past 15 % and at most every 300 ms, dropped after 500 ms unseen) sets AE and AF regions; a tap, lock or manual focus takes over and hands back. `FACE_METERING_ENABLED` in `CameraEngine` to compare without. JVM: `FaceMeteringTest` (8). **vivo check open:** `face metering:` log lines; a backlit face brighter than with it off.

**Gate:** backlit face is visibly better exposed than today on the vivo; no change on scenes without faces.

### Phase S2 — Skin mask (ready-made model)
- [x] S2.1 MediaPipe **selfie multiclass** segmenter (256×256; classes: face skin, body skin, hair, clothes, background — Apache 2.0). Runs on the decoded still at low resolution; the mask is upsampled with edges guided by the photo.
- [x] S2.2 Only when S1 found a face (no cost on other shots).

*S2 done 2026-11-12:* `SkinSegmenter` (LiteRT, model from storage.googleapis.com/mediapipe-models, sha256 c6748b12…e0e0; its metadata: input mean/std 127.5 → −1..1; labels background, hair, body-skin, face-skin, clothes, others). `SkinMask` turns the 256×256×6 output into skin / face-skin / hair maps (softmax if needed; unit-tested, 4 cases). Runs in Photo only when the camera saw a face at the shutter (`facesInView`). Debug builds save an overlay to `cache/skin_debug/` (skin green, hair red). **vivo gate passed:** front camera selfie — face, neck, arms and chest green, hair red, white vest and background untouched; lips/beard to confirm at full resolution in S3. Note: the camera's own face detection needs a face turned roughly toward it (people looking down at a plate weren't found).

**Gate:** mask covers face and arm skin, not hair, lips or background, on the S0 photos.

### Phase S3 — Skin rendering
- [x] S3.1 Skin-aware clean-up: inside the skin mask, a little more luma denoise and no sharpening of fine texture (no "crunchy" skin); pores kept above the threshold so it isn't plastic. Everywhere else unchanged.
- [~] S3.2 *(measured and logged only; correction waits for the S0 reference photos)* Skin colour: compare the skin's average hue with the natural skin range. Only when the whole photo has a colour cast (e.g. tungsten) is white balance nudged, using skin as the reference. Never lighten or change a person's skin tone itself.
- [~] S3.3 *(code + JVM tests; backlit check on the phone open)* Face exposure in processing: a soft local lift on an under-exposed face (backlight), limited so it never looks like a spotlight.

*S3 2026-11-12:* `SkinRendering` plans each photo from the mask and the 256×256 copy the model saw: skin is denoised at full guided-filter strength and keeps only 20 % of the sharpening; a face is lifted only when it is below 0.40 luma **and** 0.10 darker than the frame, with the curve y += k·y·(1−y), k ≤ 0.6, aimed at 0.45 (or the frame mean), on a softened face-skin map, with chroma scaled so the face doesn't wash out; skin Lab is logged. All inside CleanPhoto's strip pass (the mask is sampled per pixel, no full-size mask). JVM: `SkinRenderingTest` (7) — no skin ⇒ output identical to the plain clean-up; grainy skin smoother than the same grain outside it; backlit face brighter, background unchanged. **vivo (front camera, ISO 3200 room light):** skin step 0.4 s; forehead roughness 1.26 → 0.77 with eyes, brows, beard and lips still sharp, not plastic; no lift (face not backlit — correct); skin colour L 54, hue 62°, chroma 19 (slightly yellow-green under this light: the S3.2 job).

**Gate:** by eye and by the S0 numbers, against stock: skin hue within ΔE ≈ 5 of stock or closer to neutral, no plastic look, faces not darker than stock.

### Phase Z1 — Zoom with real detail
- [x] Z1.1 Stop ESRGAN on the 400×300 proxy (gate it off; keep the plain crop + CleanPhoto). Done 2026-11-10: `SUPER_RES_ENABLED = false` in `AppContainer`; model kept for Z1.3.
- [~] Z1.2 **Multi-frame zoom** (the classical method behind Pixel's Super Res Zoom): at digital zoom, take a short burst (4–8 frames); hand shake shifts each frame by fractions of a pixel; align with sub-pixel accuracy and merge onto a finer grid. Real detail, no invented texture. Uses the existing burst protocol and alignment.
- [ ] Z1.3 Then a light ML sharpen only if Z1.2 still trails stock, tiled at native resolution (doc 03 §3.3 gate), never on a downscaled proxy. *2026-11-13:* the native-resolution tiled ESRGAN and its Lanczos-3 debug comparison are built (design-review plan Phase 5.3, `SuperResEngine.upscaleNative`); the gate stays off until the Z1.2 comparison and that benchmark have been run on the vivo.

*Z1.2 2026-11-12:* `ZoomMerge` (coarse SAD at ¼ scale ±12, then full-res ±3 on a centre patch with a parabola for the sub-pixel part; accumulator of 3 short sums + a count per pixel, ~7 B/px, leaving out any frame pixel more than 24 levels from the reference). Photo at ≥ 1.4x digital zoom takes a 6-frame burst; merged frame then gets skin + clean-up; any failure saves the first frame. JVM: `ZoomMergeTest` (7: whole, fractional and 30 px shifts found; identical frames unchanged; noise cut by > 40 %; a moving bar left out; banded = whole) + a burst test in `CaptureAcquireTest`. **vivo:** 2x and 6x bursts 6/6; shifts < 0.05 px (phone resting) at 2x, drift to 1.5 px at 6x; merge 7.9 s in the debug build. **Open:** before/after sharpness and noise against the single frame and stock, then decide on Z1.3.

**Gate:** text edge strength at 2x / 6x / 10x at or above stock; no halos or ghosting on moving subjects (merge rejects motion like Night does).

### Order (recommended)
S0 → Z1.1 (minutes) → S1 → S2 → S3 → Z1.2 → Z1.3.

### Production risks / rollback
- Face metering changes exposure on every shot with a face: behind a setting while it's tuned; one commit per step, `git revert` per step.
- New model adds ~1–16 MB to the APK (MIRNet's removal freed 37 MB).
- Skin changes are local and bounded; a failed mask skips the stage (the fallback rule).

## Step 4 — What am I missing?
- Every skin tone must be tested, not one person (doc: "never auto-lighten toward a fair average").
- Front camera (selfies) is where skin matters most: test front and back.
- Video is out of scope (stills only).
- Group photos: meter on all faces, not just the largest, if the HAL gives several.

## Change log
- 2026-11-08 — Plan written after the competition comparison; owner chose ready-made models over training our own.
- 2026-11-10 — Owner approved: order as planned; MediaPipe selfie multiclass model for the skin mask. Z1.1 done.
