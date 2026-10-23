# Plan: professional, minimal camera UI

Started 2026-10-23. Follows [WORKING_WITH_CLAUDE.md](WORKING_WITH_CLAUDE.md).

Status: **Phase U1 coded and committed; waiting on the owner's sign-off.** U2–U4 not started (each needs the previous gate).

## Step 1 — 5W + H

| | |
|---|---|
| **What** | Make the camera UI minimal and polished like Samsung / Pixel / iPhone / vivo / OPPO: consistent spacing, flagship zoom (tap 1x → 24 → 35 → 50 mm), the small features those apps have |
| **Why** | It works but looks assembled from parts: every component has its own sizes and colours, and expected features are missing |
| **Where** | `ui/` (screen, components, theme); `LensDetector` (focal lengths); `CameraEngine` (photo orientation) |
| **When** | Now; U2 lands before design-review Phase 3 (which also changes `CameraScreen`) |
| **Who** | All users; owner signs off each phase on the vivo phone |
| **How (done)** | Each phase gate below passes |

### Decisions (defaults taken 2026-10-23 — owner can change)
1. Main-lens presets **24 → 35 → 50 mm**; zoom pill shows "x", the mm value flashes on a preset tap.
2. Look: **vivo's layout, iPhone-style minimal styling**.
3. U4 features: shutter feedback, volume-key shutter, level, video pause/snapshot, double-tap flip.
4. No Roborazzi; screenshots taken over adb on the vivo phone.

## Step 2 — Evidence
See the review in conversation 2026-10-23, summarised:
U1 no design tokens (hard-coded dp per component) · U2 basic zoom bar · U3 focal lengths discarded
in `LensDetector` · U4 `JPEG_ORIENTATION` ignores how the phone is held (sideways photos saved
sideways) · U5 no capture feedback · U6 no swipe/volume/double-tap · U7 no level, 4:3 only ·
U8 inert RAW toggle shown · U9 no video pause/snapshot · U10 exposure is a separate toggle.

## Step 3 — Plan

### Phase U1 — Design system (looks the same; built from shared values)
**Gate:** before/after adb screenshots of Photo and Video match apart from deliberate snaps to the spacing scale; all unit tests pass; no hard-coded
spacing/size dp left in the camera-screen components (`ui/component/{photo,video,night,portrait,shared}`
and `CameraScreen`) — settings sheet and gallery follow in U2.

- [x] U1.1 Tokens: `ui/theme/CameraTokens.kt` — spacing scale, control sizes, radii, scrims, motion, camera text styles.
- [x] U1.2 Building blocks: `CameraIconButton` / `CameraControlBox` (48 dp target, 24 dp icon, active state, radial halo for bright scenes), `CameraPill`, `StillShutter` (replaces three identical shutter files).
- [x] U1.3 Migrate camera-screen components to tokens and blocks.
- Verified 2026-10-23: 130 unit tests pass, lint 0 errors; no spacing/size literal left in the camera-screen
  components (`grep` check); adb screenshots on the vivo V2548 before/after:
  - Same layout in Photo and Video. Visible differences, all intended: accent `#FFD700` → `#FFD60A`;
    mode names and labels on the shared text styles; zoom pill padding 16/6 → 12/4 dp; Video top bar
    56 → 64 dp (same as Photo); grid lines 1.5 px → 1 dp; the manual-focus toggle shows a focus icon
    instead of the letter "f"; the recording timer sits 16 dp from the frame top (it was offset by the
    status bar a second time).
  - Every top-bar control is now a 48 dp target with a TalkBack label (flash/HDR/timer states spoken).
  Sign-off: ____ / ____ / ____

### Phase U2 — Minimal layout
**Gate:** side by side with vivo: consistent spacing, nothing overlaps (small screen, large font),
every target ≥ 48 dp; a photo taken with the phone sideways displays upright.
- [ ] U2.1 Top bar per mode, ≤ 5 icons, one style.
- [ ] U2.2 Bottom: swipe-to-change-mode on the preview; one morphing shutter; rounded-square
  thumbnail with capture animation; flip spin.
  - 2026-10-23: **swipe-to-change-mode**, **flip spin**, and the **lens-aware zoom pill** coded and
    committed. New `ModeSwipe.kt` (`SWIPEABLE_MODES` single source of order, pure `modeAfterSwipe`,
    `Modifier.modeSwipe` gated off while busy), `FlipCameraButton` spins a half-turn per tap, motion
    tokens `MODE_SWAP_MS` / `FLIP_SPIN_MS` added. `ZoomBar` presets now derive from the device's real
    lenses via `buildZoomPresets` (UW→0.6x, main→1x+2x, tele→ratio+2×, e.g. 3x+6x). 15 new JVM tests
    (`ModeSwipeTest` 7, `ZoomPresetsTest` 8) pass; full suite + lint clean. **Remaining:** morphing
    shutter, thumbnail capture animation. **Device check pending** (swipe all four modes, stops at
    ends, not triggered by tap-to-focus; flip spins; tele phone shows 3x/6x, UW shows 0.6x).
  - 2026-10-23 device (vivo): zoom pill shows 0.6x / 1x / 2x / 3x / 6x ✅. **Swipe-to-change-mode
    fails:** a horizontal swipe on the preview does nothing. `Modifier.modeSwipe` sits on the box
    around `Viewfinder`, and Viewfinder's own pointer handling (tap / long-press / pinch) gets the
    events first and consumes single-finger drags. Fix: detect the swipe inside Viewfinder's
    gesture handler (one-finger horizontal drag → mode), or observe in the Initial pass.
- [ ] U2.3 Exposure sun slider beside the focus ring; single toast pill.
- [ ] U2.4 Icons rotate with the phone; `JPEG_ORIENTATION` from device orientation.
- [ ] U2.5 Hide RAW toggle until RAW exists; settings sheet + gallery on tokens.

### Phase U3 — Flagship zoom
**Gate:** presets frame correctly on device (24/35/50 mm vs a reference), dial snaps with haptics.
- [ ] U3.1 `PhysicalLens.equivFocalMm`.
- [ ] U3.2 Tap active 1x cycles 24 → 35 → 50 mm (real lens used when one is close).
- [ ] U3.3 Zoom dial on long-press/drag; pinch stays.
- [ ] U3.4 Setting: show zoom as x or mm.
- Risk: 35/50 mm are crops — ~7.5 MP / ~3.7 MP at today's 16 MP cap. Max-resolution capture is a follow-up.

### Phase U4 — Pro features
**Gate:** each feature's device check passes.
- [ ] U4.1 Shutter sound (respects silent mode) + haptic + screen blink.
- [ ] U4.2 Volume keys as shutter.
- [ ] U4.3 Level / horizon line.
- [ ] U4.4 Video pause/resume, photo while recording, red timer pill.
- [ ] U4.5 Double-tap preview to flip.

### Production risk / rollback
UI-only except U2.4 and U3. One commit per step; `git revert <sha>`.

## Step 4 — What am I missing?
Accessibility (TalkBack labels, large fonts) in U1/U2; icon shadows for bright scenes (U1.2);
frame-time check (Perfetto) per phase gate; U2 before design-review Phase 3.

## Change log
- 2026-10-23 — Plan written; defaults taken for the four open decisions.
- 2026-10-23 — U1 done in one commit (tokens and blocks are used by the migration, so they ship together); awaiting sign-off.
- 2026-10-23 — U2 partial: swipe-to-change-mode + flip spin coded with tests; zoom pill remodelled on
  vivo's `ZoomCircleGroup` (circular lens-preset buttons, active filled + live ratio) in `ZoomBar`,
  built in Compose with rrr tokens, no assets copied (see
  [design/05](design/05-vivo-reference-and-universal.md) §2.6). Device check pending.
- 2026-10-23 — U2 interaction set committed (swipe-to-mode, flip spin, zoom pill, lens-aware presets);
  boxes stay unticked until the device check passes.
