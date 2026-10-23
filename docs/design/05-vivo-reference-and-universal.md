# RRR Camera — The vivo reference, and the universal-camera strategy

Status: rev 1, 2026-10-23. Written after reverse-engineering the vivo stock camera
(`com.android.camera` 13.0.50.32, decompiled with jadx) to answer two questions: *what can a
shipping OEM camera teach rrr*, and *can rrr be "a vivo-quality camera on every phone"?*

This is a **reference and strategy** doc. It does not change the architecture in docs 01–04; it
feeds them. The concrete, tracked work it points to lives in
[../PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md](../PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md).

Related: [01-app-architecture.md](01-app-architecture.md), [03-capture-pipeline.md](03-capture-pipeline.md).

---

## 1. The hard boundary (read this first)

The vivo APK is a **reference to learn from, never a source to copy from**, for two separate
reasons — one legal, one physical:

- **Legal.** vivo's and Qualcomm's HAL binaries, ISP tuning, and UI assets (icons, LUT PNGs,
  branding) are proprietary and licensed. Extracting and shipping any of them in rrr is copyright
  infringement. We don't do it.
- **Physical.** Even if we shipped vivo's HAL `.so` blobs, they call vivo's kernel drivers →
  Qualcomm Spectra ISP → a specific calibrated sensor. On a Pixel (Tensor), Samsung (Exynos) or
  MediaTek phone that hardware isn't there, so the binaries would fail at the first `ioctl`.
  **"Cracking the HAL" is not a route to a universal camera.** There is nothing to crack — the
  code is inseparable from the chip it was written for.

So what the vivo photo looks like is ~90% its HAL/ISP/tuning, which rrr can never reach on a
non-vivo phone. rrr's quality comes from **its own computational photography** (the `camera/*` and
`ml/*` packages), which runs identically on every phone — plus, per device, that phone's own
vendor pipeline through the standard Camera Extensions API (§3).

---

## 2. What the APK legitimately taught us

### 2.1 Architecture — rrr's target shape is right

vivo's stack maps almost one-to-one onto rrr's *target* architecture (doc 01 §4). The teardown
confirmed the design, it didn't change it:

| vivo (`com.android.camera`) | rrr target (docs 01–04) |
|---|---|
| `ICameraController` / `CameraController` (wraps Camera2 + vivo HAL) | `CameraDevicePort` ← `Camera2Engine` |
| `ModuleController` (open/session/preview state machine) | `CameraSessionController` (doc 02) |
| capture / `fastCapture` + `featureprocessor/` | `CaptureCoordinator` recipe pipeline (doc 03) |
| `Addition` plug-ins driven by `onStateXxx()` callbacks | `CaptureRecipe` stages (data, not plug-ins) |
| `GLRenderController` (OpenGL preview + FX) | TextureView now; GL preview deferred (doc 03 §7) |
| `ShutterTimingManager` | durable `CaptureCoordinator.jobs` state (doc 01 §4.4) |

Lesson: the controller + port + coordinator split is how a mature camera is actually built. Keep
going down the migration in [../PLAN_DESIGN_REVIEW_FIXES.md](../PLAN_DESIGN_REVIEW_FIXES.md).

### 2.2 vivo does NOT use `CameraExtensionSession`

A grep of the whole APK found zero `CameraExtensionSession` usage. vivo doesn't need it — they
call their own HAL directly. **The implication for rrr is the opposite:** the thing vivo does
(direct HAL) is exactly what rrr *can't* do on other phones, so Extensions is rrr's portable
substitute, learned from Android docs — not from this APK. (§3.)

### 2.3 vivo confirms rrr's HDR exposure strategy

vivo sets `SENSOR_EXPOSURE_TIME` and `SENSOR_SENSITIVITY` directly (7 occurrences each). That is
exactly doc 03 §3.2.2 **Algorithm A** (manual-sensor exposure bracketing). So rrr's planned HDR
bracketing isn't speculative — it's what the OEM actually does where the sensor allows it.

### 2.4 The vendor-key discovery pattern (already used once)

vivo sets proprietary keys: `vivo.control.longShotForPreview`, `vivo.parameter.AIScence_Score`,
`vivo.camera.pdaf.confidence`, and more. This is the same mechanism behind rrr's
`AWB_MODE_VENDOR = 20` in `IspTuning`. The transferable lesson is the **pattern**: discover a
device-specific key, then *gate it behind a capability check* so it never throws on another brand.
The `vivo.*` keys themselves are vivo-only and non-portable — they inform the pattern, never a
feature.

### 2.5 Portable Camera2 keys worth adopting

Standard keys vivo uses that work on every phone and that rrr's `IspTuning` does not set yet:

| Key | Purpose | Where in rrr |
|---|---|---|
| `CONTROL_ENABLE_ZSL` | zero-shutter-lag | doc 03 §7 ZSL goal; a real lever |
| `CONTROL_POST_RAW_SENSITIVITY_BOOST` | shadow / ISO tuning | candidate for the photo path |
| `JPEG_GPS_LOCATION` | geotagging | if location is added to EXIF |
| `CONTROL_AE_TARGET_FPS_RANGE` | preview / video frame rate | video smoothness |

These are gated, measured, and adopted in PLAN_IMAGE_QUALITY_AND_UNIVERSAL §Phase Q3.

### 2.6 The vivo UI as a design reference

The APK's UI (layouts, control placement, interaction patterns, spacing values) is a fair design
reference; its **assets** (icons, drawables, LUT PNGs, colours, branding) are not. vivo's UI is
XML Views and vivo's own code anyway, while rrr is Compose — so there's no copy path; everything
is reimplemented. See [../PLAN_UI_REDESIGN.md](../PLAN_UI_REDESIGN.md). Concrete example already
shipped: the zoom pill was remodelled on vivo's `ZoomCircleGroup` (circular lens-preset buttons,
active one filled and showing the live ratio) — the *look*, rebuilt in Compose with rrr's own
tokens and no assets.

### 2.7 The running app is an on-device oracle

The most practical use of the APK isn't the decompiled code — it's running the vivo camera on the
test phone and **comparing**: field of view at each zoom, the EXIF it writes (fields, colour
space), output quality per mode. That's behavioural ground truth for rrr's device checks, with no
code involved.

---

## 3. The universal-camera strategy

### 3.1 What "universal" can and cannot mean

- **Achievable on every phone:** one consistent UX, plus rrr's own computational photography
  (HDR fusion, Night merge, Portrait bokeh, filters, super-res). This is docs 01–04.
- **Achievable per device, not identically everywhere:** OEM-grade Night/HDR/Bokeh, by calling
  *that phone's own* vendor pipeline through `CameraExtensionSession`.
- **Not achievable by any third-party app:** identical vivo output on non-vivo phones (§1).

Mission statement:

> **RRR Camera = one consistent camera UX + rrr's own computational photography on every phone,
> and tap each phone's vendor extensions where they exist.**

### 3.2 `CameraExtensionSession` — the real "vivo on every phone" bridge

On API 31+, a normal Play-Store app can invoke the device manufacturer's own Night / HDR / Bokeh /
Face-retouch engine:

- Query `CameraExtensionCharacteristics.getSupportedExtensions()` →
  `EXTENSION_NIGHT`, `EXTENSION_HDR`, `EXTENSION_BOKEH`, `EXTENSION_FACE_RETOUCH`, `EXTENSION_AUTO`.
- On a vivo phone you get vivo's night mode; on a Samsung, Samsung's; on a Pixel, Pixel's.
- Where a phone exposes no extension, rrr falls back to its own merge.

This slots onto the recipe architecture as **a `CaptureRecipe` variant that skips rrr's own
merge** (doc 03 §3.1, §7). It is therefore sequenced *after* the coordinator exists (design-review
Phase 4), and tracked as PLAN_IMAGE_QUALITY_AND_UNIVERSAL §Phase U-Ext.

Trade-off: an extension session is a different session type with its own supported sizes and a
restricted control set (often no manual control, limited zoom). It's a parallel path, not a drop-in
for the normal session — which is why it's its own recipe, chosen per capture.

### 3.3 Device fragmentation is the real work

A universal camera lives or dies on fragmentation, not on any single feature:

- **Hardware level** (`INFO_SUPPORTED_HARDWARE_LEVEL`): `LEGACY` / `LIMITED` / `FULL` / `LEVEL_3`.
  LEGACY can't do manual control or many stream combos. rrr already tiers devices
  (`DeviceCapability` LOW/MID/HIGH); the capability *fallbacks* must be first-class, not edge cases.
- **Stream-combination rules** differ per device. What configures on the vivo test phone may
  `onConfigureFailed` elsewhere — doc 02 §3.3 fallback levels exist for exactly this and must be
  exercised on more than one brand.
- **Buggy HALs:** wrong orientation tags, dropped frames, deadlocks on `abortCaptures`. The
  acquisition protocol (doc 03 §3.2.3: gens, per-frame matching, quiescence, timeout) matters more
  for a universal app than a single-device one.
- **Capability gating:** manual exposure (Pro), RAW, extensions, vendor keys — each shown only
  when the device reports it (`SessionInfo.capabilities`). Never assume a capability from a brand
  name.

Tracked as PLAN_IMAGE_QUALITY_AND_UNIVERSAL §Phase U-Frag (a device matrix across brands/tiers).

---

## 4. Image-quality bugs found while investigating (this session)

Two were found by reading rrr's current capture path against what the vivo teardown showed should
happen. Full evidence and fixes are in PLAN_IMAGE_QUALITY_AND_UNIVERSAL.

- **Plain photos look soft and colour looks dull.** The HAL's finished JPEG is decoded and
  **re-encoded** (`decodeUprightJpeg` → `createPendingPhoto` → `Bitmap.compress`), which drops a
  JPEG generation of detail, strips the **ICC colour profile** (wide-gamut/Display-P3 → rendered as
  sRGB = desaturated), and drops all EXIF. Fix = the **passthrough** path (doc 03 §3.2.4) — write
  the HAL bytes unchanged, copy EXIF. This is the single biggest plain-photo win.
- **HDR looks like a painting.** `HdrMerge` is the **single-scale** Mertens variant (per-pixel
  weighted average, no Laplacian pyramid), which produces halos and crushes global contrast — the
  classic HDR-grunge look — and there's **no frame alignment** before fusing three sequential
  handheld shots. Fix = **multi-scale (Laplacian-pyramid) fusion + alignment**. The bracketing math
  itself is already correct (design-review Phase 1.7, EV steps + symmetric clamp).

Portrait "hit and miss" is already understood (the ML stage fails — usually OOM — and silently
falls back to an unblurred photo with no message; doc 01 A7 / design-review F18 Phase 1.10 surfaces
failures, and the memory fix is design-review Phase 5.1).

---

## 5. One-line summary

The vivo APK can't make rrr's photos; it can only *teach* rrr how a camera is built and confirm the
plan. The universal win is rrr's own processing everywhere + each phone's extensions where present —
never vivo's HAL on other hardware.
