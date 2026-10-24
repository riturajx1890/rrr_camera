# Plan: image quality + the universal camera

Started 2026-10-23. Follows [WORKING_WITH_CLAUDE.md](WORKING_WITH_CLAUDE.md). Source: reverse-engineering
the vivo stock camera and reading rrr's current capture path against it — see
[design/05-vivo-reference-and-universal.md](design/05-vivo-reference-and-universal.md).

Status: **In progress (2026-10-24).** Order agreed with the owner: **Q2.1 (plain photos untouched)
first, then Q1 (HDR)**, both before design-review Phase 3. Q2.1's plain-photo part was pulled ahead
of design-review Phase 4 — it only touches the plain-photo save path; 4.3 builds on it. This plan
owns the work the vivo teardown surfaced that the other plans don't already cover. It **depends on**
[PLAN_DESIGN_REVIEW_FIXES.md](PLAN_DESIGN_REVIEW_FIXES.md): Q1/Q3 and Q2.1 (plain photos) run now;
Q2.2/U-Ext/U-Frag need the capture coordinator (design-review Phase 4). Order across all plans is in
[README.md](README.md).

> Do **not** aim for "vivo quality on every phone" — that needs vivo's HAL and is impossible off
> vivo hardware (doc 05 §1). Aim for: rrr's own processing everywhere, each phone's extensions where
> present, correct on every tier.

---

## Step 1 — 5W + H

| | |
|---|---|
| **What** | Fix the two image-quality bugs found this session (dull/soft plain photos; "painting" HDR), adopt the portable Camera2 keys the vivo app proved useful, and add the two things that make rrr *universal*: per-device vendor extensions and a real device matrix |
| **Why** | Today a plain photo loses detail + colour, HDR looks over-processed, and "works on every phone" is unproven beyond the vivo test device |
| **Where** | `camera/HdrMerge`, `camera/IspTuning`, the capture coordinator (design-review Phase 4), a new extensions recipe, `DeviceCapability` |
| **When** | Q1 can start now (self-contained). The rest follows the design-review migration |
| **Who** | All users, all brands. Owner signs off each phase on the vivo phone + at least one other brand |
| **How (done)** | Each phase gate below, with unit tests for logic and device checks for anything needing the HAL |

## Step 2 — Evidence (read-only, with code references)

| Finding | Evidence | Fixed in |
|---|---|---|
| Plain photo re-encoded → lost detail, dropped ICC profile (dull colour), dropped EXIF | `CameraRepositoryImpl.capturePendingPhoto` → `decodeUprightJpeg` → `GalleryRepositoryImpl.createPendingPhoto` (`Bitmap.compress`, no EXIF/ICC) | Q2 (+ passthrough = design-review 4.3) |
| HDR "painting": single-scale fusion (halos, flat global contrast), no frame alignment | `camera/HdrMerge.kt` (class doc admits single-scale, no pyramid); `CaptureHdrUseCase` has no align step, fixed 400 ms per bracket | Q1 |
| Single-frame capture bypasses any vendor pipeline; vivo uses its own HAL, not Extensions | APK grep: 0 `CameraExtensionSession`; vivo sets `SENSOR_EXPOSURE_TIME`/`SENSOR_SENSITIVITY` directly | U-Ext (own path), doc 05 §2–3 |
| Portable keys unused: `CONTROL_ENABLE_ZSL`, `CONTROL_POST_RAW_SENSITIVITY_BOOST`, `JPEG_GPS_LOCATION`, `CONTROL_AE_TARGET_FPS_RANGE` | vivo sets them; `IspTuning` does not | Q3 |
| "Universal" unproven off the vivo device; fragmentation (hardware level, stream combos, buggy HALs) untested | only one test device | U-Frag |

Portrait "hit and miss" is already owned elsewhere: silent ML fallback → unblurred photo with no
message (design-review F18/Phase 1.10 surfaces failures; memory OOM fix is design-review Phase 5.1).

## Step 3 — Plan

### Phase Q1 — HDR that doesn't look like a painting  *(independent; can start now)*
**Exit gate:** JVM tests pass (below); on device, an HDR shot of a high-contrast scene (window +
interior) shows no edge halos and keeps global contrast, side by side with the stock camera.

- [ ] **Q1.1 Multi-scale (Laplacian-pyramid) exposure fusion** in `HdrMerge`, replacing the
  single-scale per-pixel average. Gaussian pyramid of each weight map, Laplacian pyramid of each
  frame, blend per level, collapse. Keep `fusePixels` pure (no Android types) so it stays
  JVM-testable.
  *Tests:* identity (one frame in → same out); a synthetic high-contrast edge shows no weight-driven
  halo (gradient monotonic across the edge); tiled/whole equivalence on a fixture; weights still sum
  to 1 per pixel.
- [ ] **Q1.2 Align the brackets before fusing** — reuse the Night align approach
  (`NightMerge.alignFrames`) on a ¼-scale luma, or move HDR to a manual-sensor burst (doc 03 §3.2.2
  Algorithm A) so frames arrive close together. Reject fusion and keep the normal frame if alignment
  residual is too large (ghosting), reported as `Degraded(align)`.
  *Tests:* known-shift fixture aligns; over-threshold shift → rejection path.
- Note: bracketing math (EV steps, symmetric clamp) is already fixed — design-review Phase 1.7.
  Waiting on `CONTROL_AE_STATE` instead of the 400 ms delay is design-review Phase 4.4.
- 2026-10-24 **Q1.1 + Q1.2 coded.**
  - Root cause, reproduced: on a smooth light falloff shot at -2/0/+2 EV, the single-scale fusion
    jumped **149 levels between two neighbouring pixels** where a bracket clips (the contrast score
    spikes there and the weight flips) — the hard bands of the "painting" look.
  - Q1.1: multi-scale fusion within the heap. A full pyramid of three 12 MP frames is ~750 MB, so
    only the finest band (above ¼ resolution) is full size, computed and blended pixel by pixel and
    never stored; the coarse bands go through a real pyramid (box down, bilinear up, down to 2 px)
    built from a ¼-scale copy of each frame (~40 MB). Well-exposedness from a 256-entry table
    instead of 9 `exp()` per pixel. Same ramp now: largest neighbour step 5 levels; a gentle ~12-level
    dip over ~10 px remains where the +2 EV frame clips.
  - Q1.2: `HdrAlign` — Ward's median threshold bitmaps on a ⅛-scale proxy, ±64 px, exposure-invariant
    (NightMerge's SAD can't compare ±2 EV frames). Brackets shifted in place onto the normal frame;
    residual mismatch > 20 % → no fusion, the normal frame is kept (logged).
  - *Tests:* `HdrMergeTest` +2 (smooth falloff: neighbour step ≤ 8, fails at 149 on the old code;
    high-contrast edge: each side takes its best-exposed bracket), `HdrAlignTest` 3 (±2 EV shift
    found, brackets shifted back, unrelated frame rejected). 168 unit tests pass.
  - Known: next to a large bright area the darkest pixels can be pulled down (the classic
    exposure-fusion halo; the box filters make it a bit stronger) — a ramp from zero light at the
    image edge crushed its first 16 px to black in the synthetic test. Watch for it on device.
  - Emulator: HDR shot fuses and saves. **Still to check on the vivo** (device checklist 1–2): window
    + interior side by side with stock, hand-shake shot (aligned or rejected, never a smeared
    double image), dark corners next to bright areas, save time vs ~30 s before. Then tick.
  Sign-off: ____ / ____ / ____

### Phase Q2 — Colour + detail fidelity  *(needs the capture coordinator: design-review Phase 4)*
**Exit gate:** a plain photo is byte-identical to the HAL JPEG (passthrough) with HAL EXIF intact;
a processed photo keeps its colour profile; neither looks dull vs the stock camera on device.

- [x] **Q2.1 Passthrough plain photos** — coordinate with design-review Phase 4.3: no decode, no
  re-encode, HAL bytes written as-is, EXIF copied. (Owned there; this plan tracks the *quality*
  acceptance.)
  - 2026-10-24 **plain-photo part done ahead of Phase 4.** `CapturePhotoUseCase`: when no stage will
    touch the pixels (no super-res, and filter = Main or none), `capturePendingPhotoPassthrough` →
    `GalleryRepository.createPendingPhotoFromJpeg` writes the HAL bytes as-is. **Owner decision:
    Main counts as "no filter"** — its `contrastBlack = 0.85` only flattened the camera's rendering
    (a likely part of the "dull" look). Other filters, super-res, HDR, Night, Portrait unchanged
    (they still decode; Portrait/scene ML needs upright pixels — Phase 4.3 handles those with an
    EXIF copy). Pixels stay sensor-oriented with the HAL orientation tag, as in the stock camera.
  - Verified on the API 28 emulator: a plain shot keeps **37 EXIF tags** (Make, Model,
    ExposureTime, ISO, FocalLength, Orientation 6) vs 6 tags / no camera data before; shows upright
    in the in-app gallery and the system viewer. **Still to check on the vivo:** upright back and
    front shots, EXIF present, and side by side with the stock camera (detail, colour) — then tick.
- [x] **Q2.2 Preserve the colour profile on the processed path.** When a shot *is* processed
  (HDR/Night/Portrait/filter), decode with `inPreferredColorSpace` set to the JPEG's own profile,
  process in that space (or a defined working space), and write the profile back on encode. Never
  let a wide-gamut capture silently become sRGB.
  *Tests (device):* a Display-P3 capture stays P3 (or is deliberately, correctly converted) through
  a processed path; saturation measured against the passthrough version.
  - 2026-10-24 **done ahead of Phase 4, with the filter fixes the owner asked for ("all filters and
    colour should work perfectly").** Found and fixed:
    1. *Colour space:* `getPixels`/`setPixels` convert to sRGB and `createBitmap(w, h, cfg)` is sRGB,
       so every processed shot lost wide gamut and its ICC profile even though the decode kept it.
       New `PixelIo` (`readArgb` / `createArgbBitmap` / `pixelSpace`) copies pixels raw and writes the
       result in the source's colour space, which `Bitmap.compress` tags with the matching ICC. Used
       by FilterRenderer, HdrMerge, NightMerge, BokehBlur. ML inputs stay sRGB on purpose.
    2. *EXIF on processed shots:* `capturePendingPhoto` now copies the HAL EXIF into the pending file
       (orientation normal — those pixels are upright), and `overwritePhoto` carries every tag across
       the re-encode (`ExifCopy`: capture settings, device, time, GPS; not size/thumbnail/colour-space).
    3. *Filters ignored outside Photo:* HDR (ON and AUTO's HDR branch), Night and Portrait now apply
       the selected filter as their last stage (`applyLook` in CaptureStages), including when their
       own processing falls back to the plain frame. Main = no pass everywhere (owner decision).
    4. *No live filter preview:* the viewfinder showed nothing until after the shot. `FilterPreview`
       turns a profile into a colour matrix (tone curve as the line through 25 %/75 %, then
       saturation) on the TextureView's layer paint, plus the vignette as an overlay. Photo modes
       only — Video doesn't record filters, so it isn't previewed there.
  - Not fixable here: every `.cube` LUT under `assets/luts/` is an identity placeholder (no real
    grade data exists), so a filter's look is its saturation/contrast/tone-curve/vignette values.
  - *Tests:* `FilterPreviewTest` 4 (neutral = identity; every filter's preview within 14 levels of
    the saved photo on mid-tone colours; Main isn't a look; raw pixel layout round trip). 172 pass.
  - Emulator (API 28), ZEISS selected: preview changes; Photo / HDR / Night / Portrait saves all
    carry the look (mean chroma 128–131 vs 111 untouched) and keep 27 EXIF tags (model, ISO…),
    upright. **Still to check on the vivo:** whether its JPEGs are wide-gamut at all (if they're
    sRGB, (1) changes nothing visible there), preview vs saved photo per filter, colours vs stock.

#### Q2 — vivo results and the clarity fix (2026-10-24)
- **vivo JPEGs are sRGB** (no ICC, EXIF ColorSpace = 1): the colour-space work is correct but
  invisible on this phone; it matters on P3 phones.
- Plain photo back/front: HAL EXIF kept (50 tags, orientation 6 / 8), full 4096×3072. Processed
  shots keep 33 tags, upright. ✅
- **Stock vs rrr, same scene, owner's 3 + 3 shots** (stock 3072×4536 incl. watermark, ISO 164 vs
  rrr 92 at the same 1/100 s): real detail equal (text edge energy 28.6 vs 27.7), but stock was
  **~9× cleaner in the shadows** (grain 0.5 vs 7.7), ~2× cleaner overall, and brighter (132 vs 118,
  whites 198 vs 173). That is vivo's own multi-frame/AI processing.
- vivo exposes only the **NIGHT** camera extension (probe added at warm-up, `DeviceCameraCache.
  cameraExtensions` — groundwork for U-Ext.1), so its everyday processing isn't reachable.
- **Owner decision: single-frame denoise.** New `CleanPhoto` on every Photo-mode shot (before its
  one encode, in `capturePendingPhoto`'s new `transform`): self-guided filter on luma (7×7, eps
  0.005 ≈ 18 levels, strongest in shadows), 7×7 chroma blur, mid-tone lift y = x + 0.25·x(1−x),
  in 256-row strips (a few MB). Tuned offline on the vivo photo: shadow grain 7.7 → 1.9, whole-frame
  grain 5.7 → 2.8 (stock 3.0), brightness 118 → 130 (stock 132), text edges −9 %.
  Then (owner: "make text ~27") a thresholded unsharp mask (0.15, threshold 0.01): text edges
  25.3 → 27.1 (stock 28.6, unprocessed 27.7), shadow grain 1.9 → 2.3, whole-frame grain 3.2.
  *This replaces the earlier "Main = untouched" passthrough for Photo mode* (the passthrough path
  stays in the code for a possible "natural" option). *Tests:* `CleanPhotoTest` 5 (shadow grain
  halved, hard edge kept, black/white fixed and mid-tones lifted, colour speckle cut with hue kept,
  strips = whole frame). 178 unit tests pass.
- On the vivo: shutter → saved ~4 s; 33 EXIF tags, upright; visibly clean and bright next to stock.
- Remaining gap: stock's shadows are still cleaner (0.5 vs 1.9) — closing it needs multi-frame
  merging (the option the owner didn't pick now).
  Sign-off: ____ / ____ / ____

### Phase Q3 — Adopt the portable Camera2 keys  *(small; independent)*
**Exit gate:** each key verified present-or-gracefully-absent on the vivo phone + one other brand;
no regression when a key is unsupported (the `IspTuning.safe {}` DSL already swallows those).

- [x] **Q3.1** `CONTROL_ENABLE_ZSL = true` on still requests where supported (groundwork for the
  doc 03 §7 ZSL path).
- [x] **Q3.2** `CONTROL_POST_RAW_SENSITIVITY_BOOST` — evaluate on device; adopt only if it measurably
  helps shadows without colour shift.
- [x] **Q3.3** `JPEG_GPS_LOCATION` when the user has granted location and enabled geotagging (new
  setting, off by default).
- [x] **Q3.4** `CONTROL_AE_TARGET_FPS_RANGE` for preview/video smoothness per mode.
- 2026-10-24 **coded** (owner: Q3 before the background-capture queue, which is design-review
  Phase 4 and stays there):
  - Q3.1: stills set `CONTROL_ENABLE_ZSL` **both ways** where the key is advertised — on only with
    flash off and ≥ 1 s since the last exposure change (`CaptureRules.zeroShutterLag`). A HAL that
    defaults ZSL on for stills would otherwise hand an HDR bracket a buffered frame at the old
    exposure. The still's result logs whether ZSL took effect.
  - Q3.2: evaluation, not adoption. The boost is only an input when AE is off; rrr runs auto AE, so
    the HAL picks it. The still's result now logs `postRawBoost` next to ISO/exposure so the device
    values are on record; adopting it belongs with a manual-exposure (Pro) mode.
  - Q3.3: "Save location" setting, off by default; turning it on asks for location (approximate is
    enough) and only switches on if granted. `LocationSource` (platform LocationManager): newest fix
    under 10 min at capture (never blocks the shutter), one background refresh when the camera opens
    (API 30+). Set on the still as `JPEG_GPS_LOCATION`; `ExifCopy` already carries GPS through processing.
  - Q3.4: `CaptureRules.previewFpsRange` — Photo/Portrait preview tops out at 30 with a floor of 15
    (no choppy 7 fps framing), Night takes the lowest floor (long exposures, brighter preview), Video
    keeps its fixed rate.
  - *Tests:* `CaptureRulesTest` 6, `CameraRepositoryTest` +1 (GPS only when the setting is on).
    186 unit tests pass, lint 0 errors.
  - **Still to check on the vivo:** the still log (ZSL key advertised / took effect, boost value), a
    photo with "Save location" on has GPS EXIF and one with it off doesn't, preview smoothness.
  - **vivo results (2026-10-24):** ZSL key advertised and taken (`zsl=true` on a plain shot); all three
    HDR brackets `zsl=false` with distinct exposures (ISO 50 @ 1/231 s, 95 @ 1/100 s, 321 @ 1/100 s).
    `postRawBoost=100` (no boost) in auto AE — confirms not adopting it. Save location: permission
    prompt shown, setting on only after "Allow"; photo with it on has 9 GPS tags, with it off 0.
    Preview frame range applied; smoothness looked normal (not measured). Gate's second brand: open.
  Sign-off: ____ / ____ / ____

### Phase U-Ext — Vendor extensions: each phone's own Night/HDR/Bokeh  *(needs design-review Phase 4)*
**Exit gate:** on the vivo phone, an extension Night shot is produced by vivo's engine (not rrr's
merge) when available, and rrr's own merge is used when the extension is absent; verified on a
second brand.

- [x] **U-Ext.1** `CameraExtensionCharacteristics` probe at warm-up; expose supported extensions in
  `SessionInfo.capabilities`.
- [x] **U-Ext.2** A `CaptureRecipe` variant that opens a `CameraExtensionSession` and routes
  `EXTENSION_NIGHT` / `EXTENSION_HDR` / `EXTENSION_BOKEH`, skipping rrr's own merge (doc 03 §3.1).
- [x] **U-Ext.3** Automatic fallback to rrr's own recipe when the extension is unsupported or fails;
  the mode UI is identical either way.
- [x] **U-Ext.4** Handle the extension session's restricted control set (often no manual control /
  limited zoom) without breaking the normal session path.
- 2026-10-24 **coded ahead of design-review Phase 4** (owner: "complete the remaining items"), as a
  separate path so the normal session code is untouched. The vivo offers only **NIGHT** (back and
  front); no HDR/BOKEH/AUTO, so only Night is routed.
  - U-Ext.1: warm-up probe (`DeviceCameraCache.cameraExtensions`) → `SessionInfo`/`CameraConfig.extensions`.
  - U-Ext.2: `CameraEngine.captureExtensionStill` — device stays open, the regular session is paused
    under the lifecycle lock, a `CameraExtensionSession` (extension-supported preview + JPEG sizes)
    takes one still, then the normal preview is restored. 15 s timeout. Saved as the vendor's JPEG,
    or through the chosen filter.
  - U-Ext.3: `CaptureNightUseCase` tries the vendor Night engine when offered; any failure (logged)
    falls back to rrr's burst merge. The Night screen doesn't change.
  - U-Ext.4: extension requests set only JPEG orientation/quality (the keys every extension supports).
    Known limit: no GPS ("Save location") on vendor-Night shots — extensions don't take the key.
  - *Tests:* `CameraRepositoryTest` +2 (extensions reach the screens; a failed extension capture is a
    failure the caller falls back from). **To check on the vivo:** a Night shot comes from vivo's
    engine (log + look vs rrr's merge vs stock Night), preview comes back after it, and a forced
    failure falls back. The gate's "second brand" needs another phone.
  - **vivo results (2026-10-24):** a Night shot came from vivo's engine — single `RRR_NIGHT_<time>.jpg`,
    EXIF model "V70 Elite" (vivo's own pipeline name; normal stills say "V2548"), 3072×4096 already
    upright, 50 tags — in ~3 s (rrr's 6-frame merge: ~28 s); the normal preview came back after it.
    Clean, natural result. Log noise: the extension framework posts late callbacks to its own dead
    thread after close ("Handler on a dead thread" warnings) — harmless. Forced-failure fallback is
    covered by unit tests, not exercised on device. Second brand: open.

### Phase U-Frag — Prove "every phone": the device matrix  *(ongoing)*
**Exit gate:** the matrix below passes on ≥ 3 brands across LOW/MID/HIGH and at least one LIMITED or
LEGACY device.

- [ ] **U-Frag.1** Capability gating audit: manual exposure, RAW, extensions, vendor keys each shown
  only on `SessionInfo.capabilities`, never inferred from brand.
- [ ] **U-Frag.2** Stream-combination fallbacks (doc 02 §3.3) exercised on a non-vivo device until a
  real `onConfigureFailed` is handled.
- [ ] **U-Frag.3** LEGACY/LIMITED path: preview + plain photo + video work with reduced features and
  no crash; unsupported modes are hidden, not broken.
- [ ] **U-Frag.4** Buggy-HAL guards: orientation tag trusted per device (passthrough, doc 03 §3.2.4),
  `abortCaptures` timeout path, dropped-frame timeout (design-review Phase 1.3).
- 2026-10-24 **code done; the device matrix itself needs phones we don't have.**
  - U-Frag.1 audit: no feature reads the brand (`MANUFACTURER`/`BRAND` appear nowhere). Fixed:
    manual focus is offered only when `LENS_INFO_MINIMUM_FOCUS_DISTANCE > 0` (fixed-focus lenses had
    a control that did nothing); the inert RAW toggle is hidden until a RAW pipeline exists.
    Extensions and the vendor AWB mode were already capability-gated.
  - U-Frag.2: a preview session rejected by the HAL (`onConfigureFailed`) retries once with a still
    stream of at most half the pixels, 4:3 first (`CaptureRules.fallbackStillSize`). Exercising it
    for real needs a phone whose HAL rejects the vivo's stream combination.
  - U-Frag.3/4: `CONTROL_ZOOM_RATIO` only where `CONTROL_ZOOM_RATIO_RANGE` is advertised (Android 11+
    LIMITED/LEGACY HALs that ignore it now zoom by crop region); a HAL that rotated the JPEG pixels
    *and* kept the 90°/270° tag isn't rotated twice (`CaptureRules.rotationToApply`: sensors are
    landscape, so a portrait frame tagged 90°/270° is already upright). Capture timeout + abort and
    the dropped-frame timeout are design-review Phase 1.3 (already in).
  - *Tests:* `CaptureRulesTest` +2 (fallback size; no double rotation). 190 unit tests, lint 0 errors.
  - **Open:** the exit gate — the matrix on ≥ 3 brands across LOW/MID/HIGH plus a LIMITED/LEGACY
    device. The API 28 emulator (LIMITED-class) can cover part of U-Frag.3.
  Sign-off: ____ / ____ / ____

## Step 4 — What am I missing?
- Q2.2 colour management is subtle; if it gets expensive, the *passthrough* path (Q2.1) already fixes
  colour for the common plain-photo case, so Q2.2 only has to be right for processed shots.
- Extensions and RAW both change the session shape (doc 02) — don't let either regress the normal path.
- A new "geotagging" setting (Q3.3) needs the location permission flow; keep it off by default and out
  of the capture critical path.

## Device test checklist (vivo phone + at least one other brand)
1. HDR on a window-lit interior: no halos around the window frame; interior not flattened (Q1).
2. HDR with hand motion: ghosting rejected → normal frame kept, not a smeared blend (Q1.2).
3. Plain photo: pixel-identical to the HAL JPEG; EXIF `ExposureTime`/`ISO` present (Q2.1).
4. Display-P3-capable device: processed photo isn't desaturated vs passthrough (Q2.2).
5. ZSL device: shutter-to-next-shutter faster with ZSL on; no artifacts (Q3.1).
6. Extension Night on a phone that supports it: output differs from rrr's own merge and matches the
   stock night look; on a phone without it, rrr's merge runs (U-Ext).
7. A LIMITED/LEGACY device: preview + photo + video work; Pro/RAW/extension entries hidden (U-Frag).

## Production risks
- Q1 changes the fused pixels — risk of a *different* wrong look. Mitigation: JVM halo/contrast tests
  + device A/B before replacing the current merge; keep the old path behind the fallback until signed off.
- U-Ext opens a different session type — risk of breaking the normal session. Mitigation: separate
  recipe + session path, automatic fallback, never the default until verified.

## Rollback
One commit per phase step; `git revert <sha>`. No data migrations. Q1 keeps the normal frame on any
fusion/alignment failure, so a bad merge can never lose the shot.

## Change log
- 2026-10-23 — Plan written from the vivo teardown (doc 05). Nothing coded yet.
- 2026-10-24 — Order set: Q2.1 then Q1, before design-review Phase 3. Q2.1 plain-photo passthrough
  coded (Main filter = untouched, owner decision); emulator check passes, vivo check pending.
- 2026-10-24 — Q1.1 multi-scale fusion + Q1.2 MTB alignment coded with tests; vivo check pending.
- 2026-10-24 — vivo checks: Q2 passes (EXIF, orientation, sRGB device). Stock-vs-rrr clarity gap
  measured and closed with single-frame CleanPhoto (owner choice); Q2.1 and Q2.2 ticked. HDR (Q1)
  deferred by the owner; its dark-scene alignment bug found on device and fixed.
- 2026-10-24 — Q2.2 colour space + EXIF kept through processing; filters applied in every mode and
  previewed live. Emulator checks pass; vivo check pending.
- 2026-10-24 — Q3, U-Ext (Night via the vivo Night extension, rrr merge fallback) and U-Frag code
  done; device checks pending (vivo disconnected); U-Frag's multi-brand gate needs more phones.
