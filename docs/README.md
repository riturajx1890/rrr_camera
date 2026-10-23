# RRR Camera — docs index & roadmap

The one place to see **what's designed, what's planned, and what to do next**. Every piece of work
follows [WORKING_WITH_CLAUDE.md](WORKING_WITH_CLAUDE.md) (the 10-step flow: 5W+H → read-only
root cause → plan → build with tests → verify on device → commit → close out).

Goal: **a universal camera** — one consistent app that runs rrr's own computational photography on
every phone, and taps each phone's vendor extensions where they exist. (It is *not* "vivo's camera
on every phone" — that needs vivo's HAL and is impossible off vivo hardware; see
[design/05](design/05-vivo-reference-and-universal.md) §1.)

---

## The documents

**Design (how it should be built — mature, rev 2):**
- [design/01-app-architecture.md](design/01-app-architecture.md) — layers, boundaries, the target
  architecture (`AppContainer`, `CameraDevicePort`, `CaptureCoordinator`).
- [design/02-camera-session-lifecycle.md](design/02-camera-session-lifecycle.md) — the session
  state machine (`CameraSessionController`), reconciliation, surface ownership.
- [design/03-capture-pipeline.md](design/03-capture-pipeline.md) — shutter → file: acquisition,
  multi-frame processing, ML, encode, commit, video.
- [design/04-ownership-and-concurrency.md](design/04-ownership-and-concurrency.md) — the three
  lifetimes, `ModelHost`, what's serialised, `AppContainer` lifecycle.
- [design/05-vivo-reference-and-universal.md](design/05-vivo-reference-and-universal.md) — what the
  vivo APK taught us + the universal-camera strategy (extensions, fragmentation, the HAL boundary).

**Plans (the tracked work — phases, gates, checkboxes, sign-offs):**
- [PLAN_CODE_REVIEW_FIXES.md](PLAN_CODE_REVIEW_FIXES.md) — camera correctness + UI cleanup (10 findings).
- [PLAN_DESIGN_REVIEW_FIXES.md](PLAN_DESIGN_REVIEW_FIXES.md) — the architecture migration, Phases 0–5.
- [PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md](PLAN_IMAGE_QUALITY_AND_UNIVERSAL.md) — HDR/colour fixes +
  vendor extensions + the device matrix (from the vivo teardown).
- [PLAN_UI_REDESIGN.md](PLAN_UI_REDESIGN.md) — minimal, flagship-style UI, Phases U1–U4.

---

## Status at a glance (2026-10-23)

| Work | Coded | Committed | Device-verified | Blocker |
|---|---|---|---|---|
| Code-review fixes (Phase 1–2) | ✅ | ✅ | ❌ | device tests |
| Design-review Phase 0 (docs) | ✅ | ✅ | n/a | — |
| Design-review Phase 1 (safety) | ✅ | ✅ | 🟡 10 of 12 checks pass (11 partial, 3 needs you) | **check 3 (split screen) + sign-off** |
| Design-review Phases 2–5 | ❌ | ❌ | ❌ | Phase 1 sign-off |
| UI U1 (design tokens) | ✅ | ✅ | ✅ (screenshots) | **owner sign-off** |
| UI U2 (swipe-mode, flip spin, vivo zoom pill) | ✅ | ✅ | ❌ | device check + U1 sign-off |
| Image-quality Q1 (HDR painting) | ❌ | ❌ | ❌ | none — can start now |
| Image-quality Q2/U-Ext/U-Frag | ❌ | ❌ | ❌ | design-review Phase 4 |

The recurring blocker is **device verification of code that's already written**. Clearing it is the
highest-value next action (see below).

---

## The one ordered roadmap

Do these in order. Each item is "done" only when its plan's gate is met and signed off. Items marked
*(parallel)* don't block the main line.

1. **Verify what's already coded, on the vivo phone.** This unblocks everything.
   - Design-review Phase 1 device checklist (12 checks) → sign off.
   - Code-review fixes device checklist (Step 9) → sign off.
   - Side task A (preview zoom + 16:9 video) → sign off.
2. **Sign off UI U1**, then **device-check UI U2** (swipe between modes, flip spin, vivo zoom pill) and commit it. *(parallel with 1)*
3. **Image-quality Q1 — HDR multi-scale fusion + alignment.** Independent, JVM-testable, high-impact
   ("painting" fix). Good to do alongside the device verification. *(parallel)*
4. **Design-review Phase 2** — `AppContainer`, split `CameraConfig`, `CameraDevicePort`.
5. **Design-review Phase 3** — `CameraSessionController` (replaces the Viewfinder-owns-lifecycle hack).
6. **Design-review Phase 4** — `CaptureCoordinator` + **passthrough photos (fixes dull/soft plain shots)** + the two HDR algorithms.
7. **Image-quality Q2** — colour-profile fidelity on the processed path (passthrough is in step 6).
8. **Design-review Phase 5** — memory permits (stops Night/Portrait OOM), tiled Night, benchmarks.
9. **Image-quality U-Ext** — `CameraExtensionSession` recipe (each phone's own Night/HDR/Bokeh). *This is the real "great universal apk" step.*
10. **Image-quality U-Frag** — the multi-brand / multi-tier device matrix. Proves "every phone".
11. **UI U2.1 / U3 / U4** — per-mode top bar, flagship zoom presets, pro features. *(parallel from step 2)*

### Why this order
Reliability before quality before universality: you can't ship good HDR on a session that tears down
mid-shot, and you can't go multi-brand before the coordinator and capability-gating exist. Steps 1–3
are the quick wins available right now; steps 4–6 build the contracts; 7–10 are where "universal
great apk" actually lands.

---

## How to run one piece of work
Pick the next unblocked item above, open its plan, and run the 10-step flow for that step:
5W+H → read-only root cause → plan → "what am I missing?" → pre-flight → build **with tests** →
verify locally → commit → **verify on device** → close out (tick the box, add a change-log line,
get the sign-off). Never tick a box before its device check passes.
