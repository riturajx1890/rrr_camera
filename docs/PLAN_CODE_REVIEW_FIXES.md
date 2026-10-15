# Plan: code-review fixes (camera UI + Camera2 engine)

Follows [WORKING_WITH_CLAUDE.md](WORKING_WITH_CLAUDE.md). Source: `/code-review` run on the
uncommitted working tree, 2026-10-15 (10 findings).

Status: **All 7 steps coded, unit-tested and committed (2026-10-15). Waiting on device tests (Step 9) before ticking any box.** Decisions taken: option A for #6, sliders merged, SettingsScreen deleted, exposure change unlocks AE.

---

## Step 1 — 5W + H

| | |
|---|---|
| **What** | 10 review findings: front preview upside down, zoom framing jumps when crossing lenses, focus-lock / manual-focus UI out of sync with the camera, AE/AF lock doesn't lock exposure, permanent black screen after a failed open, Video-mode buttons overlapping, dead code |
| **Why** | Users see a wrong preview, wrong zoom, or a UI that says "locked" when nothing is locked. A failed open leaves a black screen with no way out |
| **Where** | `Viewfinder.kt`, `CameraRepositoryImpl.kt`, `CameraViewModel.kt`, `CameraEngine.kt`, `CameraScreen.kt`, `RRRNavHost.kt` |
| **When** | Front-camera flip; dragging zoom across the 3x lens; long-press lock / manual focus followed by a lens flip, zoom crossing, mode change or app resume; Video mode at any time |
| **Who** | Every user of the app. Owner and sign-off: riturajx1890 |
| **How (done =)** | Each finding fixed, unit tests where the logic is pure, manual device steps passed on the vivo test phone (back **and** front camera), `./gradlew testDebugUnitTest lintDebug` clean |

---

## Step 2 — Root causes (read-only, with evidence)

| # | Finding | Evidence | Root cause |
|---|---|---|---|
| 1 | Front preview upside down | `Viewfinder.kt:221-228`: the 270 branch adds `postRotate(180f)`. Its comment says "untested on-device" | On-device A/B showed the 90° back camera needs **no** extra rotation, because the camera framework already applies sensor orientation to the SurfaceTexture buffer (same reason Google's Camera2Basic only rotates for *display* rotation, never for sensor orientation). That applies to 270° as well, so the 180° flip turns it upside down. **Unsure:** the framework may also mirror the front camera already, in which case our extra `postScale(-1, 1)` would un-mirror it. Needs a device check |
| 2 | Zoom jumps during a lens crossing | `CameraRepositoryImpl.kt:165` compares against `_config.activeCameraId`, which line 192 sets to the **new** lens before the reopen happens | There's no record of which camera is **actually open**. The "intended" id is used as if it were the "opened" id |
| 3 | Lock / manual-focus UI kept after reopen | `CameraViewModel.kt:326-358`: `_isFocusLocked` and `_isManualFocus` are only reset by `unlockFocus()` and `disableManualFocus()`. `startCamera()` (line 251) never resets them | A new session always starts in continuous AF, but the UI state isn't tied to the session |
| 4 | "Locked" shown when nothing was locked | `CameraViewModel.kt:333` sets `true` unconditionally. `CameraEngine.lockFocusAt` (`CameraEngine.kt:365-384`) returns silently on `maxAfRegions == 0`, a null session, or an exception | The engine doesn't report success |
| 5 | AE/AF LOCK doesn't lock AE | `CameraEngine.kt:373-380` sets only AF mode, regions and trigger. `CONTROL_AE_LOCK` appears nowhere | Missing request key |
| 6 | Tap during manual focus | `Viewfinder.kt:134-139` always calls `focusAt`, which sets `AF_MODE_AUTO` (`CameraEngine.kt:339`). `_isManualFocus` stays true | Tap ignores manual-focus state |
| 7 | Stale "ready" / permanent black screen | `CameraViewModel.kt:251-263`: one shared flag, no generation check, and `onFailure` only logs | Late result from an older open; no error path |
| 8 | Zoom divisor from the wrong lens after open | `CameraRepositoryImpl.kt:78` uses `bestLensFor(clampedZoom)`, not the lens with `cameraId` actually opened at line 47 | Same root cause as #2 |
| 9 | Video toggles under gallery / flip | `CameraScreen.kt:543-559`: `BottomStart`/`BottomEnd` at `bottom = 28.dp` inside the same Box as the bottom Column (`CameraScreen.kt:270-312`, `padding(bottom = 48.dp)` + navbar) | Overlay controls placed without accounting for the bottom panel's height |
| 10 | Dead code | `CameraScreen.kt:24,26` unused `PhotoFilter` / `Settings` imports. `RRRNavHost.kt:42` `SETTINGS` route has no navigate call left (grep confirms). `ExposureControl` / `FocusControl` and `VerticalExposureSlider` / `ManualFocusSlider` are near-duplicates | Leftovers from moving buttons into `PhotoControlsBar` and Settings into `SettingsBottomSheet` |

---

## Step 3 — Plan

Two phases. Each step gets its own commit, so any one can be reverted alone.

### Phase 1 — Camera correctness (findings 1–8)
**Exit gate:** on the vivo phone, back and front camera both preview upright, zoom 1x→3x→1x
has no jump, lock and manual focus always match what the camera is doing, and a forced
open failure shows a message instead of a black screen.

- [ ] **Step 1.1 — Preview orientation (#1).** Remove the extra 180° rotation for sensor 270, so the 90 and 270 branches share one code path. Pull the "extra rotation" choice into a small pure function so it can be unit tested. Keep the mirror for now, and decide on it from the device check (see Missing #1).
  - Files: `Viewfinder.kt`
  - Tests: new `PreviewTransformTest` (0 for 90/270, 180 for 180, 0 for 0). Manual: flip to the front camera; preview must be upright and mirror-like (raise your right hand → it appears on the right).
  - Code: commit `f7e9743`, unit tests pass. Device test: pending.
  - Code: commit `2ddbeb1`, unit tests pass. Device test: pending.
  - Code: commit `e3747ae`, unit tests pass. Device test: pending.
  - Code: commit `a44ec60`, unit tests pass. Device test: pending.
  - Code: commit `4af3972`, unit tests pass. Device test: pending.
  - Code: commit `0464310`, unit tests pass. Device test: pending.
  - Code: commit `fae1a11`, unit tests pass. Device test: pending.
  - Sign-off: ______ / ______ / ______

- [ ] **Step 1.2 — Track the opened camera (#2, #8).** Add an `openedCameraId` to the repository, set only after `cameraEngine.open()` succeeds. `setZoomRatio` decides "crossing" against `openedCameraId`, and divides by the **opened** lens's ratio. `bindPreview` divides by the ratio of the lens it actually opened. Move the math into a pure helper (`relativeZoomFor(absolute, openedLensRatio)` plus a crossing check) for testing.
  - Files: `CameraRepositoryImpl.kt` (+ small helper, possibly in `LensDetector.kt`)
  - Tests: new `ZoomMathTest`. The drag sequence 2.9 → 3.1 → 3.3 must not send 1.1 to the main lens (fails on today's logic). The opened lens differing from `bestLensFor` uses the opened lens's ratio.
  - Sign-off: ______ / ______ / ______

- [ ] **Step 1.3 — Real AE lock + lock result (#4, #5).** `CameraEngine.lockFocusAt` returns `Boolean` (false on no AF regions, no session, or an exception) and sets `CONTROL_AE_LOCK = true`. `unlockFocus` and `focusAt` set it back to `false`. The ViewModel only sets the locked state when the result is `true`.
  - Files: `CameraEngine.kt`, `CameraRepository.kt` / `CameraRepositoryImpl.kt`, `CameraViewModel.kt`
  - Tests: Camera2 can't be unit tested here (JUnit-only setup, no Robolectric). Manual: lock on a subject, pan to a window → brightness must stay fixed. Long-press on the front camera (if it's fixed-focus) → no badge.
  - Sign-off: ______ / ______ / ______

- [ ] **Step 1.4 — Focus UI follows the session (#3, #6).** Every (re)open resets `isFocusLocked`, `isManualFocus` and the ring offsets to auto (the new session *is* auto). A tap while in manual focus also exits manual mode (recommended option A below).
  - Files: `CameraViewModel.kt`, `CameraScreen.kt` (clear `lockedFocusOffset` on reset)
  - Tests: pull the focus state into a small pure reducer (`FocusUiState`) with unit tests: lock → reopen → unlocked; manual → tap → auto; failed lock → unlocked.
  - Sign-off: ______ / ______ / ______

- [ ] **Step 1.5 — Camera-ready generation + error state (#7).** `startCamera` stamps a generation number, and only the latest one may set ready or error. On failure, show a short "Camera unavailable — tap to retry" overlay instead of the black box.
  - Files: `CameraViewModel.kt`, `CameraScreen.kt`
  - Tests: pure `OpenGenerationTracker` unit test (stale success ignored, latest failure surfaces). Manual: open the stock camera app in split screen, or another camera app, to force "camera in use".
  - Sign-off: ______ / ______ / ______

### Phase 2 — Layout and cleanup (findings 9–10)
**Exit gate:** in Video mode every button is tappable with nothing overlapping; build has no unused imports; no unreachable routes.

- [ ] **Step 2.1 — Video-mode toggle placement (#9).** Place the exposure and focus toggles **above** the bottom panel instead of at a fixed 28dp. Measure the panel's height with `onSizeChanged`, the same way Photo mode measures its top bar, and offset by it.
  - Files: `CameraScreen.kt`
  - Tests: manual (Video mode: tap the sun, 'f', gallery and flip; each does its own thing; open sliders sit above the zoom bar). Check on a phone with gesture nav and one with 3-button nav.
  - Sign-off: ______ / ______ / ______

- [ ] **Step 2.2 — Dead code (#10).** Remove the unused imports. Remove the unreachable `SETTINGS` route (and `SettingsScreen.kt` if you agree; see Missing #3). Merge the duplicate sliders into one shared `VerticalDragSlider` + `ToggleWithSlider`.
  - Files: `CameraScreen.kt`, `RRRNavHost.kt`, `AppRoutes`, slider files
  - Tests: build + existing `CameraLayoutTest`; manual check that the exposure and focus sliders behave exactly as before.
  - Sign-off: ______ / ______ / ______

### Options needing your choice
- **#6 tap during manual focus.**
  **A (recommended):** a tap returns to auto focus and the slider closes. Simple, and the UI always matches the camera.
  **B:** a tap only meters exposure and keeps manual focus, like stock "Pro" modes. Needs a new engine method.
- **#10 duplicate sliders.** Merge now (recommended, it's in the same files) or log it for later.

### Production risks
App only, nothing server-side. The risk is a regression on the device. Every step is its own commit; rollback = `git revert <commit>`. No data or gallery changes.

---

## Step 4 — What am I missing?

1. **Front-camera mirroring is unverified.** If the framework already mirrors the front camera, today's `postScale(-1, 1)` makes the preview non-mirrored. Check on the device during Step 1.1 and fix in the same step.
2. **Pre-flight blocker (Step 5):** the working tree has **14 modified + 5 new files, uncommitted**, and they're the very code these findings are about. Per the flow, commit it first as a baseline so each fix is a clean diff and can be reverted.
3. **`SettingsScreen.kt`**: with the route gone, the screen is unused. Delete it, or keep it for a future "More settings" entry?
4. **Same zoom bug in capture:** `CameraEngine.captureSingleFrame` re-applies `currentZoomRatio`, which is set by the same relative value, so Step 1.2 fixes capture as well. Verify that the captured photo framing matches the preview at 2.9x and 3.3x.
5. **Exposure lock vs exposure slider:** with AE locked, `CONTROL_AE_EXPOSURE_COMPENSATION` has no effect on most devices. Hide or disable the slider while locked, or unlock on slider use. Proposed: dragging the slider unlocks (same as stock vivo).
6. **Video recording session:** `startVideoRecording` rebuilds the request without the lock or manual focus. Step 1.4's "reset on reopen" covers the UI; check that starting a recording also clears the badge.
7. **No ViewModel or Camera2 test harness** (JUnit only). Pure helpers are tested; the rest is listed as manual steps. Adding Robolectric or coroutines-test is a separate decision, not in this plan.

---

## Device test checklist (Step 9 — vivo phone, then a second brand)

1. **Front camera:** flip to the selfie camera. Preview upright; raise your right hand, it should appear on the right side of the screen (mirror-like). If it's on the left, the framework already mirrors and the app's `postScale(-1, 1)` in `computePreviewTransform` must be removed.
2. **Zoom crossing:** drag the zoom bar slowly from 2.5x to 3.5x and back. No jump to ~1x, no flash of wrong framing. Take a photo at 2.9x and at 3.3x; framing matches the preview.
3. **AE/AF lock:** long-press a subject → badge + ring. Pan to a bright window → brightness stays fixed. Take a photo → it's exposed/focused like the preview. Tap elsewhere → lock clears, normal focus ring.
4. **Lock reset:** lock, then (a) flip camera, (b) zoom past 3x, (c) switch to Video, (d) background and return the app. Badge gone each time.
5. **Manual focus:** open 'f', set macro, tap the viewfinder → slider closes and AF takes over. Open 'f' again → starts at the last distance.
6. **Exposure while locked:** lock, then drag the sun slider → lock badge clears and brightness follows the slider. HDR ON with a lock → lock clears, HDR frames differ.
7. **Open failure:** open another camera app in split screen (or the stock camera) and switch back → "Camera unavailable — tap to retry" instead of black; tap after closing the other app → preview returns.
8. **Video layout:** in Video mode tap sun, 'f', gallery and flip — each does its own action; open sliders don't sit under the zoom/mode bars. Check gesture nav and 3-button nav.
9. **Sliders after merge:** exposure moves in whole steps with a haptic tick; focus moves smoothly; reset buttons work.

## Loose ends (not in this plan)

- **Lint `MissingPermission` error** at `CameraEngine.openCamera` — present before these changes (verified on the baseline commit `ca2adf9`), so `lintDebug` fails. The call is inside `try/catch (Exception)`, so it doesn't crash, but lint wants an explicit permission check or `@SuppressLint` with a reason.
- **No ViewModel / Camera2 test harness** (JUnit only). Engine behaviour above is covered by the manual checklist only.
- **Small screens:** an open slider (≈310dp) above the measured Video panel may reach the top bar on very short phones — check during item 8.
- **`docs/design/`** appeared during this work and was not created by Claude; left uncommitted.

## Change log
- 2026-10-15 — Plan created from the `/code-review` findings; Steps 1–4 done; waiting for approval.
- 2026-10-15 — Approved ("proceed", recommendations taken). Baseline committed (`ca2adf9`). Steps 1.1–2.2 implemented, one commit each (`f7e9743` … `fae1a11`). New unit tests: PreviewTransformTest, ZoomMathTest, FocusUiStateTest, CameraOpenTrackerTest; full suite passes. Extra fix found while building 1.3: still captures now carry the preview's AE lock / AF lock / manual focus distance (they were silently dropped). Pushed to origin/main (`b26413b`).
