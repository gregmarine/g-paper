# g-paper — Build Plan

**g-paper** is an Android library that embeds a writable/drawable "paper" surface in any app.
It captures pen input and renders content — nothing more. The hosting app owns all data,
persistence, gestures, and app logic. Extracted and redesigned from the Notesprout drawing
engines (`~/git/Notesprout`), which support Generic Android, Onyx (BOOX), and Ratta (Supernote).

## Locked Decisions

| Decision | Choice |
|---|---|
| API scope | Minimal core (stroke capture/render, eraser, templates, pen-activity gate, host content extension point) **plus** selection/drag helpers (lasso capture + drag-move mechanics — the EPD-tricky parts — with callbacks; host owns the data) |
| Modules | Three: `gpaper-core` (generic engine + public API), `gpaper-onyx` (BOOX adapter), `gpaper-ratta` (Supernote adapter) |
| Package / group | `com.symmetricalpalmtree.gpaper` (`.core`, `.onyx`, `.ratta`) |
| Device testing | Build + install demo over adb to connected BOOX / Supernote / generic devices; user verifies ink behavior by eye (EPD overlays are invisible to screencap) and reports back |
| Language / toolchain | Kotlin, JDK 17 (Temurin, pinned via `org.gradle.java.home`), minSdk 29 |
| Component philosophy | The component does not own content. It is paper: it captures pen input and renders what it is told to render. Heavy lifting stays in the host. |

## Architecture Principles (carried from Notesprout, improved)

- **Kill the sibling-copy trap by design.** Notesprout's `RattaNotebookView` is a hand-maintained
  copy of `GenericNotebookView`. In g-paper the shared canvas logic lives once in core
  (a `CanvasPaperView` base); the Ratta engine extends it, overriding only the firmware-ink parts.
- **Engine adapters register themselves.** Core exposes a factory; `gpaper-onyx` / `gpaper-ratta`
  register engine providers (ServiceLoader or explicit registration) so core never depends on them.
  Apps add only the modules for the devices they target. Explicit engine override is supported.
- **Plain data, no serialization opinions.** Strokes are plain Kotlin data classes
  (id, points with x/y/pressure/tilt/time, color, width). The host persists them however it likes.
  Core has near-zero dependencies; the Onyx module carries the BOOX SDK baggage
  (insecure maven repo, jetifier, hiddenapibypass) so generic-only consumers never see it.
- **Host content = renderer extension point.** The host registers content renderers that draw into
  the committed layer (z-ordered relative to strokes) and can provide hit bounds so the selection
  helpers can include host objects. The component invalidates/re-records on request
  (`notifyContentChanged()`).
- **Port the hard-won device knowledge intact**: EPD rules, first-stroke fast-mode pin,
  process-global pen/ink ownership guards, the three Ratta overlay laws, clear-retry ladder,
  hover-based suppressors, registration compensation, pen-activity gate (palm rejection),
  RenderNode committed-content model, erase-path performance rules.

## Working Protocol — Phases, Status, and Context Resets

Each phase = plan → build → test (JVM tests + on-device where applicable) → **commit & push when
green**. Frugal with background agents throughout; work happens mostly inline.

**This file is the project's memory across sessions.** Context is cleared between phases to stay
lean, so PLAN.md must always be self-sufficient:

1. **Status markers.** Every phase carries a status: `⬜ Not started` · `🔄 In progress` ·
   `🧪 Awaiting device verification` · `✅ Complete (commit <hash>)`. Update the marker the moment
   the state changes — never leave it stale at a commit.
2. **Phase close-out ritual** (before the user clears context):
   - All tests green; on-device checks verified by the user where required.
   - Update this phase's status to ✅ with the commit hash, and append a short **Outcome** note
     under the phase: what was built, deviations from plan, and anything the next phase must know.
   - Fold durable, always-relevant knowledge into `CLAUDE.md` (device traps, invariants, build
     facts) — PLAN.md holds status and history; CLAUDE.md holds standing rules.
   - Commit & push. Then the user runs `/clear`.
3. **Phase start ritual** (fresh context): read `CLAUDE.md` and `PLAN.md`, confirm the next
   `⬜`/`🔄` phase with the user, flip it to 🔄, and resolve that phase's open questions before
   writing code. No knowledge from prior conversations may be assumed — if it isn't in the repo
   (or project memory), it doesn't exist.

## Phases

### Phase 0 — Foundation
**Status:** ✅ Complete (commit 0f18be0)
- Gradle multi-module skeleton: `gpaper-core`, `gpaper-onyx`, `gpaper-ratta`, `demo` (app).
- `.gitignore`, seed `README.md`, `CLAUDE.md` (project intelligence, grows each phase), this `PLAN.md`.
- `device-build-install` skill (serials/tiers mirrored from Notesprout).
- Toolchain pinning (AGP, Kotlin, JDK 17), repo hygiene.
- **Test:** `./gradlew build` green with empty modules; demo shell installs and launches.

**Outcome (2026-08-14):** Built as planned, no deviations. Multi-module skeleton at repo root
(core/onyx/ratta libraries + demo app); adapters `api`-depend on core. Toolchain mirrored from
Notesprout (Gradle 8.14 wrapper copied over, AGP 8.11.1, Kotlin 2.2.20, JDK 17 Temurin pin,
compileSdk 35 / minSdk 29). Jetifier + BOOX maven repo deliberately deferred to Phase 3.
`./gradlew build` green; demo shell verified installed, resumed, and rendering on the Supernote
Nomad via adb + screencap. Demo is a plain `android.app.Activity` with a placeholder TextView —
Phase 2 replaces it. Build facts and device rules folded into `CLAUDE.md`; serial/tier table lives
in `.claude/skills/device-build-install/SKILL.md`.

### Phase 1 — Public API Contract
**Status:** ✅ Complete (commit a99dca3)
- Design the full public surface: `PaperView` interface, `Stroke`/`StrokePoint` model, tools
  (pen/eraser/lasso/none), listener callbacks (`onStrokeCommitted`, `onStrokeErased`, `onPenLifted`,
  selection/drag events, raw input passthrough), template/background API, page-size handling,
  content-renderer extension point, engine factory/registration, lifecycle contract
  (resume/handoff/release — the host-facing shape of the ownership guards).
- Written as code (interfaces + models + KDoc) plus `docs/api.md`.
- **Test:** JVM unit tests for models/geometry utilities; compiles into all modules.
- **Checkpoint:** user reviews the API before any engine work begins.

**Outcome (2026-08-14):** Built as planned, reviewed and approved by the user, with one addition
beyond the original bullet: **pen types**. The review surfaced that the single-pen draft ignored the
device-native stroke styles, so `StrokeStyle` (8 abstract values incl. the `DASH`/`CROSS` trail
appearances) was added to `Stroke.style` + `PaperView.penStyle`, with mapping tables and per-phase
implementation bullets (details in the Phase-1 decision entries under Standing Open Questions).
The full surface lives in `gpaper-core` (`PaperView`, pure-JVM models in `model/`, `PaperListener`/
`RawInputListener`, `ContentRenderer`, `GPaper` registry, `Geometry` utils) with `docs/api.md` as the
guided tour; 28 JVM tests green; `./gradlew build` green. Notable contract choices vs Notesprout:
ARGB Int color, batched `onStrokesErased`, listener interfaces with default no-ops, `clear()` fires
no erase callbacks, `clearForContentSwap()` is the page-turn path, `renderToBitmap()` included.
**For Phase 2:** implement `PaperView` in core's `CanvasPaperView`; install the generic provider via
the `GPaper.genericProviderFactory` internal hook (registry is ready and waiting); committed style
renderers first slice per the Phase 2 bullets (richer styles render as `PEN` until implemented).

### Phase 2 — Generic Engine + Demo v1
**Status:** ✅ Complete (commit 90ceadd)
- Port/redesign `GenericNotebookView` into core's `CanvasPaperView`: stylus-only input capture,
  RenderNode committed-content model, live-stroke drawing, eraser hit-testing (AABB pre-filter,
  throttled redraw), template rendering into page rect, pen-activity gate, host-renderer layer.
- Committed style renderers, first slice: `PEN` baseline for all styles, plus the cheap ones where
  practical (`MARKER` translucent flat-cap, `DASH` dashed paint, `CROSS` x-marks along path,
  `FOUNTAIN` pressure-width). Textured
  `PENCIL`/`BRUSH`/`CALLIGRAPHY` may defer (render as `PEN`) — must be hand-rolled portable Canvas
  code, never an SDK dependency in core.
- Demo v1: full-screen paper, pen/eraser/width/color/style controls, clear, stroke feed readout
  (proves the data-out API), one host-rendered sample object (proves the render-in API).
- **Test:** JVM tests (erase geometry, stroke model, bounds); on-device on generic Android
  (tablet/emulator) via adb.

**Outcome (2026-08-14):** Built as planned. `CanvasPaperView` + `StrokeRenderer` +
`GenericPaperEngineProvider` live in `gpaper-core`'s `core/canvas/` (public-but-not-host-API;
Ratta subclasses it in Phase 4 — `drawCommittedContent` is `protected open`, `redrawCommitted`
`protected`). Committed styles first slice as planned: PEN/MARKER/DASH/CROSS/FOUNTAIN real,
PENCIL/BRUSH/CALLIGRAPHY render as PEN. Eraser narrow phase upgraded over Notesprout to
segment-to-segment distance (fast sweeps can't jump strokes between samples; pure-JVM in
`geometry/EraseHitTest`). 51 JVM tests green. Demo v1 in e-ink-first minimal style (decided
this phase), zero non-core dependencies. Verified on the Supernote Nomad (generic engine —
its ink runs the normal View pipeline, so screencap sees it): draw/styles/erase/clear/feed +
host-object move all pass; user eyes-on. **One device-found fix:** palm rejection initially
failed because the palm lands before the pen tip; the gate now counts stylus *hover*
(and the fix uncovered that hover arrives via `onHoverEvent`, not `onGenericMotionEvent`).
`isPenActive` contract updated: writing ∨ hovering + 350 ms tail; tap-like host gestures must
re-check the gate at finger-up. **For Phase 3:** demo already shows `engineId` in its status
line; adb `input` injection can't synthesize stylus toolTypes (UNKNOWN on Supernote) — pen
paths need real hands.

### Phase 3 — Onyx (BOOX) Engine
**Status:** ✅ Complete (commit e9551e7)
- `gpaper-onyx`: TouchHelper raw-drawing pipeline, EPD rules (fast-mode app-scope pin +
  clear-on-close, handwritingRepaint handoffs, updList sizing), process-global `penOwner` guard,
  `resumeDrawing`/`releaseForHandoff` semantics, toolbar/chrome exclusion rects, barrel-button erase,
  leaked-pin healing hook for the host's Application class, HiddenApiBypass init requirement documented
  and wrapped.
- Live style mapping: arm the firmware style per `StrokeStyle` (PEN→0 PENCIL, FOUNTAIN→1, MARKER→2,
  BRUSH→3 NEO_BRUSH, PENCIL→4 CHARCOAL, DASH→5, CALLIGRAPHY→7 SQUARE_PEN, CROSS→4 CHARCOAL as the
  nearest live texture — bake corrects to true x-marks) — `setStrokeStyle` is proven no-restart and
  fast-mode-safe on all five Tier-1 BOOX devices. Verify live↔committed agreement per style.
- Demo: engine indicator, same feature set running on the Onyx overlay.
- **Test:** on-device BOOX checklist (first-stroke latency, erase handoff, no ghosting, exclusion
  zones, app-switch release). User eyes-on since screencap can't see the overlay.

**Outcome (2026-08-15):** Built as planned; full checklist verified eyes-on on the NA5C (first-stroke
latency, all 8 styles live+baked, width/color, eraser, barrel erase, palm rejection, chrome release,
clear, app-switch — all pass). `OnyxPaperView` **subclasses `CanvasPaperView`** (no sibling copy);
core gained protected hooks (`commitCapturedStroke`, `eraseAlong`/`beginEraseSweep`/
`finalizeEraseRedraw`, `markPenDown/Up/InRange/OutOfRange`, `emitRawInput`, `firePenLifted`,
`exclusionRects`). One improvement over the reference: same-frame content swaps coalesce into a
single `handwritingRepaint`. Host entry is `OnyxEngine.register(application)` (bypass + leaked-pin
heal + registration in one). **Three device-found discoveries** (details in CLAUDE.md): (1) BOOX
emits NO pen-approach signal until `TouchHelper.setPostInputEvent(true)` — then the SDK bus posts
`PenActiveEvent`/`PenDeactivateEvent`, now feeding the shared gate; (2) tap-*actions* need a
`PEN_ACTIVE_TAIL_MS` escrow (palm micro-taps beat hover range by ~190 ms; contract in
`PaperView`/api.md, reference impl in the demo — contact size is no discriminator, NA5C reports
none); (3) BOOX hosts need system-bar insets + chrome `releaseRender()` wiring (demo is the
reference). Tilt deliberately captured as 0 on Onyx (per-device scales, no SDK normalizer).
**For Phase 4:** Ratta subclasses the same base; the gate hooks and escrow pattern are ready;
`onPenUpRefresh`/`setPostInputEvent` analogues don't apply (Ratta hover arrives as MotionEvents).

### Phase 4 — Ratta (Supernote) Engine
**Status:** ✅ Complete (commit f464f5b)
- `gpaper-ratta`: `SupernoteInk` binder client + ink map, engine as a subclass of core's canvas view
  (firmware live ink + deferred bake handoff), the three overlay laws, clear-retry ladder,
  hover-based suppressors (barrel/eraser-end/drag), disable-area complement bands + chrome exclusion,
  pen-approach re-arm, registration compensation, process-global `inkOwner` guard.
- Live style mapping from the pen-code sweep: PEN/MARKER/PENCIL→NEEDLE(10), FOUNTAIN/BRUSH→INK(16),
  DASH→4, CROSS→3 (native x stream), CALLIGRAPHY→15 (confirm on-device vs 14; never arm 12 — broken).
  EMR sizing per style from the measured formulas.
- **Test:** on-device Nomad/Manta checklist (live ink, deferred bake at boundaries, erase, ladder
  behavior, suppressors). User eyes-on.

**Outcome (2026-08-15):** Built as planned. `RattaPaperView` **subclasses `CanvasPaperView`**
(sibling-copy trap stays dead); core gained the seams `recordCommitted()`/open `redrawCommitted`,
`bakeAfterCommit()` (deferred-bake), `rendersLiveStrokes`, `isPenDown`, plus the model-side
exclusion split `setExclusionRects` always promised. `gpaper-ratta` is **zero-dependency**
(direct firmware Binder — `SupernoteInk` client; `RattaInkMap` is pure Kotlin with its grey
thresholds pinned by 7 JVM tests). Live style mapping as planned (PEN/MARKER/PENCIL→NEEDLE 10,
FOUNTAIN/BRUSH→INK 16, DASH→4, CROSS→3, CALLIGRAPHY→15 — 15 looked right on the Nomad, 14 remains
the fallback). Host entry is `RattaEngine.register()` (no Application needed). Demo needed only
the registration line — its toolbar sits above the paper, so the complement bands shield it with
no exclusion rects. **One device-found discovery** (now in CLAUDE.md as the fourth overlay law):
the bake handoff must issue `clearAll` *between* node record and `invalidate`, else the clear can
pair with a stale in-flight frame and the just-written ink vanishes until a later repaint (seen
with the demo's input-rate status updates; the reference never hit it); the clear ladder now also
arms after every bake handoff as a ≤450 ms self-heal. Verified eyes-on on the **Nomad**: live
ink, all 8 styles, bake at tool/toolbar boundaries, erase + ladder, barrel erase, palm gate,
clear, app-switch. **Manta verified eyes-on too** (same session, once connected): engine selected
via the min-dim ≥ 1600 split (+3 px registration branch active, session claimed 1920×2399),
registration/bake/erase/styles all pass — both Ratta Tier-1 devices are green.
**For Phase 5:** trail codes are already in `SupernoteInk.Pen` (`DASH` 4 at EMR 300, `CROSS` 3);
drag-move must suppress from the hover stream (law 3); `armOverlayClearLadder()` is the lift-wipe.

### Phase 5 — Selection & Drag Helpers
**Status:** ✅ Complete (commit a32c3ce)
- Lasso capture in all three engines: canvas trail (generic), hardware trails (BOOX `DASH`, Ratta
  `LASSO_DASH`), selection box overlay, tap-to-dismiss, drag-move mechanics (A2 mode on BOOX,
  hover suppress on Ratta) — all firing callbacks with stroke ids + translated geometry; host
  applies the move to its data and confirms. Host content participates via renderer hit bounds.
- Demo: lasso select strokes + the sample host object, drag them, show the callback payloads.
- **Test:** JVM hit-test tests; on-device passes on all three engine types.

**Outcome (2026-08-15):** Built as planned, plus two user-approved scope additions. The whole
selection/drag state machine lives once in `CanvasPaperView` (outline capture, 8 dp tap-vs-outline
extent classifier, box overlay on inflated bounds, drag with hidden-strokes re-record + translated
drag layer), driven through protected seams (`lassoTryBeginDrag`/`lassoOutlineStart`/
`completeLassoOutline`/`lassoDrag*`/`selectionBoxContains`/`onSelectionDragVisual`); pure-JVM
`LassoHitTest` (strokes any-point-in-polygon, host `HitTarget`s polygon-rect) — 72 JVM tests green.
Onyx drives the gesture from the raw callbacks with the firmware DASH trail (A2 fast mode during
drag); Ratta arms the firmware dash pen (code 4, EMR 300) with the law-3 hover drag-suppress and
ladder trail wipes. **Additions:** (1) `ContentRenderer` live-drag pair — exclusion-aware
`draw(canvas, excludedContentIds)` + `drawObject(canvas, contentId)` — so opted-in host objects
truly drag (demo implements it); (2) finger interaction with the active selection (single-finger
drag inside the box, finger tap outside dismisses; palm-gated: `isPenActive` refusal, mid-drag pen
cancel, multi-touch kill, escrowed dismissal). **Three device-found discoveries** (in CLAUDE.md):
Onyx trail render must arm at first *move*, never pen-down; Onyx frames generated during a live raw
contact are withheld and a damage-free pen-up invalidate never repaints (tap-dismiss needs explicit
`handwritingRepaint` + 250 ms retry); Ratta armed-clear flush must move from ACTION_DOWN to the
hover stream (a down-time clear pairs with a frame into the new trail and eats its first dashes —
Nomad-visible, Manta-invisible; latent in the reference). Verified eyes-on on NA5C + Nomad + Manta:
outline/select, drag (pen + finger), host-object live drag, tap-to-dismiss (pen + finger), barrel
erase in lasso, tool-switch dismissal — all pass. **For Phase 6:** the generic engine's software
dashed trail (`rendersLiveTrail` base path) is the one Phase-5 surface not yet eyes-on-verified —
cover it in the parity audit on a generic device (MIP11).

### Phase 6 — Hardening & Publishing
**Status:** ✅ Complete (commit 0f23f5c)
- Parity audit: shared logic truly shared (no sibling drift), lifecycle/rotation/multi-view checks,
  perf rules verified (no per-stroke re-tessellation, erase throttling).
- `maven-publish` setup so apps can consume via JitPack (or mavenLocal for development).
- Demo polish: per-device capability notes screen.
- **Test:** full build + all tests + a consuming-app smoke test (demo consumes published artifacts
  path, or a scratch consumer project).

**Outcome (2026-08-15):** Built as planned. **Parity audit:** the shared-base design is holding —
the whole selection/drag/erase/commit state machine lives once in `CanvasPaperView`, both device
engines drive only the protected seams, and the perf rules verified (committed layer re-records only
on content mutation, 60 ms erase/lasso throttles, `onDraw` blits the RenderNode). One gap found and
fixed: `OnyxPaperView` never re-applied `setLimitRect` after the pipeline opened, so a resize
(rotation, insets change) would clip raw input to stale bounds — now re-applied in `onSizeChanged`
(Ratta already re-ran its whole setup there). **Publishing:** mavenLocal-only (decided this phase);
`maven-publish` on the three library modules, coordinates
`com.symmetricalpalmtree.gpaper:gpaper-{core,onyx,ratta}:0.1.0` centralized in `gradle.properties`,
sources jars included; POMs verified correct (core at compile scope, Onyx SDK deps at runtime
scope). **Smoke test:** `consumer-smoke/` is a committed standalone consumer project (own
settings/properties, not part of the root build — see its README) that builds a real host app
against the published artifacts, including the full BOOX consumer story (boox repo, jetifier, label
override, pickFirsts). **Demo:** capability-notes screen (Notes button → per-device sheet: panel
info, registered engines with availability, engine-specific notes, common contracts); while open the
engine parks in `Tool.NONE` so firmware ink can't paint under the overlay, previous tool restored on
close. **Verified eyes-on:** MIP11 (generic engine — the software lasso trail, the last unverified
Phase-5 surface: outline trail, box, drag pen+finger, dismiss — all pass), G102 (Onyx regression +
notes screen + pen-does-not-ink-while-notes-open), plus NA5C/Nomad/Manta installs and notes screen.
G102 reproduced the BOOX install-race disabled-package trap (`enabled=3`, healed with `pm enable`) —
now known beyond NA5C. **For Phase 7:** the Onyx resize fix is the only Phase-6 engine-code change;
review the whole library per the phase plan.

### Phase 7 — Code Review
**Status:** ✅ Complete (commit 95fb86c)
- `/code-review` over the whole library (frugal on agents), fix findings, re-run tests on-device
  where the finding warrants.
- **Test:** everything green after fixes; commit & push.

**Outcome (2026-08-15):** `/code-review high` over the three library modules produced 9 verified
findings; all fixed. Core: pointer-source hover was processed twice (the platform delivers the same
MotionEvent to `onHoverEvent` then, unconsumed, to `onGenericMotionEvent` — hosts saw every HOVER
duplicated; now deduped via the shared `isPointerSourceHover` predicate), and a stylus DOWN inside
an exclusion rect now pulses the gate tail. Onyx: EventBus keep rules now ship via
`consumer-rules.pro`; the async limit-rect restore compensation moved inside `openRawDrawing` (all
reopen paths covered); focus-gain routes through `resumeDrawing` (light re-arm after dialogs);
dismissal-repaint retry guarded; `emitRaw` dedup. Ratta: registration compensation/suppressors no
longer run twice per hover sample (offset was doubling to +4/+6 px); cancelled draw contacts wipe
their phantom firmware ink via the gesture-trace ladder (`contactInking` latch);
`flushArmedOverlayClear` enforces the `inkOwner` guard. **One device-found discovery during
verification** (NA5C, now in CLAUDE.md): the SDK's `onPenActive` callback is Handler-marshalled, so
a backlog of stale reports can flush after the raw-thread `PenDeactivateEvent` and permanently
re-latch the palm gate (finger selection drag/dismiss refused) — the callback now contributes
nothing while the bus is subscribed, pulse-tail fallback otherwise. Verified eyes-on: Nomad + MIP11
full pass first round; NA5C full pass after the gate fix. 72 JVM tests green. **For Phase 8:** no
open engine work; documentation only.

### Phase 8 — Documentation & Release
**Status:** ✅ Complete (commit c4f6fa0, tag v0.1.0)
- Full `README.md` (the front door: what/why/quickstart), `docs/integration-guide.md` (per-device
  module setup incl. BOOX repo/jetifier/hiddenapibypass and Supernote zero-dep story),
  `docs/architecture.md`, `docs/api.md` finalized, host-responsibilities guide (gestures, undo/redo,
  persistence), finalize `CLAUDE.md`.
- Tag `v0.1.0`. Commit & push.

**Outcome (2026-08-15):** Documentation-only phase, built as planned, no code changes. README
rewritten as the front door (features, module table, quickstart, doc index, build); three new
docs: `integration-guide.md` (mavenLocal artifacts; per-family setup — generic bare,
Ratta zero-dep, the four BOOX consumer pieces: repo/jetifier/label override/jniLibs packaging —
plus view wiring and the lifecycle table; `consumer-smoke/` cross-referenced as the working
example), `architecture.md` (module graph, shared-base design, rendering model, both engines'
device knowledge incl. all four Ratta overlay laws, gate, testing strategy),
`host-responsibilities.md` (persistence patterns, page turns, an undo/redo replay table, the
full palm-gating contract incl. escrow, content-renderer duties, chrome cooperation, a
"must NOT do" list). `api.md` reframed from Phase-1 contract to v0.1.0 surface (phase jargon
removed, docs cross-linked). CLAUDE.md gained the doc list + the rule that public-surface/build
changes update the matching doc in the same commit. `./gradlew build` green (72 JVM tests).
Tagged `v0.1.0` at the close-out commit. **For Phase 9:** library is released at 0.1.0;
recognizers land as a post-release feature per the phase plan.

### Phase 9 — Gesture Recognizers: Smart Lasso & Scribble Erase (post-v0.1.0)
**Status:** ✅ Complete (commit d7ddd0a)
- Two pen-gesture recognizers, ported from Notesprout and improved: **smart lasso** (a quick
  closed pen stroke — non-lasso tool — detected as a lasso attempt) and **scribble erase**
  (a dense zigzag over content erases it). Both are opt-in, default **off**
  (`smartLassoEnabled` / `scribbleEraseEnabled`), active only in `Tool.PEN`.
- Reference: Notesprout `docs/lasso-and-gestures.md` (full spec + thresholds) and
  `apps/notesprout_android/.../notebook/NotebookConstants.kt`. **The reference triplicates the
  recognizer logic across its three sibling NotebookViews — do not copy that.** In g-paper the
  recognizers are pure-JVM `geometry/` code (JVM-testable) and the wiring lives once in
  `CanvasPaperView`'s commit path; device engines contribute only their ink-retraction chrome.
- Recognizer gates (from the reference, re-verify while porting): smart-lasso = velocity
  ≥ 0.5 px/ms + first-to-last closure ≤ 50 dp + winding ≥ 270° around centroid; scribble =
  bbox diagonal ≥ 40 dp + pathLength/diagonal ≥ 3.0 + ≥ 2 direction reversals (noise-filtered).
  Precedence: smart-lasso → scribble → normal stroke; an empty hit test falls through to a
  normal committed stroke (writing "o" over blank paper stays ink).
- Hit tests reuse existing machinery: smart-lasso feeds `LassoHitTest` + the Phase-5 selection
  state machine (fires `onSelectionCreated`); scribble reuses the erase hit-test path
  (whole-stroke, host content via existing hit targets) and fires erase callbacks. Hosts own
  undo, so decide at phase start how the gesture stroke itself is reported (Notesprout
  saves-then-deletes it for undo; g-paper likely never commits it but may need a callback
  carrying its geometry so hosts can offer restore).
- **The hard part is EPD ink retraction:** the recognized gesture stroke's live ink is already
  on-panel and must be wiped — Onyx `handwritingRepaint` + retry (withheld-frame rules), Ratta
  clear-ladder/bake machinery. New territory for the ladder; needs eyes-on on Nomad **and** Manta.
- **Test:** JVM recognizer + hit-test tests; on-device across all three engine types
  (false-positive checks while writing normally are part of the checklist).

**Outcome (2026-08-15):** Built as planned with three phase-start decisions (user-approved:
smart lasso auto-switches tool→LASSO and restores PEN when the session's selection lifecycle
ends; scribble reports through the existing `onStrokesErased`, strokes only, one batch; the
gesture stroke is never committed or reported) and **one deviation from the planned
precedence** (device-found on the Nomad): scribble-shape is classified FIRST and is exclusive —
real zigzag scribbles routinely satisfy the loop gates too (a spiky coil passing BOTH gate sets
is pinned in a JVM test), so a scribble-shaped stroke is never a smart lasso and an empty-hit
scribble falls to ink, never to lasso. Related recognizer fact: the winding gate cannot reject
closed retraces (nearly any closed path winds ≥360° around its own centroid) — the
empty-hit-test fallthrough is the real guard. Architecture as planned: pure-JVM
`geometry/GestureRecognizer` + one detection point in `commitCapturedStroke`; engines contribute
only ink retraction via the new `onGestureStrokeConsumed` seam (Onyx render-off + dismissal
repaint + retry at contact end; Ratta `releaseGestureTrace` ladder — verified on Nomad AND
Manta). **API addition beyond plan:** `PaperListener.onToolChanged` — a pen tap-away dismisses
at pen-down but restores PEN at pen-up, so reading `tool` inside selection callbacks is unsound;
component-initiated tool changes are now announced (demo toolbar sync is the pattern).
**Biggest device-found discovery (Nomad, via a Notesprout control test):** progressive ink lag
while writing, unrelated to the recognizers — the demo presented app frames mid-writing, and on
Supernote every such frame pays a masking cost against the frozen overlay pixels that grows with
the accumulated unbaked ink; the input-rate raw HOVER stream (which slipped the demo's `!= MOVE`
filter) made it ~100 Hz (Manta measured 1182 frames / 65% janky in one short session). Fix +
new standing rule: hosts present NO frames while `isPenActive` (demo defers status via the gate;
~30–50 frames/session after). 86 JVM tests green (14 new). Verified eyes-on: MIP11, NA5C,
Nomad, Manta — full gesture checklist incl. false-positive writing on all four.

### Phase 10 — Graphite: the textured PENCIL committed renderer (post-v0.1.0)
**Status:** ✅ Complete (renderer approved on the panel 2026-09-03, as the upright hairline of Phase 12; the tilt half was withdrawn there)

Requested by **Paintsprout Onyx** (`~/git/Paintsprout`, branch `onyx`, `apps/paintsprout_onyx/ONYX_PLAN.md`),
whose entire arc 1 is a graphite pencil on white paper. Today `StrokeStyle.PENCIL` falls through to
the `PEN` branch (`core/canvas/StrokeRenderer.kt:61`) — uniform width, no grain. Phase 2 deferred
the textured styles deliberately; this phase pays `PENCIL` off. `BRUSH` and `CALLIGRAPHY` stay
deferred.

- **Real grain in `StrokeRenderer`** for `PENCIL`: graphite texture along the path, and
  **pressure → darkness**. Portable Canvas code only — core has near-zero dependencies and no
  device SDK may enter it.
- **Deterministic grain.** Seed the texture from the stroke id, never from a running RNG: a host
  reloading a page re-renders every committed stroke, and a grain that reshuffles on reload is a
  drawing that changes behind the artist's back. This is the single most important constraint in
  the phase.
- **Pressure carries everything; tilt carries nothing.** `OnyxPaperView.kt:618` hard-zeroes tilt —
  the fleet survey found per-device tilt scales with no SDK normalizer, so tilt is unusable until
  calibrated. Ratta's firmware path supplies tilt, so the renderer may *read* it, but must look
  right with `tilt = 0` because that is what BOOX will always deliver.
- **Draw grain as geometry, not as a mask filter.** Carried knowledge from Paintsprout's Wacom app
  (`apps/paintsprout_android`, `paint/Tool.kt:215` holds its pencil profile): grain and bristle
  marks are drawn as meshes with per-vertex colour because a `BlurMaskFilter` on a software canvas
  measured twice the single largest per-frame cost there. Geometry is also the only way a mark can
  carry strength that varies along its length.
- **`StrokeRasterizer` must match the live view exactly** — the offline door renders through the
  same code, so a host compositing its own content bakes pixel-identical graphite.
- **Live vs. baked mismatch is a finding, not a defect to hide.** Onyx maps live `PENCIL` to the
  firmware's `STROKE_STYLE_CHARCOAL` while the bake is ours; Ratta maps it to `NEEDLE`, which is a
  plain solid line and will disagree more. Measure the pen-up "pop" on both platforms and write
  down what it looks like — the hosts need to know before they decide whether to care.
- Demo gains a pencil control; `docs/api.md`'s committed-renderer status line and the
  `StrokeStyle` KDoc table update in the same commit (public-surface rule).

**Test:** JVM tests for the deterministic parts (grain sampling is pure — same stroke id and points
in, same texture out; a re-render must be byte-identical). On-device: **NA5C** (the Paintsprout
Onyx target) and one mono BOOX panel for contrast, plus a Supernote for the `NEEDLE` mismatch, plus
MIP11 for the generic engine on LCD. Live ink is the user's eye; committed grain screenshot-verifies.

**Publishes:** 0.1.7, then **0.1.8** with the live-mapping fix the device pass found. Both published.

**Outcome (code complete; the panel has not seen it yet).** `PENCIL` renders as graphite:
`geometry/GraphiteGrain.kt` works out which specks of the paper's tooth caught the lead,
`StrokeRenderer.drawPencil` puts them down. 15 new JVM tests, whole suite green,
`build` green, 0.1.7 in mavenLocal.

- **Graphite is spatial, not tonal, and that is the decision the phase turns on.** The mark
  is flecks with bare paper between them; pressure fills in more of the tooth rather than
  tinting a solid line more deeply. Chosen over carrying the Wacom app's tonal five-lane
  mesh across because (a) an e-ink panel with a handful of grey levels dithers any
  continuous grey it is handed, inventing a texture on top of ours, while a mark already
  made of black flecks and white paper needs no dithering at all, and (b) the Wacom mesh was
  judged right *beside a surface model supplying the gaps*, and the host that asked for this
  draws on plain white paper with no surface behind it. One system has to carry the tooth,
  so the pencil carries it.
- **Pressure moves coverage and darkness; width never moves.** Requested that way by the
  host, and it keeps one variable in play on a panel that cannot show two.
- **Tilt stays unread**, as planned. Not because the pen is deaf — BOOX delivers `tiltX`/
  `tiltY` on every raw point, and the NA5C's spans are sane (`-43..55` / `-13..38`) — but
  because the fleet survey found one model reporting roughly a hundred times the others with
  no `getMaxTilt()` to normalize against. Reopening that is **a phase of its own**: per-model
  characterization by hand, unknown models staying at zero. It is what the side-of-lead
  regime (lighter, broader, streakier as the pen lays over) would need, and it is the single
  biggest thing this pencil is missing.
- **The determinism constraint became stronger than the plan asked for.** The plan wanted no
  reshuffle on reload; the grain also must not reshuffle at **pen-up**, because the live
  preview and the bake run through the same renderer and a stroke that re-textures the
  instant the pen lifts makes every mark end in a flinch. So `CanvasPaperView` now mints the
  stroke's id when the contact starts (`pendingStrokeId`) instead of at commit, and the live
  preview seeds off the id the stroke is *about to* be committed with. Stations are placed at
  fixed arc length from the first point, never at input-point indices, so the flecks already
  behind the pen do not move when the next sample lands — pinned by a test that renders a
  10-point prefix and a 40-point stroke and demands the prefix match exactly.
- **`StrokeRenderer.draw` gained a `seed: Int`** (defaulted, so nothing else changed).
  Callers holding a `Stroke` pass `id.hashCode()`; that is the whole public-surface delta.
- **Two flaws the offline preview caught that no test would have.** The lanes of tooth were
  spread endpoint-to-endpoint across the mark, so the two outermost lanes sat exactly on the
  lead's rim and took the full edge falloff — survivable on a broad lead with seven lanes
  between them, ruinous on a fine one where those two lanes *are* two thirds of the mark: a
  hard-pressed fine lead came out patchy grey instead of a firm dark line. Lanes are cell
  centres now. And the fleck diameter floors the apparent width: a mark measures about
  `width + 2 px` however fine the lead, so below ~2 px a lead stops getting finer. Both are
  written into `docs/api.md` because a host picking pencil sizes needs the second one.
- **The demo needed no change** — its Style button already cycles every `StrokeStyle`, so
  `PENCIL` was always reachable and now draws graphite.
- **The device pass found the live-vs-baked pop, and it was a width collapse, not a texture
  difference — 0.1.8 fixes it by remapping the live style.** `PENCIL` armed the firmware's textured
  charcoal (4), which is a *stamp* pen: BOOX multiplies its nominal width by
  `NoteConstant.CHARCOAL_STROKE_WIDTH_EXTRA_SCALE = 5.0` before rendering, because the grain bitmap
  is scaled to the stroke and below roughly 20 px no texture can exist at all. So a 6 px pencil
  previewed about 30 px wide and committed 6 — the mark shrank to a fifth of itself the instant the
  pen lifted, and it read as the *bake* being broken rather than the preview. It now arms the plain
  even line (`STROKE_STYLE_PENCIL`, 0): live and baked agree on the mark's size and differ only in
  grain, so a stroke **gains its tooth** at pen-up instead of shrinking.
  **The general lesson, worth more than the fix:** a preview that lies about width is far worse than
  one that lies about texture, because width is what the hand aims with — and the firmware's
  per-pen-kind width multipliers are not cosmetic. Any future style armed against a BOOX texture pen
  (`CHARCOAL`, `CHARCOAL_V2`, `NEO_BRUSH` ×2.0) has to account for its scale factor or accept the
  same collapse. `CROSS` still arms charcoal deliberately — it is approximating a texture there, not
  a width, and the bake corrects it to true x-marks.
- **Still owed, and the reason this is 🧪 not ✅:** the on-device pass **of the pencil itself**. The live-vs-baked pop
  (Onyx previews `PENCIL` as firmware `STROKE_STYLE_CHARCOAL`, Ratta as a plain `NEEDLE`
  line) has not been looked at, and neither has how the grain reads on a Kaleido panel. The
  constants in `GraphiteGrain` are all named and commented for exactly that pass; the light
  end in particular (a feather touch deposits well under one fleck per tooth, by design) is
  the most likely thing to want moving.

### Phase 11 — Tilt on Onyx: the pencil's other half (post-v0.1.0)
**Status:** ✅ Withdrawn in Phase 12 (0.1.24) · **Publishes:** 0.1.9 → 0.1.23 (all published) · The measurement stands; the policy of driving width from the lean was drawn with and rejected by the artist.

Opened by Phase 10's own device pass. The pencil's grain was right and its *width* was not: laid
over, the firmware's live ink drew several times wider than the bake, and the mark visibly collapsed
at pen-up. Two wrong turns on the way to the cause are worth keeping, because both are easy to
repeat.

**Wrong turn one — the wrong code path.** The collapse was first blamed on
`NoteConstant.CHARCOAL_STROKE_WIDTH_EXTRA_SCALE = 5.0`. That constant is one BOOX's *own Notes app*
applies before calling in; nothing multiplies on our behalf. And the "texture pens need width ≥ 20"
finding it was reasoned from came from the **NeoPen software renderers**, a different path from the
firmware overlay this engine uses. An inference from a neighbouring code path was stated as if it
had been measured. It had not.

**Wrong turn two — dismissing style 6 on a one-line description.** `CHARCOAL_V2` was written off as
"textured, much thicker than style 4" without a test. It turned out to be the one the artist wanted:
same tilt behaviour, better grain on a Kaleido panel.

**What the measurement actually found.** A hand drew at three deliberate angles with per-stroke tilt
logged, 1300–1600 samples each. `hypot(tiltX, tiltY)` **is degrees from vertical, directly**: a
deliberate upright read a mean of 9.2, a deliberate 45° read 44.3, flat read 75.2. No scale factor,
no fudge. The five-device survey's fear — that tilt is unusable because the fleet reports it on
incompatible scales — is true *across* models and false *within* one that has been measured.

**What landed:**

- `gpaper-onyx` supplies tilt in radians for models on a **measured** allowlist (`NoteAir5C` today),
  and zero for everyone else. Zero is not a degraded mode: it means a pencil held upright, so an
  unmeasured device still gets a pencil. A plausibility ceiling backstops a firmware change that
  moved the scale. **Adding a model is a measurement, never an inference** — the rule this phase
  exists to enforce.
- `GraphiteGrain` widens the mark with tilt, on a curve **fitted to what this firmware does**
  (≈1× at 9°, 2.5× at 44°, 5.5× at 75°) rather than imported from Paintsprout's Wacom pencil, whose
  profile stays thin until nearly flat and blooms far later. Matching the panel beat matching the
  sibling app. Tilt is read **per station**, not once per stroke, because a shading stroke is a hand
  rolling the pencil over as it travels.
- Onyx arms `STROKE_STYLE_CHARCOAL_V2` for `PENCIL`. `TouchHelper`'s entire pen surface is
  `setStrokeStyle` / `setStrokeColor` / `setStrokeWidth` — verified by `javap` on the AAR — so a
  textured live style cannot be had without its tilt response. The answer was to match it, not fight
  it.
- 7 new JVM tests pin the curve, its monotonicity, the clamp past flat, the per-station broadening
  and that tilt does not disturb determinism.

**The general lesson, worth more than the fix:** a live preview that lies about **width** is far
worse than one that lies about texture. Width is what the hand aims with, and the artist reads the
collapse as the *bake* being broken.

**0.1.10 — refitted against the artist's eye, and the flank made paler.** The first curve came from
*estimating* the firmware's live widths and landed at half of what was needed: upright was already
right, tilted needed about twice the girth. Refitting with the origin pinned moved the exponent as
well as the gain — **1× at 9°, ≈4.9× at 44°, ≈10.9× at 75°.** Pinning the origin is not negotiable:
upright is the width the artist chose from the tin, and a pencil that does not draw the width it was
set to is a broken tool rather than a differently-tuned one.

The same release added **tilt lightening**, which the artist asked for on the same look. A lead laid
over spreads the same graphite across a broader band and leaves less of itself on any one peak, which
is why shading with the side of a pencil comes out grey however hard you lean. It reduces *coverage*
rather than fleck darkness — tone in this renderer comes from how many specks of tooth catch, and
darkening the flecks instead would have quietly turned a spatial texture back into a tonal one.
Anchored at 0.45 at full lean, the figure Paintsprout's Wacom app judged against real pencils.

Cost check, since the curve got much steeper: a full-screen broad lead laid flat is ≈47k flecks —
three `drawPoints` calls, and well inside the 240k cap.

**0.1.11 — grain density, set by photograph rather than by eye.** The artist photographed the same
three strokes live on the panel and again after the bake. Measuring them settled two things that
looking could not.

**The width was already right, and the first reading said otherwise.** Thresholding the photos
high enough to segment cleanly made the baked bands look ~30% narrower — but that was the threshold
discarding the bake's pale outer flecks. At a threshold low enough to keep them the extents match
within 4% at all three angles. *A binary threshold cannot measure a texture whose whole nature is
partial coverage;* the honest statistics are threshold-free ones. Total ink mass per unit length
was the one that answered it.

**By that measure the bake laid down ~30% less graphite — and by the same amount at every angle.**
Flat across tilt is what identifies the cause: the upright stroke gets no tilt-lightening at all and
was still 0.68×, so this was baseline coverage, not the lightening being too strong. [EDGE_BARE]
(0.55 → 0.32), [SKATE_DEPTH] (0.28 → 0.16) and [FLECK_PX] (2.3 → 2.55) came up together, chosen so
the factor is **flat across the whole pressure range** — the light-to-hard response had already been
approved and must not move while fixing something else. Most of it was the rim: a mark giving up
half its coverage at the edge spends a lot of its width on almost nothing.

**0.1.12 — the firmware overdraws, and the correction goes in the engine, not the renderer.** A
second photo pair, after the density fix, showed the bake a uniform **0.76× the live width** — stable
at 0.72–0.80 across every sensible threshold and, again, *the same at all three angles*, which
exonerates the tilt curve and points at the base width. `CHARCOAL_V2`'s stamps overhang: its mark is
about 1.3× the width handed to `setStrokeWidth`.

Both paths run through one `penWidth`, so they can only be decoupled inside g-paper — and **which
side to correct is the whole decision.** Widening the bake to meet the firmware would have made
`Stroke.width` a per-device fiction, so a host compositing its own ink through `StrokeRasterizer`
would get a different answer from the one on screen. Dividing the width the *engine* asks for keeps
`Stroke.width` meaning the width of the mark everywhere. It also costs the live ink nothing: a host
that scales its pen widths up to suit hands the firmware exactly the number it got before, so the
EPD's appearance is untouched and only the bake moves.

**0.1.13 — the grain had a direction, and graphite has none.** Photographing the panel's ink beside
ours *under magnification* showed what neither the eye at arm's length nor any aggregate statistic
had: our flecks were combed into short dashes running **along** the stroke, while the panel's speckle
was fine and isotropic. The cause was structural — a fleck is wider than the lattice pitch that
spaces it, so the same lane recurring at the same offset station after station fused its flecks into
a line. Fixed by sliding the whole comb sideways by a random fraction of a lane at every station:
one hash, and the only thing that gave the texture a direction is gone.

The grain also came **finer** in the same release (pitch 2.55/1.7 → 1.65/1.1) because the panel's
speckle is visibly smaller-grained than ours was, and coarse grain reads as gravel. Scaling pitch
and fleck by the same factor leaves coverage — and therefore density — untouched, which is what
made it safe to change texture and density independently.

And [LEVELS] went 3 → 6. Three was argued for on the grounds that more levels turn a spatial texture
tonal; the artist reported the pressure ramp *stepping* where the panel graded smoothly, and the
reason is that **coverage saturates once the tooth is full**, so past that point the darkness ramp is
the only thing still carrying pressure and three steps cannot carry it.

**Two lessons:** an aggregate statistic cannot see structure — mass, extent and coverage were all
being matched while the texture was plainly wrong in a way a magnified crop showed instantly. And a
combed texture at a given coverage does not *look* like an even scatter at the same coverage, so a
density judgement made over a structurally wrong grain is not worth acting on.

**0.1.14 — the grain was made of chains, and chains look like hair.** 0.1.13 removed the texture's
*direction* but not its *connectedness*: the artist still saw it, and named it exactly —
"pipe cleaner". A pixel-level `screencap` of the re-baked strokes (the bake is screencap-visible, so
this needed no camera at all) showed why. **A fleck wider than the lattice that spaces it cannot
help but touch its neighbours**, and once flecks touch they stop being specks and become little
worms a fleck thick and several long — half a millimetre of connected bristle at 300 dpi. The
panel's own charcoal, magnified, is essentially a one-pixel dither: nothing in it is connected.

The same fault explains the report that Paintsprout's Wacom app has always looked like this too.
Its grain is drawn as continuous *lanes* running along the stroke. Different geometry, same
mistake — **graphite laid down as connected geometry looks like hair, whichever way the geometry
runs.**

The cure is that the fleck is now sized **against the pitch, and ramped by darkness**: about one
pitch at the pale end, where specks must stand alone, and over two at the dark end, where they
should flood together so a hard-pressed line is solid rather than a grey mesh. In between, chains
are ~1 px and under the eye's reach. It carries pressure as well, which is welcome — coverage
saturates once the tooth is full, so past that point a growing fleck is the only thing left to
darken with. The whole lattice also came finer (pitch 1.1 → 0.8). Ink mass per tone was held within
about 10% end to end while all of this moved, checked by simulation before shipping.

**0.1.15 — the pipe cleaner, actually found: noise that becomes shape.** 0.1.13 and 0.1.14 each
removed something real about the grain and neither touched what the artist was seeing, which was the
signal that the fault was not in the grain at all. The clue that cracked it was his own: *the Wacom
app has always looked like this too* — and those two renderers share almost nothing. What they share
is that **both drive pencil width from raw tilt.**

A digitizer's tilt jitters by several degrees sample to sample; a hand cannot roll a pencil that
fast. One measured stroke on a NoteAir5C swung 65.7°–85.6° along its length, which through the width
curve is a 9×–13× swing in how broad the mark should be. Fed in raw that becomes geometry: both
edges ripple at the sample rate and the stroke grows a fringe of hairs. Rendering the same stroke
with the reading smoothed put the two side by side and settled it in one image.

The lean is now averaged over ~40 px of arc — **causally**, over the path already covered and never
over samples that have not arrived, so a prefix still renders identically to the whole stroke.
Pressure stays raw on purpose. **The rule worth carrying: noise that becomes *shape* must be
smoothed; noise that becomes *tone* need not be, because there it is doing the same job the tooth
is.** Two tests pin it — a jittering reading may not wander an edge more than a steady one, and a
deliberate roll must still broaden the mark, because smoothing must not flatten the gesture it
exists to render.

**0.1.16 — the pipe cleaner, at last, and it was never the grain.** Three releases had each removed
something real about the texture and the artist reported no change at all from any of them. The
mistake in the search was one of *scale*: the fault was inspected at 10× pixel zoom, where a bristle
is one pixel wide and looks like ordinary speckle, and it is unmistakable **at life size**. Viewing
the same stroke at 1× and 2× showed it in a second — transverse striations combing the mark.

A cross-section of grain is laid perpendicular to the pen's direction, and that direction was taken
from **one adjacent pair of raw samples**. At 2 px sample spacing, 0.35 px of digitizer jitter swings
the computed angle with a standard deviation of ~14°, ranging past ±35°. Every comb of flecks is
rotated by that much, and the error is multiplied by the half-width of the mark — on a lead laid over
at 80-odd px, a 30° error throws its flecks tens of pixels out of line. Rendering one clean path and
the same path with 0.35 px of jitter, side by side, produced a textbook pipe cleaner and settled it.

Now smoothed over ~10 px of arc, causally, exactly as the lean is. **The general rule, stated twice
over in two releases and worth more than either fix: noise that becomes shape must be smoothed. And
when a rendering fault survives redesigning the renderer three times, stop working on the renderer —
the input, or the frame the output is placed in, is wrong.** Also worth keeping: **inspect a texture
at the size it will be looked at.** Every wrong diagnosis in this sequence came from magnifying past
the scale the defect lives at.

**0.1.17 — the ends were chisels.** With the texture finally right, the artist compared the ends
against BOOX's own Notes app: theirs finish in a rounded dome, ours in a straight cut clean across
the mark with corners on it. **A lead meets the paper as a disc**, so the ink ends in a half-round of
the mark's own half-width — walking out past the end and shrinking the half-width along a circle is
that disc, drawn the only way this renderer knows how.

Ordering matters: the touch-down cap is laid **before** the body, so everything already on the paper
keeps its index as the stroke grows, and only the lifting cap moves with the pen — which is what the
real tip does. The prefix-stability test was tightened rather than loosened to say exactly that: the
guarantee covers ink already laid down and stops at the pen.

**0.1.18 — the smoothing filter had a startup transient, and it began every broad stroke with a
hook.** Introduced by 0.1.16 and spotted by the artist on the panel: only the widest strokes did it,
which is the signature of an error multiplied by the half-width. The tangent filter was **seeded
from the first pair of samples** — the single noisiest direction measurement in a stroke — and two
things hang on that seed: the touch-down dome is thrown backwards along it (a half-disc of the
mark's half-width, aimed tens of degrees wrong) and the filter then swings for a window's worth of
travel as it converges, sweeping the first cross-sections through a curve. Seeded instead from a
**chord across the whole smoothing window**, there is no transient to converge from — the seed is
already the answer the filter would have settled on.

**Worth carrying: a filter added to remove noise brings a transient of its own, and at a stroke's
start the transient is on display.** Check the beginning of a mark whenever smoothing is introduced
anywhere in this renderer.

**0.1.19 — the "glop" was a bead of ink drawn round the cap's outline.** The dome's shape was right;
its *density* was not. [laneCount] rounds a lane count up so a mark thinner than one tooth still gets
grain — harmless in the body where lanes number in the dozens, and badly wrong in a cap, where the
strips narrow to a tooth or two and that one extra lane doubles or triples their candidates. Every
station over-deposits, and because their outermost lanes sit on the cap's edge by construction, the
excess accumulates along the outline as a dark arc. Corrected by asking for coverage per unit of
*area* rather than per lane, and by stopping the cap while its strips are still a tooth wide instead
of chasing them to nothing.

**0.1.20 — and the "glop" was the same transient again, in the filter I had not gone back to fix.**
0.1.18 seeded the *travelled direction* from a chord because seeding from the first sample gave every
broad stroke a hook. The **lean** filter was left seeded from `points[0].tilt` — and a digitizer's
tilt at the instant of touch-down is the least trustworthy reading it produces, the pen being barely
on the glass. Read low, a stroke the artist began with the lead already laid over starts narrow and
dark and flares open across the next few millimetres: an arrowhead with a dense nub on the point.
Reproducing a roll-in synthetically drew that shape exactly and settled it. Seeded now from the
arc-length-weighted mean over the smoothing window, like the tangent.

**The lesson, having now paid for it twice: fix a class of bug everywhere it lives, not where it was
found.** Two filters were introduced together, one seed was corrected, and the other went on
producing a differently-shaped version of the same artifact for two more releases.

**0.1.21 — two tilt effects were compounding, and one of them should not be instantaneous.** The
dark nub at the start of a laid-over stroke turned out not to be a defect in the caps at all: it
predates them (verified by thresholding a 0.1.16 build) and is the roll-in rendering exactly as the
model said it should. Tilt drives width and darkness in *opposite* directions, so a moment of
near-upright is ten times narrower and nearly twice as dark at once — and touch-down is precisely
where a pen is most likely to be caught upright.

The shape of a mark belongs to the instant; the paleness of side-of-lead shading belongs to how the
lead is being *held*. So darkness now follows a much slower lean (150 px) than width does (40 px). A
stroke held flat stays paler than one held upright — the artist's earlier request is intact — but a
stroke no longer flashes dark where the pen passes through vertical. Pinned by a pair of tests that
state both halves.

**The knot at the start of a broad stroke is understood, and not yet cured.** It is not the caps
(it predates them, verified by thresholding a 0.1.16 build) and not the roll-in (softening the
darkness coupling in 0.1.21 changed the artist's stroke by two pixels out of a thousand). It is the
**path**: a pen touches down and the hand settles, a few pixels' excursion before the stroke sets
off. On a fine lead that is invisible; on a lead laid over — ten times broader — the mark folds
across itself there, and graphite laid twice on the same paper composites to solid black. Reproduced
synthetically, it draws the same Y-shaped knot the panel shows.

**0.1.22 fixes it by dropping the arrival instead of smoothing it.** Whatever the hand did while
landing is not a mark, so the renderer finds the last sample within 25 px of arc at which the pen was
travelling more than 60° off the direction the stroke turned out to go, and starts there. A clean
touch-down never travels off-course, so it is trimmed by nothing — pinned by a test.

**Two attempts were needed and the first one is instructive.** Trimming only *backward* steps left
the path rejoining the stroke's line at a **kink** sharp enough to fold the mark over itself all over
again: measured pile-up 10 flecks per pixel against 4 for a clean start, barely better than the 13 it
began at. The rule has to catch the corner as well as the reversal. Also: the trim is found first,
with a chord long enough to see past the arrival, and every filter is then seeded from the *trimmed*
start — otherwise the seeds are measured across the very wobble they exist to be immune to.

**Damping the path does not fix it, and the attempt is worth recording so nobody repeats it.** A
plain running average lags, which shortens every stroke and pulls its end cap inside the mark — a
test for the shape of an end caught that immediately. Adding a trend term to cancel the lag makes the
filter *track* the path faithfully, excursion included: measured peak pile-up stayed at 13–16 flecks
per pixel at every strength from 6 px to 30 px, while the clean baseline got *worse* (4 → 10). **A
filter can lag or it can damp a sustained excursion; it cannot do both.** Reverted rather than
shipped.

What would actually cure it is architectural: a single continuous stroke should deposit **once** on
any given paper — the lead drags, it does not stamp twice — which means compositing a stroke's grain
through one alpha mask rather than fleck by fleck. Crossings *between* strokes would still darken,
which is right. Not attempted; it is a real change to how every style renders.

**A wrong turn on the way, worth recording.** The first attempt reshaped the cap into an ellipse
reaching only the lead's radius — on the theory that a tilted lead leaves the paper over its own
width rather than the smear's. That is sound physics and it looked far worse: on an 85 px half-width
it collapses the cap to a near-straight cut with a spike, and it did nothing about the dark arc,
which was the actual complaint. **A plausible physical story is not evidence; the artifact was
visible in both versions and should have been isolated before anything was reshaped.**

**Left for the device:** the middle of the width curve, and grain density now that the texture is
even enough to judge it. Both fits were anchored on an artist's estimate of
*relative* widths at three angles, so 44° is the least constrained point on it.

### Phase 12 — Hairline: the pencil goes back to an upright, even line (post-v0.1.0)
**Status:** ✅ Complete (commit 58e882f) · **Publishes:** 0.1.24 · Approved on the NoteAir5C 2026-09-03: the artist drew with the hairline in graphite grey (`#505050`, a host colour) and said "I like this" — the first pencil on that panel approved. All three device questions below answered yes by eye.

Opened by the artist sitting down to sketch with the Phase 10/11 pencil for an evening and
rejecting it whole. Neither the live `CHARCOAL_V2` ink nor the bake read as pencil, the marks were
far too broad in an ordinary sketching grip, and the tilt response was named as part of the cause.
The request: take tilt out, make the stroke as thin as it will go, keep pressure.

**Why fourteen measured releases converged on the wrong pencil.** Every one of them measured the
bake against the firmware's charcoal stamp — width curve fitted to it, overdraw measured on it,
density photographed against it — and each round came out measurably right while the whole came
out wrong. Nobody had asked whether the charcoal stamp itself looked like a pencil. **A firmware
style is a target only if the artist has approved the firmware style.** Fit to a reference the
artist has said yes to, never to a style because it happens to be textured. The same lesson Phase
11 already recorded about aggregate statistics, one level up.

**Why the texture went with the tilt.** `TouchHelper`'s whole pen surface is style / colour /
width, and both charcoal styles broaden with the lean inside the firmware. So the only live style
with no tilt response is one with no texture, and `PENCIL` arms the plain even line (style 0) again
— the same style 0.1.8 armed, and that 0.1.9 left for the wrong reason. The live line is exactly the
width the host asked for; the bake adds grain and pressure → darkness at pen-up. The pen-up change
is tone and texture, never size.

**What landed:**
- `gpaper-onyx`: `PENCIL` → `STROKE_STYLE_PENCIL` (0). `REPORT_TILT = false` gates `tiltRadians`
  ahead of the measured-model list, so every model reports zero; the NoteAir5C measurement and the
  allowlist stay in the source as a measurement, not a policy. The `CHARCOAL_V2_OVERDRAW` divide is
  gone with the style it corrected for. Nothing in core's tilt path was removed — `widthFactor`,
  `coverageFactor`, both lean filters — it simply sees zero.
- `gpaper-core`: **a fleck is never wider than the lead that lays it.** Rendering a 1.2 px lead
  offline before it reached a panel (the Phase 10 discipline) showed the darkest 1.6 px flecks
  baking it at more than twice the live line's width — a width lie at exactly the scale the host
  was about to draw at. `fleckPx(level, width)` caps at the lead's width, floored at
  `FLECK_MIN_PX`; `StrokeRenderer.drawPencil` uses it. Above 1.6 px nothing changes. Pinned by a
  test.
- `StrokeStyle` KDoc, `docs/api.md`, `CLAUDE.md` updated; the tilt-fit numbers stay in the docs as
  what was measured.

**Kept, deliberately:** the tangent smoothing, the landing trim, the dome caps, the fleck sizing
against the pitch and the lane phase — all of Phase 11's grain work that had nothing to do with the
lean. And the measurement itself: `hypot(tiltX, tiltY)` is degrees from vertical on the NoteAir5C,
and measuring it again would only find that again. Whoever brings the lean back gets to decide what
it should drive; it will not be the width of the mark on a curve borrowed from a charcoal stamp.

**Left for the device:** whether the firmware's plain line will draw as thin as 1.2 px or has a
floor of its own; whether a pale, pressure-carried hairline reads as pencil on a Kaleido panel; and
whether the pen-up change from a uniform black line to a grained, pressure-toned one is acceptable
now that it never changes size. All three are the artist's eye.

---

### Phase 13 — Raster pages: the page as an image (post-v0.1.0)
**Status:** ✅ Complete (commit 5eb3731) · **Publishes:** 0.1.25 · Opened 2026-09-06 for
Paintsprout Onyx's raster experiment (`apps/paintsprout_onyx/RASTER_PLAN.md`, phase R0), which
owns the walk.

Arc 1 of the Onyx app closed with the artist's verdict that graphite through g-paper feels like
pencil — and two things that do not feel like paper, both because the page is a list of strokes:
the eraser takes marks whole, and a mark can be given back whole. Paintsprout's rule is that the
artist has what paper gives and nothing more. For a sketching pencil a page that *is* pixels is
truer, and this phase gives g-paper such a page, beside the stroke page, chosen per view.

**What landed:**
- `PageMode { STROKE, RASTER }` and `PaperView.pageMode`, default `STROKE`. Setting it drops
  content the way `clearForContentSwap` does (the call is open, so the Onyx overlay release comes
  with it) — a mode belongs to an empty page and is never flipped under ink. Nothing in stroke
  mode moves: every existing test is untouched and green.
- `CanvasPaperView.pageRaster`: one page-sized `ARGB_8888` bitmap, transparent where nothing was
  drawn, allocated on first need (page rect, else the laid-out view) and **dropped, not erased, at
  a swap** — the committed display list holds its own reference to the bitmap it was recorded
  with, so releasing ours keeps the old pixels on the panel until the next page lands, exactly the
  contract strokes have. Erasing in place would blank the panel a frame early. It is a layer over
  the paper, never the paper: white and the template still draw beneath it, so an eraser can
  clear to transparent (Phase 14) and a textured sheet can one day sit under it.
- `drawCommittedContent` blits the image where the stroke loop runs. `commitCapturedStroke` in
  `RASTER` builds the same `Stroke` with the same id (the grain is seeded from it, as the preview
  was), draws it once through `StrokeRenderer` into the image, calls `bakeAfterCommit()` as before
  (one `drawBitmap` re-record now), fires `onStrokeCommitted` as before, and lets the object go.
  `loadStrokes`/`addStrokes` composite instead of keeping — the one-way bake of a stroke page;
  `removeStrokes` is a no-op; `getStrokes()` stays empty.
- `PaperListener.onRasterWillChange(rect)` / `onRasterChanged(rect)`, default bodies, page space,
  around every change. The rect comes from `geometry/RasterDirty` — bounds pushed out by the
  *full* width plus 2 px, snapped outward, clipped to the page, null when off it. Generous on
  purpose: the fleck is jittered off its lattice and drawn as a dot up to the lead's width and
  the fountain nib swells, and a before-image that misses one fleck leaves a mark undo cannot
  take back. Pure Kotlin, proved by `RasterDirtyTest` (9 tests).
- `loadPageRaster(bitmap?)` (copied in at 1:1 from the origin, never stretched — a wrong-sized
  image is a host bug worth seeing), `getPageRaster()` (a **copy**, never the live bitmap: the
  host's save encodes it while the pen keeps going), `copyPageRaster(rect)` (a fresh bitmap even
  for the whole page — `Bitmap.createBitmap(src, …)` hands back the *source* for a full subset).
- `OnyxPaperView.loadPageRaster` goes through `epdRepaintHandoff` like every other content swap.
  The pen path is untouched: the pen-up composite rides `commitCapturedStroke`. Ratta needs no
  override — its deferred bake and `redrawCommitted` guard already cover a raster load.
- `docs/api.md` (Raster pages), `docs/host-responsibilities.md` (persistence + undo patterns).

**Decided at phase start (Paintsprout, 2026-09-06):** `ARGB_8888` over `ALPHA_8` (18 MB at the
NA5C page; colour kept rather than tinted back, so a colour panel is not locked out by storage);
`onStrokeCommitted` keeps firing in raster mode (the host's timestamps and counts come from one
place in both modes).

**What a JVM test cannot reach here, and the device walk must:** the composite landing the same
pixels `StrokeRasterizer` lays, `getPageRaster` being a copy, the mode set clearing content. All
three need a `Bitmap`, which the no-Robolectric rule keeps out of the JVM suite; they are
`screencap`-verifiable on the panel because raster content is ordinary committed content.

**Outcome (NoteAir5C walk, 2026-09-06):** ink accumulated across a minute of sketching, every
committed mark `screencap`-visible, pen-up no slower in the hand, no engine log lines. The eraser
did nothing on the page, as expected before Phase 14.

**Finding — the software and hardware rasterisers do not lay the hairline pencil the same.** The
same rows were `screencap`ed as a raster page and again reopened as a stroke page, and diffed.
The grain is identical, fleck for fleck in the same places; the *tone* is not. The stroke page
(the committed `RenderNode`, GPU) carried about 40 % more ink mass and twice the pixels at
half-dark; the raster page (`Canvas(bitmap)`, CPU) is paler. Same renderer, same seed, same
`Paint` — only the rasteriser differs, and a round dot under 1.2 px is exactly where GPU and CPU
coverage part company. Not proven past the diff, but nothing else in the two paths differs and
premultiplied rounding cannot reach that magnitude. So "the same renderer makes the same pixels"
is true only on the same rasteriser: `StrokeRasterizer` (covers, thumbnails, the raster page)
has always baked paler than the panel, unnoticed under the covers' ×3 shrink.

**Decided (the artist, 2026-09-06): keep the software bake.** Side by side at 1× he preferred
the raster page's tone to the stroke page's. Nothing tuned; the raster composite is what the
CPU rasteriser makes of the approved grain, and a raster book's cover now matches its pages
exactly. Recorded for whoever compares the two modes: they differ in tone as well as in what is
kept, and the clean way to remove that confound — if it ever matters — is to bake the stroke
page's committed layer through a software bitmap too, which is a separate decision.

**Watch:** the bitmap is mutated per pen-up, so its generation changes and the hardware canvas
re-uploads the whole 18 MB texture at each re-record. Not felt on the NA5C in this walk; if
pen-up ever feels slower than a stroke page, that upload is the first suspect. The
`gfxinfo` frame count was not taken cleanly (no reset before the sketching minute) and is owed
by the next walk.

---

### Phase 14 — The pixel eraser: rubbing graphite off a raster page (post-v0.1.0)
**Status:** ✅ Complete (closed 2026-09-06 on the NoteAir5C) · **Publishes:** 0.1.26 · Opened
2026-09-06 for Paintsprout Onyx's raster experiment (`RASTER_PLAN.md`, phase R1), which owns the walk.

Phase 13 gave g-paper a page that is pixels; the eraser still hit-tested a stroke list that, on
such a page, is empty. This phase is the reason the raster page exists: a rubber that takes
graphite off the tooth along the sweep, rather than an object out of a list.

**What landed:**
- `eraseAlong` in `RASTER` strokes the same chained sweep polyline onto the page image with a
  round-capped, round-joined `Paint` at `2 · eraserRadius` in `PorterDuff.Mode.CLEAR`,
  antialiased. Clear, not white: the image is a layer over the paper, and a rubber that painted
  white would leave opaque holes in any sheet that one day sits under it. A one-sample batch
  gets a zero-length line so its round caps leave a disc where the rubber touched. Per batch:
  `onRasterWillChange(rect)` → clear → `onRasterChanged(rect)`; `onStrokesErased` never fires
  (no ids), and host content renderers are not consulted (a rubber, not an object remover).
  Unread page (no bitmap yet) — nothing to rub, nothing announced.
- `geometry/RasterErase`, pure: `batchRect` (the sweep's bounds pushed out by radius + 2 px,
  snapped, clipped — the same generosity as a mark's dirty rect, because the host's undo tile is
  cut from it) and `covers` (distance-to-polyline ≤ radius: the disc swept along the path, which
  is exactly the round-cap/round-join stroke). `RasterEraseTest` (7 tests): the disc, the round
  ends, the un-filled elbow, every covered pixel inside the batch rect, chained batches gapless
  on a flick and gapped without the chain, clipping, off-page null.
- **Live rubbing.** Stroke mode already redraws every 60 ms mid-sweep, but with the raw pipeline
  armed the Onyx panel withholds ordinary frames until pen-up, so the corridor vanished all at
  once. New open hook `presentRasterEraseProgress(rect)` fires after each throttled redraw with
  the union of batch rects since the panel last saw one; the base does nothing (an ordinary
  display just presents the frame), `OnyxPaperView` posts one coalesced
  `EpdController.handwritingRepaint(view, rect)` for the region. Regional rather than full-view
  because the full-view repaint is the per-move flash the class doc forbids. Dropped at sweep
  end; the existing full repaint on `onEndRawDrawing` / `onEndRawErasing` closes the sweep. The
  class-doc line that said erase repaints only at gesture end now records the exception.
- The hardware eraser end needs nothing: `onBeginRawErasing` already runs `beginEraseSweep` →
  `eraseAlong` → `finalizeEraseRedraw`, and the raster branch sits inside `eraseAlong`.
- Stroke mode untouched (348 tests green, the 341 prior ones unchanged). Ratta: the raster
  branch never reaches its hardware; its deferred bake is unaffected.
- `docs/api.md`, `docs/host-responsibilities.md` (accumulate the per-batch tiles into one entry).

**Decided at phase start (the artist, 2026-09-06):** rubbing is shown *live*, as far as the
panel allows — not once at pen-up as the plan's default had it. The eraser radius is stroke
mode's (`DEFAULT_ERASER_RADIUS_PX`, the firmware cursor already at `2 · radius`).

**Outcome (NoteAir5C walk, 2026-09-06):** the rubber lifts graphite along the sweep and leaves
the rest; the pen's eraser end does the same through the existing `onBeginRawErasing` route;
the regional mid-contact `handwritingRepaint` lands with **no full-panel flash**. Two things the
walk found and this phase fixed before closing:

- **A second corridor beside a fast curved sweep.** The SDK reports an erase contact twice —
  every sample streamed, then the whole contact again as one list at pen-up — and the list
  arrived chained to the last streamed sample, so the replay opened with a chord from the lift
  point back to the start. A probe logged both callbacks: identical coordinates, the list one
  sample longer (1256 against 1255; 298 against 297). The Onyx engine now drops the list when
  the contact streamed (`eraseSweepStreamed`) and keeps it only for a contact that did not. This
  is the one change that reaches stroke mode, where the same chord silently took any mark it
  crossed; tests unchanged and green.
- **The artist felt the rubbing as slightly delayed.** Measured before touching anything:
  re-record < 1 ms; frame 14 ms, of which the 18 MB bitmap upload is 4 ms; the panel call
  returns in 2 ms; input arrives 23 ms (median, p90 31) after the SDK's own sample time. The
  60 ms stroke-mode throttle was the only engine-side lever, so the raster eraser got its own
  one-frame cadence (`RASTER_ERASE_REDRAW_INTERVAL_MS = 16`). The hand called the result "a
  little better… I think it might be acceptable"; what remains is the panel's own update, which
  the engine cannot shorten. Stroke mode keeps 60 ms.

`gfxinfo` for the walk's sketching-and-erasing minute: 169 frames, 6 janky — against G6's 26
for a stroke page, the difference being the per-batch erase frames, by design.

---

### Phase 15 — Transform mode: handles and a rotate knob on one host object (post-v0.1.0)
**Status:** ✅ Complete (walked on the Supernote Nomad 2026-09-06, every item passed) · **Publishes:** 0.1.27 · Opened
2026-09-06 for Notesprout SN's shape objects (`apps/notesprout_ratta/OBJECTS_PLAN.md`, decision 8 /
D9 / phase H3), which owns the walk.

The lasso can move a host object and nothing more. SN's six hand-placed shapes need resize and
rotate, and both belong in the engine: the live handles must be drawn where the EPD sees them,
under the same pen-gate and firmware suppression as the selection drag, and a host that draws
its own handles over the paper would fight the pen for every contact. So the engine gains a
second selection-like mode that edits geometry it does not understand — an `OrientedBox` — and
hands it back.

**What landed:**
- `model/OrientedBox(cx, cy, w, h, rotationDeg)` — pure: local/page frames, corners, AABB,
  contains, angle normalisation. Rotation clockwise on screen in `[0, 360)`, `Canvas.rotate`'s
  sense.
- `geometry/TransformGeometry` + `TransformGrab` — pure: `classify` (nearest handle within
  radius, else the knob, else the body), `resize` (anchor the opposite handle, clamp at the
  minimum, aspect lock by the dominant axis on a corner / derived side about the centre on an
  edge), `rotate` (bearing + 90°, snap within 5° of the cardinals), `move`. Every result is a
  function of the box the contact **began** on and the current point — nothing accumulates.
  `TransformGeometryTest` (19 tests): every handle found at 0° and 37°, the knob on the box's
  own up axis, anchors held through a rotated resize, lock + minimum, snap edges.
- `PaperView.beginTransform / endTransform / setTransformAspectLocked / transformingContentId /
  transformBox`; `PaperListener.onTransformChanged` (live, throttled to the lasso cadence, once
  more at the lift, never the same box twice) and `onTransformEnded(before, after)` (exactly once
  per mode, on every exit including the host's own).
- `CanvasPaperView`: one `TransformState`; the committed record excludes the object (the drag's
  exclusion set, widened) and the transform layer draws it live through `drawObject`, then the
  overlay (`canvas/TransformOverlay`: oriented dashed box in the lasso paint, eight axis-aligned
  10 dp handles, a 14 dp knob on a stem 36 dp above the top edge; `round(density)` px outlines
  on integer edges). **The shared lasso entries carry the mode**: `lassoTryBeginDrag` starts a
  transform gesture when the grab region is hit, `lassoDragMove` / `lassoDragFinish` /
  `lassoDragCancel` route to it, `lassoOutlineStart` ends the mode (and marks the contact spent,
  so a tap-sized one never reports `onPaperTapped`), `selectionBoxContains` answers for the grab
  region, `isSelectionDragActive` / `hasActiveSelection` include it — so **the Onyx raw path and
  the Ratta firmware suppress get the mode for free**, neither device module changed. Finger
  contacts go through the same palm-gated entries (a finger tap outside ends the mode after the
  escrow). Exits: `endTransform`, outside contact, tool change, every data-in call
  (`loadPageRaster` included), `setSelection`, an erase contact (`eraseAlong`), `release`
  (silent). `onSelectionDragVisual` brackets a transform gesture like a drag.
- Demo: **Xform** (arms LASSO, begins on the sample object; reads **Done** while active) and
  **Lock**; the sample object is now an `OrientedBox` drawn rotated.
- `docs/api.md` (Transform mode), `docs/host-responsibilities.md` (the persist-on-end pattern).

**Decided at phase start (Notesprout, 2026-09-06):** 0.1.27 (0.1.25/26 went to Paintsprout's
raster pages the same day); the knob is offered for every object — the engine has no notion of a
type to gate it on.

**Outcome (Nomad walk, 2026-09-06, by hand):** handles and knob legible on the panel; a pen
handle-drag with no firmware trail; corner drag free and locked; the knob's snap felt at the
cardinals; body move; pen tap-outside exit; finger handle-drag and finger tap-outside exit; a
tool change exits. One finding, host-side: the demo's own finger handler kept consuming finger
events in transform mode (it yielded only while a *selection* was active), so a finger tap
outside moved the sample object instead of ending the mode. Fixed in the demo and written into
`docs/host-responsibilities.md` as the rule — **yield finger input while
`transformingContentId != null`, exactly as while a selection is active.**

---

### Phase 16 — Lasso eraser: the lasso pointed at the eraser (post-v0.1.0)
**Status:** ✅ Complete (walked and frozen 2026-09-07) · **Publishes:** 0.1.28 · Opened
2026-09-06 for Notesprout SN's lasso eraser (`apps/notesprout_ratta/LOOP_PLAN.md`, decision 1 /
D1–D2 / phase LE1), which owns the walk.

SN wanted og Notesprout's third erase path — a drawn loop that deletes what it takes — and the
host cannot build it: the outline never leaves the engine, and a host that armed `LASSO` and
deleted in `onSelectionCreated` would show the selection box for a frame, paint the wrong trail,
and have to gate the paste-here tap. So the engine gains `Tool.LASSO_ERASER`: the lasso's capture
(`GestureMode.LASSO`, never the drag branch — there is no box) and the lasso's hit rule
(`outlineHits`, now shared with the selection builder so the two can never disagree), completed
as an erase on the scribble-consume recipe (`completeLassoErase`: model removal → one
`onLassoErased(strokeIds, contentIds)` with the `onScribbleErased` forwarding default →
`finalizeEraseRedraw` → `onGestureStrokeConsumed`). Nothing selects, nothing reports
`onPaperTapped`, a loop that takes nothing reports nothing; arming the tool drops any standing
selection. Ratta arms the firmware's `CROSS` pen (the native lasso-eraser x-trail, already
catalogued in `SupernoteInk.Pen`) at `LASSO_TRAIL_EMR` and marks the contact as an outline so the
lift runs the proven `releaseGestureTrace` ladder. Onyx's raw lasso path is widened to both
capturing tools (`capturesOutline`) with the lasso's trail style — mechanical, compiles,
**not hardware-tested at 0.1.28** (no BOOX on the SN arc). No new geometry, no new test surface:
`LassoHitTest` is already covered; the consume path is walked.

**Outcome:** walked and frozen by Notesprout SN's arc 29 "Loop" (LE1–LE4, 2026-09-06/07, on the
Nomad — `apps/notesprout_sn/LOOP_PLAN.md`), armed from a second tap on the armed eraser via a
Point · Lasso sub-bar on all four paper surfaces; the host never repaints from `onLassoErased`.
The Onyx half of this phase remains hardware-untested — no BOOX device carried it through a walk.

---

### Phase 17 — The raster undo: a patch swapped in, not a page loaded (post-v0.1.0)
**Status:** ✅ Complete (closed 2026-09-14 on the NoteAir5C) · **Publishes:** 0.1.29 · Opened
2026-09-14 for Paintsprout Onyx's raster experiment (`RASTER_PLAN.md`, phase R3), which owns the
walk.

Phases 13 and 14 left a raster host one route to an undo: `copyPageRaster` for the before-image
and `loadPageRaster` of a patched whole-page copy to put it back — an 18 MB copy, a whole-page
re-record and a full-panel refresh to take one hairline back. The host chose the engine route
the plan had offered instead.

**What landed:**
- `RasterPatch(rect, pixels)` in the core package: a page-space rect and row-major ARGB pixels,
  exactly `getPixels`' shape, with `bytes` for the host's budget. An `IntArray` rather than a
  bitmap because a host keeps hundreds of these and bounds them by bytes, and an array is an
  honest number with no native allocation beside it.
- `readPageRaster(rect)`: the before-image in that shape, clipped to the page; a page with no
  image yet reads as transparent — the first mark's before-image is nothing, read for free.
- `swapPageRaster(patches)`: each patch's pixels go onto the page and **the array is left holding
  what was there**, so one entry is both the undo and the redo. Row by row through one reused row
  buffer — never a second copy of the page in the middle of undoing a page-wide erase. A rect not
  wholly on the page is skipped with a log line, never clipped (a patch that no longer registers
  with its page is a host bug worth seeing). Allocates the page if it is gone (the redo of a first
  mark undone to nothing). Fires nothing on the listener; one `redrawCommitted`.
- `OnyxPaperView.epdRepaintHandoff` takes a region: the pending full-view flag became a pending
  union rect, so a swap refreshes only the patches it touched and a swap landing in the same turn
  as a content swap unions to the full view. Every existing caller passes nothing and gets the
  full view as before.
- `docs/api.md`, `docs/host-responsibilities.md` (the swap route, and the cell-grid advice for
  sweeps whose batch rects overlap), `CLAUDE.md`, `PaperListener.onRasterWillChange`'s KDoc.
- No new pure geometry, so no new JVM test: the swap is `getPixels`/`setPixels` over a `Bitmap`.
  Its involution is proved on the device by `screencap` — a raster page's committed content is
  capturable, so undo-then-redo diffing pixel-exact against the page before either is the test.
  Stroke mode untouched; the Onyx change is a parameter with a default.

**Outcome (NoteAir5C walk, 2026-09-14):** the regional `handwritingRepaint` at pen-idle takes —
a mark undone and redone, a sweep undone as one step, an undo across a page turn, a page-wide
stroke undone, by arrow and by finger gesture; the artist's verdict on the whole list: *"All
pass."* An adb walk diffed a leaf add/undo/redo pixel-exact beforehand.

---

### Phase 18 — The rubbing eraser: graphite lifted a little at a time (post-v0.1.0)
**Status:** ✅ Complete (closed 2026-09-14 on the NoteAir5C, commit `ba8ee8b`) · **Publishes:** 0.1.30 · Opened
2026-09-14 for Paintsprout Onyx's arc 2 (`ONYX_PLAN.md`, phase E1), which owns the walk.

Phase 14's rubber cut a hole: the sweep stroked onto the page in `CLEAR`, everything within the
radius gone in one pass, the corridor's antialiased edge plainly a side. The raster experiment
closed yes on that eraser, and the artist's notes on it were exact — *it cut holes rather than
lightened*, *the corridor's edge showed*, *the rubber is too large*. This phase is the first two;
the third is the host's radius.

**What landed:**
- `RasterRubbing(liftLight, liftFirm, feather)` in the core package, and `PaperView.rasterRubbing`
  with the artist's defaults: one pass lifts a quarter of what is there at a light touch and three
  fifths firm, interpolated by pressure (an unreported pressure — NaN, negative, over 1 — counts as
  the middle); half the radius, measured in from the edge, is feathered.
- `geometry/RasterRub`, pure: `coverage` (1 in the core, linear to 0 at the radius), `lift`,
  `direction` / `isReversal` (a batch travelling more than 120° against the last one), and
  `rubBatch`, which reads a batch rect of straight-alpha pixels, raises a page-sized byte
  **pass mask** to `max(old, lift × coverage)` per pixel and scales alpha by
  `(1 − new) / (1 − old)`. Colour is untouched: lifted graphite is paler, not a different grey.
- **A pass lifts each pixel once; a reversal starts a new pass.** Batches arrive every frame and
  overlap at their seams — a rubber that lifted twice wherever two batches met would bead every
  fast sweep — so within a pass the mask only ever rises. When the arm comes back the pass is
  dropped and the next lift lands on what the last one left, so dwell counts, as the artist
  asked. The page's alpha already carries every settled pass, so the ratio needs no memory of
  them: one byte mask, cleared only over the rect the pass touched, is the whole state.
- `CanvasPaperView.eraseRasterAlong` is now `getPixels` → `rubBatch` → `setPixels` on the batch
  rect, mean pressure of the batch as the lift's input; the `CLEAR` paint and path are gone.
  Everything announced is unchanged — `onRasterWillChange(rect)` before, `onRasterChanged(rect)`
  after, the one-frame throttled regional repaint between — so the host's grid undo and the Onyx
  live rubbing ride as before. `beginEraseSweep` drops the pass and the direction.
- `RasterRubTest` (13): the lift curve and the unreported-pressure guard; the coverage profile
  with and without feather; one pass lifting the fraction under the core and the edge less than
  the middle; two chained batches not lifting their seam twice; a second pass compounding
  (0.6 × 0.6); a firmer batch raising to its own level, a lighter one changing nothing; a fully
  lifted pixel staying at nothing; reversal versus a corner; the pass cleared over a rect only.
  206 core tests green; the Onyx module compiles unchanged.
- `docs/api.md` (the raster eraser row and the tool line), `docs/host-responsibilities.md`.

**Decided at phase start (the artist, 2026-09-14):** pressure-weighted, a quarter to about 60 %,
dwell counts; feathered edge; the rubber **replaces** the hard eraser — there is no `CLEAR`
mode left to arm.

**Outcome (NoteAir5C, the artist's hand, 2026-09-14):** *"I'm impressed. This eraser feels
fantastic!"* Nothing tuned — the phase-start numbers stand. The host's smaller radius (18 → 12 px)
was judged at the same time: *"The stroke eraser feels better now as well. I think making it
smaller was the right call."* Whether the eraser end reports real pressure was not separated out
by the hand and remains unmeasured; the unreported-pressure guard makes it safe either way.

**0.1.31 (the arc-2 code review, 2026-09-14):** a lift is a ratio and never reaches zero, so a
line rubbed out by eye kept an alpha of one or two for twenty light passes and the host's blank
test called the leaf drawn on. `rubBatch` now lets a pixel go entirely below `GONE_BELOW_ALPHA`
(3); one test added (14).

---

### Phase 19 — Ratta and the raster page (post-v0.1.0)
**Status:** ✅ Complete (closed 2026-09-15 on the Supernote Nomad, the artist's hand) ·
**Publishes:** 0.1.32 · Opened
2026-09-15 for Notesprout SN's arc 43 "Sketch"
(`~/git/Notesprout/extensions/sketch/SKETCH_PLAN.md`, phase K1), which owns the walk.
Note: Paintsprout's `ONYX_PLAN.md` had reserved 0.1.32–0.1.34 for its own abandoned arcs 3/4,
on paper only (0.1.34 was built and then dropped); 0.1.33 went to Phase 20 below and 0.1.34
remains free.

Phases 13–18 built the raster page, the pixel eraser, the patch undo and the rubbing eraser,
and every one of them was walked on a NoteAir5C. **Nothing on Supernote has ever run raster
mode.** The two engines are not the same shape at the point where it matters: Onyx can ask its
panel to refresh a region, and Ratta cannot ask its firmware for anything of the sort — the
daemon owns the panel and an app only presents frames, which is why the frame-silence rule
exists. So this phase is not a port; it is the two places where a number that was right on
BOOX is a *measurement* on Supernote, plus the vehicle to take those measurements with.

**What landed:**
- **The cadence seam.** `CanvasPaperView.rasterEraseRedrawIntervalMs`, a `protected open val`
  read by `throttledEraseRedraw` in place of the constant, which stays 16 — Onyx and generic
  behaviour is byte-for-byte what it was. `RASTER_ERASE_REDRAW_END_ONLY` (`Long.MAX_VALUE`)
  means no mid-sweep redraw at all; the throttle returns early on it and `finalizeEraseRedraw`
  presents the final state exactly once, which it already did for a sweep whose last batches
  fell inside the throttle window (it re-records unconditionally and drops the pending union —
  verified, nothing to fix).
- **`RattaPaperView.rasterEraseRedrawIntervalMs` = 16 ms**, the walk's answer — the same
  number Onyx uses, reached for a different reason (see the Outcome). It opened at 100 ms on
  the reasoning that every mid-sweep redraw here is a whole app frame presented while the pen
  is down; the hand chose one frame anyway, and was right.
- **`RattaEmr.penSize(style, widthPx, floor)`** — pure Kotlin, replacing the private `emrSize`:
  `px * 100` clamped to `[floor, 1200]`, the floor being `EMR_MIN_HAIRLINE` (120) for `PENCIL`
  and `EMR_MIN` (200) for everything else. The sketching pencil is a 1.2 px lead; at 200 the
  firmware previews it as a 2 px needle and the mark narrows at pen-up, and a preview that lies
  about width is the failure the artist reads as the bake being broken. **120 reads right on the
  Nomad**: the preview is the width the bake turns out to be.
- **A tone ladder for `PENCIL`'s live preview** — `RattaTuning.pencilPreviewGrey`, one of the
  four firmware greys (`RattaTuning.Grey`), default `DARK` — taken straight by
  `firmwarePenColor()` instead of the grey `RattaInkMap` picks for the ink's true colour
  (`#505050` → BLACK, which is what it exists to escape). Graphite bakes as flecks with bare
  paper between them and reads far paler than any solid line, and pressure widens that gap: a
  lightly drawn mark bakes to almost nothing while the firmware previews it at full strength.
  So the preview tone is not a boolean but a ladder. `RattaInkMap` is untouched — a
  `PENCIL`-only exception to the mapping, not a shift in it. **Measured: `DARK`**, paired with
  the constant bake below; no rung could carry it alone.
- **`CanvasPaperView.bakePressure(style, pressure)`**, a `protected open fun` returning the
  pressure unchanged, applied in `compositeIntoRaster` — the one place a raster page is
  written, so it covers a fresh mark, a `loadStrokes` bake and an `addStrokes` bake alike.
  `bakePoints` probes before it copies, so an engine that doesn't override the seam allocates
  nothing (raw-bit comparison, so an unreported NaN pressure doesn't fake a change). **Stroke
  mode is untouched**: the `Stroke` handed to `onStrokeCommitted` keeps the measured pressures,
  because that object is the host's data.
- **`RattaPaperView.bakePressure` bakes `PENCIL` at `RattaTuning.pencilBakePressure`**
  (**measured 0.5**; `null` = the real pressure), gated on `firmware` — a
  binder-less Ratta renders its own live ink through the bake's own renderer, which *can* carry
  tone, so there the real pressure is what keeps the two identical. This is the user's decision
  of 2026-09-15 revising Notesprout's pencil decision **for Ratta only**; BOOX and Paintsprout
  keep the pressure pencil.
- **`RattaTuning`** — the measurement door: `rasterEraseRedrawIntervalMs`, `pencilEmrMin`,
  `pencilPreviewGrey` (+ the `Grey` levels and `greyName`) and `pencilBakePressure`, each
  default now being the Nomad's measured answer. Documented in `docs/api.md` as **not host
  API**: hosts leave it alone, it stays only for arc 43's later walks on a real page, and it is
  removed at the arc's close (K8) with each value freezing into a constant. A rebuild per
  candidate is how a judgement of feel gets made against a stale memory of the previous one.
  Two doors were opened during the walk and **removed once answered** —
  `pencilPreviewPressure` (arming the firmware's pressure pen code for `PENCIL`: no visible
  difference, and those codes vary width, the one thing a preview must never lie about) and
  `logEraserPressure` with the `CanvasPaperView.onRasterEraseBatch` seam it was the only user
  of (the eraser end reports real pressure; there is nothing left to watch).
- **A note at Ratta's "needs no override" list** naming `loadPageRaster` and `swapPageRaster`,
  and why each is covered — `clearForContentSwap`'s release under the swap law for the load,
  `redrawCommitted`'s own `pendingBake` guard (record → `clearAll` → invalidate → ladder) for
  the undo swap, which arrives with no swap in front of it and with the undone mark very likely
  still live on the overlay. Read both paths to confirm it rather than inheriting the claim.
- **The demo gains a Raster toggle** and becomes the measurement vehicle: `PageMode.RASTER` on
  a cleared page, `PENCIL` 1.2 px `#505050`, the rubbing eraser at 12 px on the 0.1.30 defaults,
  Pen and Eraser only, no gestures (a hatch is not a scribble), a host-owned undo built the way
  the API document says — before-images on a 64 px grid read once per cell per contact, one
  entry per contact, `swapPageRaster` in both directions — the wall time of every swap at
  `Log.i`, a "Swap pg" door that reads and swaps the whole page, and the four tuning properties
  applied at startup and shown in the (gate-deferred) status line.
- `RattaEmrTest` (5). **207 core tests green, unchanged**; `gpaper-ratta` 12 (7 + 5).
- `docs/api.md` (the per-engine cadence, the `PENCIL` EMR floor, the constant pencil bake, the
  `RattaTuning` paragraph), `docs/architecture.md` (a seam may be a number), `CLAUDE.md`.

**Outcome (Supernote Nomad, the artist's hand, 2026-09-15): every question answered, and one
of them not the way the plan expected.** The walk ran as four rounds on the demo, each
candidate set with `adb shell setprop <name> <value>`, the demo force-stopped and relaunched
(the properties are read in `onCreate`), `dumpsys gfxinfo <pkg> reset`, then a minute of
sketching and rubbing with the hand's verdict taken beside the counter — the verdict being the
one that decides.

| Round | Question | Answer |
|---|---|---|
| 1 | `raster_erase_ms` — the rubbing cadence | 100 ms good · 60 ms better · **16 ms best** |
| 1 | `pencil_emr_min` — the hairline's firmware floor | **120**: the preview is the width the bake turns out to be |
| 1 | Eraser-end pressure — real, or a constant? | **Real**: 2852 batches, 0.06–0.49, median 0.24 |
| 2 | `pencil_grey` — which rung of the tone ladder | BLACK too dark, DARK_GRAY an improvement, GRAY tried — **none of them can work alone** |
| 3 | The pressure pen code (`INK`) for the preview | **No visible difference** — the codes vary width, not tone |
| 4 | `pencil_bake_pressure` — the constant the bake gives up to | **0.5**, with the DARK_GRAY preview: *"spot on"* / *"really good"* |

**The cadence result is the one worth keeping.** The phase opened at 100 ms on the reasoning
that Supernote has no regional-refresh transaction, so every mid-sweep redraw is a whole app
frame presented while the pen is down — the frame-silence rule's forbidden case. The hand went
the other way: *"I really like the 16 ms… this eraser works better on Ratta hardware than it
does on Onyx."* And the counters agree that it *should* be worse — 100 ms: 113 frames, 20 %
janky, p50 13 ms / p99 30; 60 ms: 162 frames, 22 %, the same percentiles; 16 ms: **756 frames,
82 % janky**, p50 20 / p90 28 / p99 40, over ~2800 erase batches in the minute. The frame count
is six times worse and the hand is right, because **the frame-silence rule's cost is the
masking an overlay imposes on frames presented under it — and an erase contact releases the
overlay at `ACTION_DOWN`.** Nothing accumulates during a sweep, so what is left is the panel's
own update, which the Nomad keeps up with. 250 ms and end-only were never walked: there was no
reason to go slower once 16 had won. So both engines sit at one frame, for entirely different
reasons — which is exactly why the seam stays rather than folding back into a constant.

**The pencil took three rounds to ask the right question.** Rounds 2 and 3 were spent trying to
make a pressure-toned bake agree with its preview *from the preview's side*, and could not: the
firmware paints one tone per armed pen, so a soft touch cannot preview softer at any rung of
the grey ladder, and the pressure-sensitive codes vary width rather than tone. **The user's
decision, revising Notesprout's pencil decision 3 for Ratta only:** on Supernote the `PENCIL`
bake ignores pressure, so live and baked agree. The bake was never wrong — it was right about a
tone the panel cannot show while the pen is down, which is a different fault and takes a
different fix. BOOX and Paintsprout keep the pressure pencil; their preview can carry tone, so
they have nothing to give up. At 0.5 against DARK_GRAY the artist judged the pair *"spot on"*
on the panel and again in a Mac screencap at 3×.

**The rest of the numbers.** Undo swaps **14–20 ms** per entry; whole-page swap **79–126 ms**
(read 1–53 ms) on the 1404×1685 page — 9.46 MB; demo PSS **78 MB**. The bake-handoff flash on
an undo was noticed and **accepted** (M4). `RasterRub`'s pressure-weighted lift is doing real
work on this hardware, and the unreported-pressure guard is not carrying it.

**Frozen, and the doors that closed.** The four measured values are now `RattaTuning`'s
defaults — cadence 16 ms, EMR floor 120, preview `Grey.DARK`, bake pressure 0.5 — and the two
doors answered with a "no" are **gone**: `pencilPreviewPressure` (with its `livePenCode`
branch; `PENCIL` arms `NEEDLE` unconditionally again) and `logEraserPressure`, along with the
`CanvasPaperView.onRasterEraseBatch` seam it was the only user of, and both demo properties.
`RattaTuning` itself stays, holding the four measured numbers as a door for arc 43's later
walks on a real page (K5/K6), and **is removed at the arc's close (K8)**, each value freezing
into a constant. *(That close is Phase 21 below, 0.1.34: no question was re-opened on K5 or K6,
and the four values are constants where they are read.)*

**No JVM test for the end-only sentinel or the bake seam.** `throttledEraseRedraw` and
`bakePoints` are private and live inside an Android `View`; extracting a one-line comparison
and a two-branch expression into pure modules to test them would be inventing the modules to
justify the tests. Both are covered by the walk. `RattaEmrTest` (5) pins the part that *is*
pure.

**Held for the publish step.** Paintsprout Onyx consumes the **published** 0.1.31 artifacts, so
its 203 JVM tests are not a gate here — the core change is additive (two `protected open`
members and one private constant) and the compile check belongs to the publish step, with
`publishToMavenLocal` and the SN re-pin held until Fable has read this diff and these numbers.
*Still held at the time of writing:* Phase 20 landed on top of this one before either was
published, so the two publish together at 0.1.33.

---

### Phase 20 — A mark says where it landed (post-v0.1.0)
**Status:** ✅ Complete (closed 2026-09-15 on the Supernote Nomad, the artist's hand — Notesprout SN arc 43 K6) ·
**Publishes:** 0.1.33 · Opened 2026-09-15 for Notesprout SN's arc 43 "Sketch"
(`~/git/Notesprout/extensions/sketch/SKETCH_PLAN.md`, phase K6), which owns the walk and the
numbers.

Two things Paintsprout wrote down while building on the raster page (`ONYX_PLAN.md`, items 1
and 2), and both of them are the same mistake seen from two sides: **the engine was telling the
host about a change in a shape that suited the engine rather than the host.**

The first is the pen-up composite. A mark announced one rect — its bounding box — so a
corner-to-corner hairline announced the whole page, because a bounding box is a bad model of a
line. What a host pays is the *announced* area, not the ink's: on a 1404×1685 Nomad page that is
every 64 px cell of the page read on the main thread inside the pen-up callback, about 9.5 MB
(≈19.7 MB on a Manta), and two such strokes fill an undo budget bounded by bytes, as the API
document tells hosts to bound it. The eraser had already been announcing per batch since 0.1.26;
the composite was the one place still speaking in boxes.

The second is `loadPageRaster`. It fired a whole-page will-change/changed pair, so every host
carried a flag to ignore its own load — `loadingRaster` in Paintsprout's `SketchbookActivity`,
the same in SN's `SketchActivity` — and that flag only works because these callbacks happen to
be synchronous. A correctness argument resting on an implementation detail nobody promised is a
bug with a date on it. `swapPageRaster` has been silent since 0.1.29 for the right reason, and
the reason covers the load too.

**What landed:**
- **`RasterDirty.along(points, width, pageWidth, pageHeight, maxSpanPx, maxRects)`** — pure
  Kotlin beside `of`, which it calls once per run, so the pad (`width` + `MARGIN_PX`), the
  outward snap and the page clip are one rule with one test. The polyline is walked in order and
  cut where taking the next point in would push the run's **unpadded** span — the larger of its
  width and height — past `maxSpanPx`. **The closing point belongs to both runs**: it is the last
  point of one and the first of the next, so the segment across the boundary lies wholly inside
  the next rect and consecutive rects overlap by at least the pad around it. Cutting *between*
  two points would leave that segment announced by neither, which is the one failure the object
  exists to prevent. **Coverage is the invariant** — every pixel a mark can touch lies in at
  least one returned rect — and the span, the cap and the dropping are savings taken only where
  coverage is not at stake. A single segment longer than the span is still one run (two points
  cannot be cut); at `maxRects` the last run absorbs the whole tail, so a pathological polyline
  degrades to the old behaviour rather than to a missing piece of a mark; a run that clips off
  the page is dropped, and a mark wholly off it announces nothing; no points, no rects; and a
  mark that never reaches the span comes back as exactly the one rect `of` always gave it — an
  equivalence pinned by a test, because a word must not start costing more than it did.
- **`CanvasPaperView.rasterDirtyAlong(stroke)`** replaces `rasterDirtyOf` (the single-rect form
  had no other caller), reading the same `pageWidth`/`width` fallback and the two new private
  constants `RASTER_DIRTY_SPAN_PX` (256 — a few of the 64 px before-image cells the API document
  recommends) and `RASTER_DIRTY_MAX_RECTS` (64). Both are **candidates the K6 walk measures.**
  `commitCapturedStroke` and `addStrokes` fire one `onRasterWillChange` per run, **all of them
  before any pixel moves**, then the composite, then `bakeAfterCommit` / `redrawCommitted`, then
  `onStrokeCommitted` (commit only), then one `onRasterChanged` per run in the same order.
  `addStrokes` concatenates the runs of every stroke around its one composite.
- **`loadPageRaster` is silent** — the `endActiveTransform` / `clearSelection` / copy-in /
  `redrawCommitted` sequence is untouched, only the announcement is gone. `loadStrokes` (the
  RASTER bake), `addStrokes` and `clear()` stay reported: SN's "Bring in ink" door fills its undo
  entry through `addStrokes`' will-change, and a bake or a clear changes pixels a host may well
  want a before-image of. The rule, stated in the `PaperListener` KDoc, in `PaperView`'s and in
  both documents: **a change the host made itself (`loadPageRaster`, `swapPageRaster`) is not
  announced; a change the pen or a bake made is.**
- `RasterDirtyTest` +8 (215 core, from 207): empty in, empty out; one point equals `of`; a short
  mark equals `of` exactly; a long line cut into runs each inside `span + 2 × pad`, consecutive
  rects overlapping by at least the pad; a corner-to-corner hairline on a 1404×1685 page covered
  segment by segment at quarter-pixel steps for **under a quarter of the page**; the cap reached,
  the tail absorbed and coverage still holding; off-page runs dropped and a wholly off-page mark
  silent; a stroke doubling back staying inside the span budget. Coverage is checked the honest
  way — every sample's padded box, clipped to the page, must lie inside **one** rect.
- `docs/api.md` (the raster rows and two new paragraphs), `docs/host-responsibilities.md` (the
  undo paragraph: several will-change calls per contact is now the rule for marks as well as
  sweeps, and the `loadingRaster`-style flag is gone), `docs/architecture.md` (the purity split
  — the run rule is pure, so coverage is proved rather than eyeballed), `CLAUDE.md`, and the
  0.1.33 version pin in `README.md` / `docs/integration-guide.md` / `gradle.properties`.
- No engine-module change: `gpaper-onyx` and `gpaper-ratta` compile untouched, and the demo's
  host-side undo (which reads its before-images from `onRasterWillChange` onto a 64 px grid,
  once per cell per contact) needed nothing — it already accumulates per contact, and it never
  called `loadPageRaster`. **215 core / 12 ratta / 0 onyx, all green; `:demo:assembleDebug`
  builds.**

**The numbers this phase does not have.** Everything above is reasoning and JVM tests. What it
is worth on a panel — cells read and entry bytes for a corner-to-corner hairline before and
after, the pen-up main-thread milliseconds, and that undo is still an involution across several
runs of one mark — belongs to the arc 43 K6 walk on the Nomad, along with whether 256/64 are the
right pair.

**Outcome (Supernote Nomad, the artist's hand, 2026-09-15, through Notesprout SN's sketch
face — one corner-to-corner pencil hairline on a fresh 1404×1685 page, undo, redo):** with the
host reading before-images on its 64 px grid, the mark cost **550 cells / 8 985 600 B / 40 ms on
the main thread at pen-up on 0.1.32, and 134 cells / 2 190 336 B / 18 ms on 0.1.33** — 4.1× fewer
cells and bytes, the undo and the redo swapping 134 tiles both ways and the line coming back whole.
Two page turns afterwards recorded no undo entry and dirtied nothing, so the host dropped its
`loadingRaster` flag the same day. **The 256 px span and 64-rect cap stand as measured** — the
diagonal's runs deduplicate on the host's grid to about a quarter of the box, and nothing in the
walk argued for a finer cut. Review before publish (Fable) changed one thing: the two constants
are `internal`, not public API. Paintsprout Onyx's 203 stayed green on its 0.1.31 pin; its
`ONYX_PLAN.md` watch-list items 1 and 2 are struck through, and its own `loadingRaster` goes with
its pin jump, when it chooses to make one.

---

### Phase 21 — The door closes (post-v0.1.0)
**Status:** ✅ Complete (2026-09-16) · **Publishes:** 0.1.34 · Opened 2026-09-16 for Notesprout
SN's arc 43 "Sketch" (`~/git/Notesprout/extensions/sketch/SKETCH_PLAN.md`, phase K8 — docs and
freeze), which is the close Phase 19 promised this to.
Note: Paintsprout's `ONYX_PLAN.md` had reserved 0.1.32–0.1.34 for its own abandoned arcs 3/4 and
had built-and-dropped a "Phase 21 / 0.1.34" on paper only; the number is this phase's.

Phase 19 measured four Supernote raster-page numbers on the Nomad and then left them behind
`RattaTuning`, a `setprop` door, on the reasoning that arc 43's later walks would be on a real
page rather than the demo's and might want to re-open one. **K5 and K6 walked the real page and
re-opened none of them.** So the door closes on the terms it was opened on.

The rule it leaves behind is the one worth keeping: **a measurement door is temporary by
construction.** Opening one is right — a judgement of *feel* made against a stale memory of the
previous candidate is no judgement, and a rebuild per candidate is exactly how that happens.
Keeping one after the measuring stops is not: a mutable global holding a number the hand has
already settled is a behaviour nothing in the tree can be reasoned about from, it survives into a
release as a public object on a module that promises nothing about it, and its existence invites
a host to "configure" what was measured. **The number is worth nothing without the walk that
produced it** — so each value freezes into a constant *where it is read*, carrying its
measurement in its KDoc, and re-opening a question means another walk and another door.

**What landed** — **no behaviour change anywhere**: the same four numbers, the same arming, the
same bake.
- **`RattaTuning` is gone** (the whole file), along with its `Grey` levels, `greyName`, and its
  duplicate of core's `RASTER_ERASE_REDRAW_END_ONLY` sentinel (core keeps its own, private, which
  is why the copy existed at all).
- **`RattaPaperView` gains three private constants**, each with the walk's story condensed into
  its KDoc: `RASTER_ERASE_REDRAW_MS` (16 — 100 ms good / 60 better / 16 the hand's clear choice
  at six times the janky frames, because an erase contact has already released the overlay),
  `PENCIL_PREVIEW_GREY` (`SupernoteInk.Color.DARK_GRAY` — the `PENCIL`-only exception to
  `RattaInkMap`, kept because the firmware paints one tone per armed pen so no rung of the ladder
  could carry it alone), and `PENCIL_BAKE_PRESSURE` (0.5 — the bake gives up its tonal range
  because nothing on the preview's side can be made to vary; Ratta only, stroke mode untouched).
  `rasterEraseRedrawIntervalMs` and `bakePressure` are one line each now; the long-form reasoning
  moved to the constants so the number and its measurement sit together.
- **`RattaEmr.penSize(style, widthPx)` loses its `floor` parameter** and reads
  `EMR_MIN_HAIRLINE` (120) directly. The parameter existed only so the door could move the floor
  on a running device, and with the door gone nothing varies it — a parameter kept for its tests
  is the module inventing work to justify them. The `coerceIn(0, EMR_MAX)` that absorbed a
  nonsense `setprop` goes with it: nothing can set a nonsense floor any more.
- **The demo drops the four `debug.gpaper.*` reads**, `getprop`, `tuningLine` and the tuning text
  on the raster status line. Everything else about the raster vehicle — the toggle, the host-owned
  undo, the swap timer — is untouched.
- `docs/api.md` (the `RattaTuning` section becomes a short note that the door closed and there is
  nothing to migrate, since it was never host API), `CLAUDE.md` (a standing rule for the door's
  life cycle; the Phase 19 cadence bullet now names the constant), the Phase 19 entry above (one
  line pointing here), and the 0.1.34 version pin in `gradle.properties` / `README.md` /
  `docs/integration-guide.md`.
- `RattaEmrTest` keeps its five tests: the floor-parameter test, which tested the door, is
  replaced by one pinning the two floors and the ceiling as the measured numbers they now are.
  **215 core / 5 ratta-emr within 12 ratta, all green; `:demo:assembleDebug` builds.**
  `gpaper-onyx` is untouched and `gpaper-core` unchanged.

**Nothing to verify on a panel.** Every value is the one that was already running, so the walk
that validates this phase is the one that produced the numbers. The host pin jump to 0.1.34 is
SN's arc 43 K8, after `publishToMavenLocal`.

### Phase 22 — The pencil bakes upright on Ratta (post-v0.1.0)
**Status:** ✅ Complete (2026-09-17) · **Publishes:** 0.1.35 · Opened 2026-09-17 for Notesprout
SN's Manta walk of NSE · Sketch (branch `sketch-manta` there).

On the Manta the baked `PENCIL` hairline landed **10–15× wider** than the firmware's live line.
The first reading was wrong: the bake is the same pixels on both panels, so the EMR size was
suspected, and a measurement door (`RattaTuning`, pencil EMR + bake pressure) was re-opened for
the walk. The artist's "10–15×" is what corrected it — no EMR mismatch is that large, and
`GraphiteGrain`'s lean profile is exactly that large (1× at 9°, ≈4.9× at 44°, ≈10.9× at 75°).
**The firmware's live line cannot widen with lean**, so a hairline drawn at an ordinary writing
angle previewed as a hairline and baked with the flank of the lead. Both Supernotes deliver
`AXIS_TILT`; the Nomad's K1 walk simply happened at an upright grip.

**What landed**
- **Core: `bakeTilt(style, tilt)`**, a `protected open` seam beside `bakePressure` and applied at
  the same one place (`bakePoints`, the raster composite). Identity by default — Onyx and the
  generic engine keep the leaning pencil, because their preview can show it. Stroke mode is
  untouched: the kept `Stroke` still carries the tilt the digitizer reported.
- **Ratta overrides it to 0 for `PENCIL`**, gated on `firmware` exactly as `bakePressure` is.
- **The door opened and closed inside the phase** — `RattaTuning` was never published in a
  release a host pinned; the EMR floor (120) and bake pressure (0.5) were not moved.

**Verified by hand on both panels (2026-09-17):** Manta and Nomad, upright and leaned, the bake
is the line that was previewed. 215 core / 12 ratta green.

### Phase 23 — The pencil previews its tone on Ratta (post-v0.1.0)
**Status:** ✅ Complete (2026-09-17) · **Publishes:** 0.1.36 · branch `pencil-tones` · Opened 2026-09-17 for
Notesprout SN's arc 44 "Pencils" (branch `pencils` there; plan + ledger in
`extensions/sketch/PENCILS_PLAN.md`, phase T1).

NSE · Sketch is growing fifteen greyscale pencil shades (`#000000 … #EEEEEE` in `0x11` steps) and
five lead sizes (1.2 / 2 / 4 / 7 / 12 px). The bake already takes both from `penColor` /
`penWidth`. The preview does not: `RattaPaperView.firmwarePenColor()` answers
`PENCIL_PREVIEW_GREY` (DARK_GRAY) for every pencil, so a black lead and a pale one would preview
alike. **The artist's decision (2026-09-17): the pencil preview maps to the nearest usable firmware
tone.**

**Planned**
- Pure `RattaInkMap.pencilPreviewFor(argb)` with **its own** thresholds — `firmwareColorFor`'s are
  "do not revisit" and stay untouched; a pencil bakes at pressure 0.5 through grain and reads
  lighter than its nominal colour, so it needs its own ladder. Must answer DARK_GRAY for `#555555`
  (K1's "spot on") and never LIGHT_GRAY (near-invisible). Starting ladder: levels 0–2 → BLACK,
  3–9 → DARK_GRAY, 10–14 → GRAY; the hand on the Nomad settles it.
- `firmwarePenColor()` routes `PENCIL` through it; the `PENCIL_PREVIEW_GREY` constant goes.
  `bakePressure` 0.5, `bakeTilt` 0, both EMR floors and the erase cadence **do not move**.
- `RattaInkMapTest` pins the ladder.
- Demo: the raster toggle gains shade + size cyclers (the walk surface), and each of the five lead
  sizes is rendered to a PNG before it reaches a panel (`CLAUDE.md`'s rule).
- A measurement door only if the first ladder misses, opened and closed inside the phase.
- `docs/api.md` + `CLAUDE.md` in the same commit as the code. Paintsprout Onyx green on its pin
  before publish.

Opus writes on Fable's brief; Fable reviews the diff before publish.

**Landed (2026-09-17 — as first written; the walk below moved one number)**
- **`RattaInkMap.pencilPreviewFor(argb)`** — pure, beside `firmwareColorFor`, with its own two
  private thresholds: `PENCIL_BLACK_MAX_LUMA` 42.5 (the midpoint of shade levels 2 and 3) and
  `PENCIL_DARK_GRAY_MAX_LUMA` 161.5 (the midpoint of 9 and 10), so levels 0–2 → BLACK, 3–9 →
  DARK_GRAY, 10–14 and anything lighter → GRAY. A boundary sits between two shades rather than on
  one, so no level is a rounding away from the other side. `firmwareColorFor`, its 85/187/222 and
  their "do not revisit" KDoc are **byte-for-byte untouched** — this is a second ladder, not a
  shift in the first. It never answers LIGHT_GRAY: that code renders near-invisibly, which is
  consistent for a solid line of near-white ink and wrong for a pencil, because the palest lead
  must still be *watchable while it is drawn*. `#555555` (the new default) and `#505050` (arc 43's
  lead, the one the hand actually paired with the 0.5 bake) both still answer DARK_GRAY.
  **Both numbers are starting values with a reason, not measurements**, and the KDoc says so.
- **`firmwarePenColor()` routes `PENCIL` through it** and **`PENCIL_PREVIEW_GREY` is gone.** Its
  KDoc's still-true half — the Phase 19 history, why BLACK was too dark, one tone per arming — is
  now in `pencilPreviewFor`'s KDoc and in `firmwarePenColor`'s; `PENCIL_BAKE_PRESSURE`'s KDoc, the
  companion's door-closing note and `CLAUDE.md`'s Phase 21 bullet all re-point at the ladder rather
  than at a constant that no longer exists. Nothing else moved: `bakePressure` 0.5, `bakeTilt` 0,
  `RattaEmr`'s two floors and `RASTER_ERASE_REDRAW_MS` are as they were. **No door**: the ladder is
  two constants in a pure object, and if the walk moves them it moves them in source.
- **Checked rather than assumed:** `penColor`'s setter already calls `rearmPenIfLive()` (as
  `penWidth`'s and `penStyle`'s do), so a shade picked mid-page re-arms the firmware pen on the
  next mark with no tool boundary and nothing had to be added.
- **`RattaInkMapTest` +5 (17 ratta, from 12):** all fifteen shade levels pinned one by one to the
  code they arm; both boundaries pinned from both sides, at the shade *and* at the luma; the
  `#555555`/`#505050` → DARK_GRAY pairing pinned **together with** `firmwareColorFor("#505050")` →
  BLACK, so the test states what the two ladders disagree about; LIGHT_GRAY refused across **all
  256 greys**, not just white; alpha ignored. The existing seven are untouched.
- **The demo's raster page gains a shade cycler and a lead cycler** (raster-only chrome, built and
  styled exactly like the stroke page's style/width/colour cyclers): shade steps the fifteen levels
  from 5 (`#555555`), lead steps 1.2 / 2 / 4 / 7 / 12 from 1.2, each tap wraps, each face carries
  its current value, each pushes straight into `penColor`/`penWidth` and reports the armed pencil
  on the gate-deferred status line. They replace the fixed `#505050` at 1.2 px. **The demo is still
  one tool** — no style choice on a raster page. The armed *firmware tone* is deliberately **not**
  reported: `RattaInkMap` is `internal` to `gpaper-ratta` and nothing public exposes it, and
  widening the public API to light up a status line is not a trade worth making.
- **`PencilRenderHarness` (`gpaper-core/src/test`, +1 core → 216)** — `CLAUDE.md`'s "render a new
  lead size to a PNG before it reaches a panel", which arc 44 triggers five times over. It drives
  the real `GraphiteGrain` and writes a contact sheet of the five leads × three shades × straight
  and curved marks, at 1× and at a nearest-neighbour 3×, plus a per-lead 3× crop, into
  `gpaper-core/build/pencil-renders/` (never committed). **It cannot drive `StrokeRenderer`** —
  that is `android.graphics` and an Android module's unit tests compile against `android.jar`,
  which has neither Skia nor AWT nor ImageIO — so the fleck loop is a hand-mirror of
  `drawPencil` (same levels, same `fleckPx(level, width)`, same `levelAlpha`, discs for round
  caps) onto a small self-contained rasteriser and PNG writer built on `java.util.zip` alone:
  **no new dependency**, in a repo whose whole test stack is JUnit 4. That makes it a *third* rasteriser, so
  its images are evidence about **geometry** and never about tone — 0.1.13 already measured Skia's
  own two paths ~40 % apart in tone on identical flecks. It also pins the 0.1.24 rule that produced
  the habit: a fleck is never wider than the lead that lays it.
- **What the renders show (read by eye at 1× and 3×, and measured threshold-free):** all five leads
  lay isotropic graphite with no combing, no connected bristle, no bead at a cap and no banding;
  the inked extent is the nominal lead plus one to three pixels at every size (1.2 → 4.0, 2 → 4.0,
  4 → 6.0, 7 → 8.0, 12 → 14.0, measured as the rows holding the middle 98 % of the mark's mass),
  i.e. **every lead reads at its nominal width plus about one fleck of bleed** — which is what the
  document promises, and it holds at the hairline as well as at 12 px, so nothing in the new range
  is quietly fatter or thinner than it says. The widest fleck on the 1.2 px lead is 1.2 px, the
  0.1.24 cap doing its job. One thing worth
  a second look on the panel rather than here: **an exactly axis-aligned hairline reads gappier
  than the same lead on a curve**, because a horizontal mark lines its lanes up with the pixel
  rows. It is a rasteriser artifact of straight-and-level marks, not a lead problem, and no hand
  draws that line — but it is the sort of thing that gets reported as "the thin pencil is broken".
- `docs/api.md` (a paragraph under the constant-bake one: the preview follows the lead's colour,
  why the ladder is its own, why it stops short of the lightest code, and that the boundaries await
  the walk), `CLAUDE.md` (the Phase 21 bullet's constant list corrected — `PENCIL_PREVIEW_GREY` was
  not re-opened but **outgrown** — plus one new standing bullet: one tone per arming limits a
  single mark, not the set of them).
- **215 → 216 core, 12 → 17 ratta, all green; `:demo:assembleDebug` builds.** `gpaper-onyx` and
  `gpaper-core`'s main source set are untouched, so the **public API surface is unchanged** and
  Paintsprout's pin is unaffected.

**The walk (the artist's hand, Nomad, 2026-09-17) — what turned the guess into a measurement**
- **Levels 7–9 previewed darker than they baked** on the first ladder (3–9 → DARK_GRAY). The
  DARK_GRAY ceiling moved 161.5 → **110.5** (the midpoint of levels 6 and 7): **0–2 BLACK, 3–6
  DARK_GRAY, 7–14 GRAY**, and the hand passed it. The BLACK ceiling (42.5) stood.
- **Levels 12–14 also preview darker as GRAY than they bake.** LIGHT_GRAY was trialled for them in
  a throwaway build and **rejected by the same hand** — it "doesn't work": the line cannot be
  followed while it is drawn. GRAY stays the palest rung; "never LIGHT_GRAY" is now measured, not
  only argued. Whether the host offers levels 13–14 at all is the host's question (arc 44 T3) —
  the ladder covers every grey either way.
- **All five lead sizes pass** — preview and bake agree in width at 1.2 / 2 / 4 / 7 / 12 px. No
  EMR change, no door opened.
- Fable reviewed the diff line by line (three wording corrections: the Phase 19 record says GRAY
  "was tried", not "too pale"; two "the third" miscounts). KDoc, `RattaInkMapTest`, `docs/api.md`
  and `CLAUDE.md` re-stated from "starting values" to the walked ones.

**Gate:** 216 core / 17 ratta green; `:demo:assembleDebug` builds; Paintsprout Onyx 203 green on
its pin; published to mavenLocal as **0.1.36**. SN re-pins at arc 44 T3.

### Phase 24 — The lead goes wide on Ratta (post-v0.1.0)
**Status:** ✅ Complete (2026-09-17) · **Publishes:** 0.1.37 · branch `pencil-tones` ·
Opened 2026-09-17 by Notesprout SN's arc 44 "Pencils" phase T3 (branch `pencils` there; plan +
ledger in `extensions/sketch/PENCILS_PLAN.md`).

Phase 23 gave the pencil fifteen shades and walked its five leads (1.2 / 2 / 4 / 7 / 12 px). T3 is
where the host picks which sizes it actually offers, and the artist went looking above 12 — where
`RattaEmr.EMR_MAX` had been clamping the live preview to 12 px since the PoC, so a 24 px lead
previewed as a 12 px one and baked at 24. **That is the width lie this project treats as the
serious one**, and it had been sitting behind a ceiling whose KDoc read *"the panel gains nothing
above it and the daemon lags"* — a sentence asserting two device findings, neither of which had
ever been made. Nothing had ever armed an EMR above 1200, because until arc 44 nothing asked to.

**Planned**
- Lift `EMR_MAX` to the widest size the hand walks, and rewrite its KDoc to say what is measured
  and what is merely untried. `EMR_MIN` (200) and `EMR_MIN_HAIRLINE` (120) **do not move** — the
  floors are measurements and this phase is only about the other end.
- `RattaEmrTest`: the ceiling pins move, and each walked width gets its own pin, so a lead the
  walk approved can never be silently clamped back.
- The demo keeps its widened lead cycler as the walk surface.
- `docs/api.md`, `CLAUDE.md` and this entry in the same commit as the code.
- Audit `gpaper-ratta` / `gpaper-core` for anything else assuming a 12 px maximum.

**Landed (2026-09-17)**
- **`RattaEmr.EMR_MAX` = 9600 (96 px)**, and its KDoc now separates the measurement from the
  assumption in as many words: 96 px is the widest lead a hand has walked, and it is the ceiling
  **because nothing wider has been tried, not because anything refused**. A host wanting more
  should expect a walk to grant it — the opposite of the old ceiling's story. `penSize` itself is
  unchanged: one `coerceIn` between a style-dependent floor and this ceiling.
- **`EMR_MIN` and `EMR_MIN_HAIRLINE` are byte-for-byte untouched**, as is every other Ratta
  constant (`PENCIL_BAKE_PRESSURE` 0.5, `bakeTilt` 0, `RASTER_ERASE_REDRAW_MS` 16,
  `RattaInkMap`'s two ladders). `gpaper-core`'s main source set and `gpaper-onyx` are untouched,
  so the **public API surface is unchanged** and Paintsprout's pin is unaffected.
- **The 12 px-maximum audit found nothing else to fix.** `RattaEmr.EMR_MAX` was the only place in
  either module where a maximum width was written down. The firmware **eraser** has a floor and no
  ceiling at all (`eraserEmr`, `radius * 50` coerced up to `ERASER_EMR_MIN` 400), so a wide rubber
  was never clamped. `RasterDirty`'s pad is `width + MARGIN_PX` — driven by the mark's own width,
  so it already grows with the lead and needed no change; the one consequence worth stating is
  that at a 96 px lead a run's announced rect is ~452 px a side rather than the ~284 a 12 px lead
  makes of the same 256 px span (`MARGIN_PX` is 2), which costs a
  raster host a larger before-image per run exactly as it should. The remaining "12 px" in the
  tree are unrelated: `PencilRenderHarness`'s cell geometry is arc 44's five lead sizes, and
  `docs/api.md`'s "12 px-inflated box" is the selection overlay's inflation. One thing the audit
  did turn up and the KDoc now says: `RattaEmr`'s own opening paragraph notes the Needle
  penSizeArray running "~200…2400", and the walk arms sizes well past that and the firmware
  renders them — **that array is the range Ratta's own app picks from, not a bound the daemon
  enforces.** Same mistake in miniature, and the reason the floor argument rests on what a thin
  line *looks* like rather than on where the array starts.
- **`RattaEmrTest` +1 test (17 → 18 ratta):** `a wide pen stops at the ceiling` now pins 12 px at
  1200 (nowhere near the ceiling now), 40 px passing through at 4000, and 200 px clamping at 9600;
  the new `every lead the hand walked arms the width it asked for` pins all seven walked sizes
  (16 / 20 / 24 / 32 / 48 / 64 / 96 → 1600 / 2000 / 2400 / 3200 / 4800 / 6400 / 9600) one by one;
  the floors-and-ceiling test keeps its two floors and takes the new ceiling. The class KDoc says
  why the ceiling is pinned for the opposite reason to the floors.
- **The demo's lead cycler keeps 1.2 … 96** (twelve leads), with its KDoc rewritten to record that
  16 … 96 are the walk surface this phase was opened by and why they stay: 96 is what makes the
  ceiling a measurement rather than a number in a KDoc.
- `docs/api.md` (the "200…1200" sentence becomes 200…9600 plus a short paragraph on the
  measurement and on what the number is *not*), `CLAUDE.md` (the Phase 19 hairline bullet's clamp
  text corrected, plus one new standing bullet: **a limit nothing ever reached is not a
  measurement, and it will be believed anyway** — a bound stated as a device finding must name its
  walk or admit it is a guess, and when a clamp is the suspect, ask first whether anything has
  ever touched it).
- **216 core / 18 ratta green; `:demo:assembleDebug` builds.**

**The walk (the artist's hand, Nomad, 2026-09-17)** — with the ceiling lifted, PENCIL leads of
**16 / 20 / 24 / 32 / 48 / 64 / 96 px all preview at the width they bake**, and no lag was reported
at any of them: *"all of those wide-lead sizes work."* Supernote's own notes app offers widths
around 24 px, well inside the walked range. The old 1200 was never contradicted by a measurement,
because it was never met by one.

**Gate:** 216 core / 18 ratta green; `:demo:assembleDebug` builds; Fable reviewed the diff and published
**0.1.37** to mavenLocal (`GPAPER_VERSION`, `README.md`, `docs/integration-guide.md` bumped). SN
re-pinned at arc 44 T3 (`:sn-screen` 0.1.35 → 0.1.37) and walked the twelve leads on the Nomad;
**arc 44 froze at T5 (2026-09-17)** on the user's hand walks — Phases 23 and 24 are closed with
it. `pencil-tones` merged to `main` (`--no-ff`) on the artist's word, 2026-09-17, and deleted.

---

### Phase 25 — Graphite on paper: the wide lead stops being a comb (post-v0.1.0)
**Status:** ✅ Complete (2026-09-17) · **Publishes:** 0.1.38 · branch `graphite-tooth` ·
Opened 2026-09-17 by the artist's Manta screencap of NSE · Sketch's 96 px lead: *"it doesn't
look like a natural graphite grain. It looks like a series of lines more than anything."*

It was. Reproduced offline (a JVM dump of `GraphiteGrain.of` rendered in Python — the pure-Kotlin
promise paying off), and the mechanism was **not** the fleck jitter, which was the first guess and
changed nothing at 1.0: the centre of the mark was laid evenly along its length and the **rim came
in bunches with a ~4 px period**, each bunch a short bar across the mark. A cross-section is a
rigid comb turned to the smoothed travel direction, and that direction wobbles by a couple of
degrees after `TANGENT_SMOOTH_PX` — nothing at the centre line, **1.7 px along the stroke on a
fleck 48 px out**, twice the station pitch. Combs pile up and part at the rim. Invisible on the
12 px lead every earlier phase looked at; the whole look at 96. Smoothing harder would need a
~1000 px window to hold that lever arm still, which would drag every curve.

**Landed (all in `GraphiteGrain`, `gpaper-core` only — public API unchanged)**
- **`LEVER_JITTER` (0.08 px along per px out):** a fleck's along-the-stroke freedom grows with its
  distance from the centre line, so the rim flecks land a few px ahead of or behind their station
  — more than the wobble can move them — and the bunching averages out. Centre flecks keep their
  cell. `JITTER` raised 0.62 → 1.0 in both axes while there (a full cell; the comb was the real
  fault but a lattice that shows through at 0.62 is a second one).
- **The skate is two-dimensional** (`SKATE_WIDTH_PX` 5): it was a function of arc alone, so it
  lifted a whole cross-section at once — on a fine lead a streak, on a 96 px lead a **bar across
  the mark every 26 px**. Now long along and short across: streaks in the direction of travel.
- **The sheet's tooth (`tooth`, `catches`, `TOOTH_CELL_PX` 3.5 / `TOOTH_WEIGHT` 0.55 /
  `TOOTH_SEED`):** with the comb gone the mark was white noise — every site an independent coin
  toss, an even spray that reads as static. Real tooth comes in patches; so a two-octave value-noise
  field in **page** coordinates, seeded by a constant (the sheet, not the stroke), and a site's catch
  is a blend of its own toss and the tooth height under it. Mottled like paper; two strokes over the
  same spot share the same hollows; at full coverage the field is overruled and a hard press goes
  solid. Applied to the tap as well as the sweep.
- **Total ink is unchanged within 1 %** (measured on the offline render), so the fifteen-shade
  ladder the hand approved in Phase 23 does not move; the texture is redistributed, not darkened.
  Checked at 96 px / 0.5, 96 px / 1.0 (solid), 24 px, 5 px, the 1.2 px hairline, and a 12 px lead
  at 60° (pale, broad, mottled like shading): nothing regressed on the narrow leads BOOX draws.
- **217 core green**; the determinism pins in `GraphiteGrainTest` pass untouched — the field is a
  stateless hash like everything else here.

**Gate — passed (the artist's hand, Manta, 2026-09-17):** SN re-pinned `:sn-screen` at 0.1.38, the
release host + `NSE · Sketch` installed, the 96 px lead drawn by hand: *"Sooooo much better :)"*
`graphite-tooth` merged to `main` (`--no-ff`) the same day and deleted.

### Phase 26 — Two rasters: graphite and ink (post-v0.1.0)
**Status:** ✅ Complete (2026-09-17, the artist's hand on the Nomad) · **Publishes:** 0.1.39 ·
branch `two-rasters` ·
Opened 2026-09-17 by the artist's decision for NSE · Sketch's arc 45 "Ink" (Notesprout
`extensions/sketch/INK_PLAN.md`): *"in the real world, ink is more permanent than pencil"* — the
gel pen must not lift under the rubber. The page held one ARGB bitmap and a pixel does not know
which tool laid it, so the fix is the page's data model, not a colour key: **two rasters, one
picture.**

**Scope (Fable's brief to Opus; Fable reviews the diff before publish)**
- `RasterLayer { GRAPHITE, INK }` in `gpaper-core`. `CanvasPaperView` holds `graphiteRaster` and
  `inkRaster`, both allocated lazily as `pageRaster` is today.
- **Routing by style**: `compositeIntoRaster` bakes `PENCIL` into graphite and every other style
  into ink — a fresh mark, a `loadStrokes` bake and an `addStrokes` bake alike.
- **Flatten = `DARKEN`**: the committed-layer draw paints graphite then ink with
  `PorterDuff.Mode.DARKEN`, so each pixel is the darker of the two — order-independent, and right
  for a coloured ink later. The Ratta live preview is untouched.
- **The rubber rubs graphite only** (`eraseRasterAlong`); the ink raster is never read by an
  erase. `RasterRubbing` and `RasterRub` are unchanged — an `inkLift` fraction is a future
  decision, not this phase.
- **Layer-qualified API**: `getPageRaster(layer)` / `loadPageRaster(layer, bitmap)` /
  `copyPageRaster(layer, rect)` / `swapPageRaster(layer, patches)`, and a layer on
  `PaperListener.onRasterWillChange` / `onRasterChanged`; **the un-layered forms keep meaning
  graphite**, so Paintsprout compiles unchanged against a re-pin. One contact announces exactly one
  layer. `clear()` drops both. `RasterDirty` unchanged.
- Demo: the raster page draws pencil + pen + rubs, and renders the flatten to a PNG before a panel
  sees it (this file's standing rule). `docs/api.md` + `CLAUDE.md` in the same commit.

**Landed (built 2026-09-17, awaiting the gate)**
- **`RasterLayer { GRAPHITE, INK }`** in `gpaper-core`, with `RasterLayer.of(style)` the one
  place the routing is decided (`PENCIL` → graphite, every other style → ink). Pure Kotlin.
- **`CanvasPaperView`** holds `graphiteRaster` + `inkRaster`, each allocated lazily on its
  own first mark — so a pencil-only page costs what it always did. `compositeIntoRaster`
  makes one `Canvas` per layer anything actually lands in; every drop site
  (`loadStrokes`, `clear`, `clearForContentSwap`, `release`) drops both.
- **The flatten is one added blit**: `drawCommittedContent` paints graphite as before and
  ink over it through a single reused `Paint` carrying `PorterDuff.Mode.DARKEN`.
  `renderToBitmap` goes through the same method, so the picture and the panel agree.
- **`eraseRasterAlong` names `graphiteRaster`** — the artist's rule held by construction,
  not by a test on pixels. `RasterRub` / `RasterRubbing` / the pass mask / the cadence seam
  are untouched, and an erase never reads, allocates or announces the ink image.
- **Layered API + un-layered defaults**: `loadPageRaster` / `getPageRaster` /
  `copyPageRaster` / `readPageRaster` / `swapPageRaster` and both
  `PaperListener` raster callbacks take a `RasterLayer`; the 0.1.38 forms are interface
  defaults meaning `GRAPHITE`. The engine calls **only** the layered forms, and the
  un-layered listener default is deliberately **silent for ink** — a legacy listener's
  `readPageRaster(rect)` reads graphite, so forwarding an ink change would hand it the
  wrong before-image.
- **`OnyxPaperView`**'s two overrides moved to the layered forms; nothing else on Onyx
  changed. **`RattaPaperView`** still needs no override, and its comment now says why two
  rasters do not disturb either reason.
- **Demo**: a `Pen (ink)` toggle beside Shade/Lead (the SN gel pen — `PEN`, 5 px, black;
  the cyclers keep stepping while it is armed and take effect when the pencil returns), an
  undo history keyed by `(layer, tile)` that swaps per layer, `Swap pg` reading and swapping
  **both** rasters, a **`Dump`** button that wall-clocks `renderToBitmap()` and writes the
  flatten to `getExternalFilesDir(null)/flatten-<epoch>.png` (`flatten render: WxH in N ms`)
  — the "render it to a PNG before a panel sees it" door — and the armed raster tool in the
  status head.
- **220 core / 18 ratta green** (+3 core: `RasterLayerTest` walks `StrokeStyle.entries` so a
  new style cannot fall through the routing, and `LegacyRasterHostTest` is a 0.1.38 host
  whose *compiling* is the source-compatibility guard); `:demo:assembleDebug` builds.
- `docs/api.md` (raster section rewritten: the two rasters, the `DARKEN` flatten, the
  layered calls, the graphite-only rubber, the silent-ink rule for legacy listeners) and
  `CLAUDE.md` (one new standing bullet in the raster block) in the same commit.

**Gate:** `./gradlew test` green (core + ratta + onyx); Paintsprout Onyx green on its pin; the
Nomad demo by the artist's hand — pen over pencil, pencil over pen, rub each way: graphite lifts,
ink stays; flatten redraw ms vs. 0.1.38 and demo PSS recorded here; 0.1.39 to mavenLocal.

**Gate — passed (the artist's hand, Nomad, 2026-09-17):** 220 core / 18 ratta green; Paintsprout
Onyx compiled against a throwaway 0.1.39 re-pin with no source change (`:app:compileDebugKotlin`
green, pin reverted); the demo walk — pencil shading, gel pen across it, rubbed both ways, pencil
over ink and rubbed again, undo/redo of a mark, a pen line and a rub — *"Nothing feels off."*
The flatten dumped from the demo and inspected at 1× and 3×: ink solid through the rubbed
graphite, the rub corridors only in the graphite, no fringe at a crossing. **Measured:**
`renderToBitmap()` of the 1404×1711 flatten **37 ms** (a new instrument — there is no 0.1.38
`Dump` to set beside it; a pencil-only page skips the second blit entirely); demo PSS **48.8 MB
at launch → 70.9 MB** after the walk with both rasters live (each ~9.6 MB on the Nomad); undo
swaps 7–20 ms for 6–9 graphite tiles; a pen line's entry 33 tiles on ink alone, every rub entry
on graphite alone. 0.1.39 published to mavenLocal.

**Consumer closed (2026-09-18):** Notesprout SN re-pinned 0.1.39 at arc 45 / G3 (`sn-screen`), and
the sketch face now carries both rasters — per-layer saves as lossless WebP, per-layer undo
entries, the layered listener overrides only. The user's Nomad hand walk was clean: pencil over
pen and rubbed, pen over pencil and rubbed, a rub over ink alone, undo/redo across both rasters,
Bring in ink then rub then undo — *"Clean!"* Face PSS 67.7 MB with both rasters live vs. 64.2 MB
at one; an ink lattice's undo entry costs exactly what the same graphite lattice's does (368 tiles
/ 6 029 312 B each). Merge of `two-rasters` to `main` pending the user's word.

### Phase 27 — A white lead previews LIGHT_GRAY (post-v0.1.0)
**Status:** ✅ Complete (2026-09-18) · **Publishes:** 0.1.40 · branch `two-rasters` ·
Opened 2026-09-18 by the artist's decision for NSE · Sketch, before arc 45 merges: the pencil
palette narrows to **the four tones the firmware has** — black, grey, light grey (ladder levels
0 / 5 / 9, the three the preview hits exactly) and **white** (level 15), the white lead being a
*lightener*: flecks go down `SRC_OVER` on the graphite raster, so a white one pales the graphite
under it — the precision the rubber does not give — and lays nothing on bare paper under the
`DARKEN` flatten.

**Scope.** One rung on `RattaInkMap.pencilPreviewFor`: `PENCIL_GRAY_MAX_LUMA` = 246.5 (the midpoint
of level 14 and white), above which the preview arms LIGHT_GRAY. Every grey the hand rejected
LIGHT_GRAY for (12–14) still previews GRAY — a grey lead is watched while it is drawn; a white
lead's honest preview is the faintest tone the panel has, since a GRAY trail that vanished at
pen-lift would say the opposite of what the lead does. `firmwareColorFor` untouched. The ratta test
"never answers LIGHT_GRAY" becomes "for white and for nothing greyer". No demo change, no API
change; `penColor` = `0xFFFFFFFF` is the whole host-side ask.

**Gate:** `./gradlew test` green; the white lead on the artist's Nomad through NSE · Sketch (the
consumer walk stands in for a demo walk — the demo's Shade cycler never reaches white).

### Phase 28 — Graphite on the panel: the pencil's live preview goes direct on Ratta (post-v0.1.0)
**Status:** ✅ Complete (2026-09-19, the user's hand on the Nomad and the Manta — *"we have ourselves a winner"*, *"let's freeze this. It works."*) · **Publishes:** 0.1.41 · branch `ebc-live` (from
`ebc-probe`, which carries the `probe-ebc` app — the measurement door this phase is built on; its
README is the reference for every number below).

**Why.** On Supernote the pencil's live preview is the firmware daemon's needle in one grey, and
the mark it lays lands at pen-up through a bake + overlay clear — the flash. Atelier has no
flash and sixteen greys because it never uses the daemon for a stroke: it paints straight into
the panel driver (`/dev/ebc`), which the vendor SELinux policy lets any app open (`allow appdomain
rga_device`). `probe-ebc` proved it from an `untrusted_app` on the Nomad and the Manta: 16-grey
pixels in frame 0, one `HTEINK_IOC_DISPAREA` (mode 7, flag 1 — Atelier's own call) per event, no
flash. And it found the physics: **a solid grey lands black and lightens** (the 16-grey waveform
passes through black), while **black flecks land at once** — which is exactly what `GraphiteGrain`
lays. The user's hand on both devices: *"works perfectly, very much like Atelier."*

**The user's decisions (2026-09-18):** native code lives **inside `gpaper-ratta`** (a small C
file; building g-paper needs the NDK, consumers get the `.so` in the AAR); **pressure returns to
the Ratta pencil** (the constant 0.5 bake existed only because the needle could not show tone);
**pencil only** — pen, rubber and stroke-mode pages keep the firmware path; Opus codes on Fable's
brief, Fable reviews, the user walks both devices.

**Design**
- `gpaper-ratta` gains `EbcPanel` (internal): opens `/dev/ebc` `O_RDWR|O_CLOEXEC`, `HTEINK_IOC_GETINFO`
  (`0x48545201`, 24 B: `[1] = h<<16 | w`, `[3] = frameBytes`), `mmap(frameBytes)` of frame 0,
  and `display(rect, mode 7, flag 1)` through `HTEINK_IOC_DISPAREA` (`0x48545701`, the 24-byte
  `{l,t,r,b; bufOffset=0; u8 mode; u8 flag}`), via a JNI pass-through `ebc_jni.c`
  (open/close/ioctl/mmap/munmap). Frame pixels are one byte each, 4-bit grey `0x00`…`0x0f`.
  Absent or refused → the pencil keeps today's needle preview, `Log.w` once.
- **Rotation by geometry** (measured): panel ≠ screen size → Nomad's `panelX = screenY`,
  `panelY = panelH−1 − screenX`; equal → Manta's identity. Screen coordinates, so the view's
  `getLocationOnScreen` offset applies first.
- **`RattaPanelTone`** (pure Kotlin, tested): the compositor's Android-grey → 4-bit table, identical
  on both devices: 0–75→0 · 76–87→1 · 88–99→2 · 100–107→3 · 108–119→4 · 120–131→5 · 132–139→6 ·
  140–151→7 · 152–167→8 · 168–187→10 · 188–195→11 · 196–203→12 · 204–215→13 · 216–223→14 ·
  224–255→15 (level 9 is never produced). Live pixels go through it so the pen-up recompose writes
  the same levels back — the mirror is invisible.
- **The live layer.** One page-sized `ALPHA_8` scratch (`liveGraphite`) in `CanvasPaperView`'s
  Ratta subclass. Per event the stroke so far runs through `GraphiteGrain.of(points, width, seed,
  prefix = true)` with the stroke's pending id and the engine's bake parameters, and only the
  flecks past the count already laid are drawn by `StrokeRenderer` into the scratch — same flecks,
  same rasteriser as the bake. The dirty rect is flattened as `drawCommittedContent` flattens
  (graphite ⊕ scratch-as-shade, `DARKEN` ink, over white), toned, rotated, written, displayed.
- **`GraphiteGrain` prefix mode** (pure, tested): the filters are causal by design; prefix mode
  omits the **end cap** and lays nothing until the arc passes the landing window (`2 × LANDING_TRIM_PX`),
  so a prefix's flecks are exactly the first N of the whole stroke's. Test: for every prefix of a
  recorded stroke, `of(prefix, prefix=true)` ⊂ `of(whole)` as an ordered prefix.
- **A paint thread** owns the ioctl (it blocks up to ~65 ms while an update is in flight):
  the UI thread posts fleck batches; the thread unions whatever accumulated and sends one DISPAREA.
- **The firmware is kept off the pencil**: with the pencil armed on a raster page and the panel
  open, the tool push issues a full-screen disable instead of arming the needle (Atelier's
  `sendFullScreenDisableArea`). Pen-up: the stroke bakes as today (`compositeIntoRaster`), the
  scratch is cleared in the mark's rect, and `bakeAfterCommit` records + presents at once — no
  `pendingBake`, no ladder, there is no overlay ink to drop. The window is **never invalidated
  mid-stroke** (the compositor would overwrite fresh dabs with older pixels — measured).
- `bakePressure` / `bakeTilt` return identity for the direct path (pressure is back; tilt too —
  the preview can now show a leaned lead), and stay 0.5 / 0 when the panel is unavailable.
- Demo: the raster page shows `panel: direct` / `panel: needle` in the status head. `docs/api.md`
  (Ratta section: what the pencil does now), `CLAUDE.md` (the standing rules: never invalidate
  mid-stroke, tone through the table, the daemon disabled for the pencil) in the same commit.

**Known limits (this phase):** a fleck over a template line previews over white and darkens a
little at pen-up; live rubbing through the panel and the ink pen are later phases.

**Gate:** `./gradlew test` green (core + ratta); `:demo:assembleDebug`; the user's hand on the
Nomad and the Manta through the demo's raster page — light and hard, fast and slow, over ink, undo;
no flash, no change at pen-up; 0.1.41 to mavenLocal by the user.

**Landed** (2026-09-18, branch `ebc-live`, unwalked — the device gate above is still open).

- **`gpaper-ratta` builds native code now.** `src/main/cpp/{CMakeLists.txt,ebc_jni.c}` →
  `libgpaper_ebc.so` (arm64-v8a only), `ndkVersion 28.2.13676358` + cmake 3.22.1 in the module's
  Gradle. Seven pass-through entries (open / close / ioctl-with-direct-ByteBuffer / mmap / munmap /
  lastErrno / strerror), the probe's shapes, no shared code with `probe-ebc`. `EbcNative` guards
  `System.loadLibrary` with `catch (Throwable)` and gates every call on `available`. Verified: the
  `.so` is in `demo-debug.apk` and its symbols carry the `…gpaper.ratta.EbcNative` names.
- **`EbcPanel`** (internal): fd + GETINFO geometry + mmap of frame 0 + a `HandlerThread`
  ("gpaper-ebc") that owns every DISPAREA, unioning whatever queued while the previous ioctl
  blocked. Pixels are written into the mapping on the **calling** thread before the rect is
  queued — the display call only says "show what is there", and writing on the panel thread would
  put the newest dab behind the current wait. Refusals are one `Log.w` and `isOpen` stays false.
- **`RattaPanelTone`** (pure, 7 tests): the measured table, every boundary pinned from both sides,
  level 9 proved unreachable. `levelOf` **rounds** the luma rather than truncating — the weights
  sum to one, so a plain 188 grey comes back as 187.99998 and truncation would drop it a level at
  exactly the boundary where a level changes.
- **`EbcGeometry`** (pure, 8 tests) and **`EbcDisplayArg`** (pure, 5 tests): the rotation as a
  bijection over a whole small panel, the turned rect's area and orientation, the 24-byte struct
  byte for byte, and mode 7 / flag 1 / both request codes pinned as *found*, not chosen.
- **`GraphiteGrain.of(…, prefix)`** (pure, 7 new tests): no end cap, nothing until the path has
  settled past `2 × LANDING_TRIM_PX`, and every prefix of three synthetic strokes (straight,
  curved-and-rolling, landing excursion) proved an exact ordered prefix of the whole at **every**
  k. The decidability test is stated against the arc to the **second-to-last** point, because every
  window in the file is walked with a `while (i < size …)` bound and a window that runs out of
  samples answers from a shorter stretch than the whole stroke will.
- **Core seams** (nothing public): `onLiveStrokeExtended(points)`, `rasterFor(layer)`,
  `pendingStrokeSeed()`, a `bakePoints(points, style)` overload beside the `Stroke` one, and
  `drawPencilGrain(canvas, grain, from, color, width)` onto the shared
  `StrokeRenderer.drawPencilFlecks` — one rasteriser, the bake's, called with `from = 0` by the
  bake and with the laid count by the preview.
- **`RattaPaperView`**: `directPencil` (panel open ∧ raster ∧ PENCIL ∧ PEN), the daemon
  full-screen-disabled for it from `applyToolToFirmware` / `rearmPenIfLive` / `setExclusionRects`,
  a `pageMode` override so a mode change re-pushes, `bakePressure`/`bakeTilt` identity while the
  panel is open, a page-sized live **alpha mask** + a grown-as-needed batch bitmap, per-batch
  flatten (white → graphite → live flecks → ink by `DARKEN`) → tone → `panel.post`, and
  `bakeAfterCommit` recording + presenting at once with no `pendingBake` for a direct contact.
  Cancel, and a stroke consumed as a gesture, drop the live layer and re-tone the rect from the
  page images alone.

**Deviations from the design above, and why**

1. **The two filter seeds are capped at 50 px for every caller, not only for prefixes.**
   `seedLean`'s windows (40 px for width, **150 px** for darkness) are lookaheads, so the design's
   "lays nothing until the arc passes `2 × LANDING_TRIM_PX`" was not on its own enough to make a
   prefix agree with the whole. Two ways out: gate prefixes at 150 px instead — a centimetre of
   dead hand at the start of every stroke, and short strokes never previewing at all — or cap the
   seeds, which the brief's "make it prefix-safe by the same rule: decided from the first 50 px
   only" authorises. Capped. **This moves the committed pencil very slightly on every engine**:
   the darkness filter now starts from the mean lean over the first 50 px instead of the first
   150. Invisible on a stroke drawn at one angle, and nothing at all past the first filter window,
   but it is a change to an approved bake and the walk should be looked at with it in mind. All 35
   existing `GraphiteGrainTest` cases still pass unchanged.
2. **The live layer is a `ByteArray` alpha mask plus a small ARGB batch scratch**, not a
   page-sized `ALPHA_8` bitmap. Same memory, same flecks, same renderer — but reading a rect back
   out of an `ALPHA_8` bitmap rests on a Skia conversion (`getPixels` from A8 to N32) that nothing
   here can verify without a device, and a silent wrong answer there is a preview that never
   appears. The batch is rasterised into an ordinary ARGB bitmap, read with the plain call, and
   composited into the mask with the `SRC_OVER` arithmetic a Canvas would have done.
3. **`mmap` falls back to the whole five-frame length** if mapping frame 0 alone is refused. The
   design says map frame 0; the probe proved only the five-frame call, and a driver that validates
   the length would leave the pencil dead for a saving of nothing. Same address, same first frame.
4. **The demo shows the path as a log line, not in the status head** — the brief's stated
   alternative. `panel: direct …` / `panel: needle …` at `Log.i`/`Log.w` on `GPaperRatta`, plus a
   paragraph in the demo's capability notes. Putting it in the status head would have meant
   widening `RattaEngine` with a public probe to serve one line of demo chrome.
5. **`EbcPanel.close()` allows a later re-open** when the session had actually opened (a *refused*
   one is still never retried). A view detached and re-attached is ordinary, and it must not cost
   the pencil its panel for the rest of the process.
6. **`onGestureStrokeConsumed` gained a direct branch.** A smart-lasso or scribble-erase stroke
   commits nothing, so a direct contact's graphite would have stayed on the panel belonging to no
   mark; it drops the live layer and re-tones instead of running the overlay ladder (there is no
   overlay ink — the daemon was off).

**What no one can know without the devices:** that the driver still answers from inside an AAR in
a host process the way it did from the probe; that mapping one frame is accepted (hence 3); that
the preview and the bake agree to the eye at pen-up; that a mid-stroke frame from a *host's* own
chrome does not spoil the preview (the engine presents none, but nothing stops a host); that the
per-batch flatten keeps up with a fast hand on a Nomad; and every question of feel.

**First walk (2026-09-18, Nomad + Manta, both direct in the log):** *"feels like solid mode, not
flecks; too wide for 1.2 px on the Manta."* Two causes, both fixed the same evening: (1) the
flecks were alpha-graded greys and the panel's waveform trails on a grey — **flecks are now
opaque on the direct path**, bake and preview alike (`opaquePencilFlecks` seam, false everywhere
else); (2) tilt had come back with pressure and a leaned hairline widened — **the user's
decision: the Supernote pencil stays upright** (`bakeTilt` 0 on both paths).

**The lag was the grain, and the grain was being asked the wrong question (2026-09-18,
Nomad).** `onLiveStrokeExtended` called `GraphiteGrain.of(points, …, prefix = true)` on the
**whole** stroke at every MotionEvent, so a mark a thousand samples long re-decided every
station already on the panel in order to find the one or two that were new: a 1252-event slow
stroke cost **4352 ms of grain on the UI thread**, 3.5 ms an event and climbing with the
length, which the hand feels as the ink dragging behind the nib. Toning and posting the batch
were under a millisecond an event throughout — the grain was the whole of it. The fix is
`GraphiteGrain.Sweep` (`begin(width, seed)` → `extend(points)` returns **only** the flecks
newly decided): the station loop now runs on a resumable state object, `of` and `Sweep.extend`
share that one loop rather than keeping two copies of it that would drift apart, and the same
1252-event stroke measures **3402 ms → 6 ms** on a JVM. `RattaPaperView` keeps the
provisional lay for the undecidable first ~50 px exactly as it was — it is the one place the
whole stroke is still swept per event, and a stroke that short has barely any stations.
`GraphiteGrainIncrementalTest` pins the invariant that earns the resume: for five synthetic
strokes (straight, curved-and-rolling, a landing excursion, one full of zero-length steps, one
with pressure and tilt both moving) and for every way the points can arrive — one at a time,
in random bites, all at once, two halves — the concatenation of every `extend` equals
`of(points, …, prefix = true)` on the whole list, element for element. And because a refactor
of the loop that lays every pencil mark on every engine needs something that fails loudly if
one fleck moves, `GraphiteGrainPinTest` pins nine strokes' grain as a checksum over every
coordinate's raw bits: **it was written and made green before the refactor, and never moved.**

**Second walk (2026-09-18/19, Nomad): a shade is a DENSITY, not a grey.** The first walk's
fix made the flecks opaque and the marks stopped trailing — for black. The paler the lead,
the worse it still was: *shade 0 perfect, 5 laggy, 9 more, 13 "starts black then switches"*.
The panel's own frame, read back while **Atelier** drew a light-grey pencil, says why in one
number: **3401 stroke pixels, every one of them level 0, pure black.** Atelier never sends the
panel a grey for a pencil at all. Its sixteen shades are sixteen *densities* of the one ink —
which is exactly what the probe's physics had already said and nobody had followed through:
the 16-grey waveform passes **through** black on its way to a grey, so a grey pixel lands
black and lightens over the next second or so while a black pixel is simply there. Opaque grey
flecks are no better than alpha-graded ones; the fault was never the alpha, it was the *grey*.
**The user's decision: on Supernote's direct path the pencil's shade becomes fleck density and
every fleck is black — live preview and bake alike. BOOX and Paintsprout untouched.**

What changed. `GraphiteGrain.of(…, density)` and `begin(…, density)` scale the **coverage**
each site is tested against and nothing else — never a level, never a fleck size, never where
a station falls. That makes a thinned mark an **ordered subset** of the full one, because
`catches` weighs a site's own fixed coin toss against the coverage and the toss does not move
with it: the same specks, in the same places, at the same darknesses, with some left out
(`GraphiteGrainDensityTest`, 8 cases — density 1 identical to today, the subset property, the
sweep/prefix agreement in every chunking at three densities, density 0 laying nothing, and the
clamp). `GraphiteGrainPinTest` never moved, which is the byte-identity guard for density 1.
The stop-gap `opaquePencilFlecks` boolean from the first walk is gone, replaced by
`PencilInk(color, opaque, density)` and `CanvasPaperView.pencilInk(color)` — a `protected open
fun`, asked **per stroke** at every pencil render (raster bake, committed record, live layer,
drag) so an engine can answer from the shade that was picked. `StrokeRenderer.draw` takes a
`pencilInk: PencilInk? = null`; null is the stroke's own colour, alpha-graded, at density 1,
which is every other engine and `StrokeRasterizer`. `RattaPencilInk.of(argb)` is the Ratta
answer: luma ≥ 224 → **white, opaque, density 1** (the lightener lead — Phase 27 — and white
lands as fast as black), otherwise **black, opaque**, at the density its luma asks for.
`RattaPaperView` latches the contact's `PencilInk` at ACTION_DOWN and uses it for the sweep,
the fleck rasterisation and the flatten (`toneAndPost` composites the live alpha with the
**ink's** colour, not `penColor`, or the panel would see a grey no fleck on it is).

**The curve is Atelier's own, measured (Nomad, 2026-09-19).** `probe-ebc`'s dump was pointed
at one Atelier stroke per shade of its sixteen-step palette and the black panel pixels counted
per pixel of stroke length, relative to the black lead's 2.67: luma 80→0.82 · 96→0.77 ·
104→0.72 · 112→0.69 · 128→0.63 · 136→0.58 · 144→0.56 · 160→0.48 · 170→0.42 · 182→0.37 ·
192→0.32 · 200→0.27 · 208→0.25 · 221→0.15. `density = 1 − 0.85 · (luma / 221)^1.5`, floored at
0.15, sits within a few percent of all fourteen (`RattaPencilInkTest` pins them). The three
constants are named and their KDoc says what they are: a fit to **Atelier's** HB pencil, not
to ours — what is borrowed is the *shape of the ladder*, how much paler each rung is than the
one below, which is what a hand judges when it picks a shade. Whether our own grain at 0.51
looks like a `#999999` lead is a question for the walk.

**Third walk (2026-09-19, Nomad): the shade must stay a shade — the DISPLAY is what
dithers.** The density landed cleanly under the nib. It was still wrong, and the artist's
words say why in one line: *"Atelier uses greyscale colours; this just leaves less graphite
down, so shade 13 looks like a bug."* A density is a change to the **mark**; what the second
walk was chasing is a fault in how the panel **shows** one, and the two must not be traded
for each other. The panel read-back was right — Atelier sends the panel nothing but black
pixels — and the conclusion drawn from it was wrong: Atelier **dithers** a grey stroke into
an even pattern of black dots (its own Floyd–Steinberg/Atkinson ditherers), so a light
stroke keeps its whole shape and reads as a flat light grey. We thinned the grain instead.

**The user's decision:** the pencil stays grey in the data; on the direct path **the display
is a blue-noise dither of the flattened page**, live and at pen-up alike, so every displayed
pixel is black or white — both of which land on the panel's first frame — and the live
preview and the pen-up mirror agree pixel for pixel.

What changed.

- **Shade-as-density is reverted on Ratta.** `RattaPencilInk` and its test are gone, the
  `pencilInk` override with them: the pencil is the core's own answer on every path — the
  lead's colour, alpha-graded, anti-aliased, density 1 — and `contactInk` is that. The
  `PencilInk` seam and `GraphiteGrain`'s density dial stay (tested, harmless, and unused by
  anything shipped): the seam is how an engine says how the pencil must be drawn on its
  glass, and this engine no longer needs to say anything. `bakePressure` / `bakeTilt` are
  untouched, and `GraphiteGrainPinTest` never moved.
- **`Dither` + `BlueNoise64`** (core `geometry/`, pure, 11 tests): a 64 × 64 void-and-cluster
  threshold matrix, every value 0…255 exactly sixteen times, tiled over the page, and
  `black(grey, x, y)`. Position-keyed and stateless, which is the whole point — two
  renderers looking at the same grey at the same page pixel always answer the same.
  `DITHER_GAMMA` (1.0) is the one knob for a walk, documented as such: Atelier's light
  shades read darker than linear, so the ladder a hand judges may not be the ladder the
  arithmetic gives, and that is not a thing to guess at from a desk.
- **A display seam in core, nothing public.** `drawCommittedContent(canvas, forDisplay)` —
  true from the window record and the software fallback, **false from `renderToBitmap`**, so
  covers and exports stay the artist's true greys — splits its raster half into
  `drawRasterLayers(canvas, forDisplay)`. And `onRasterPixelsChanged(rect)` (null = the whole
  page) fires after **every** raster mutation and **before** the redraw that presents it:
  the stroke bake, a `loadStrokes` or `addStrokes` bake, `loadPageRaster`, each
  `swapPageRaster` patch, every erase batch, `clear` and `clearForContentSwap`. It is the
  engine's own news, unlike `PaperListener.onRasterChanged`, which is deliberately silent
  for changes the host made itself. `rasterPageWidth`/`rasterPageHeight` come out of
  `ensureRaster` as the one definition of the page's size.
- **`DitherFlatten`** (Ratta, pure, 7 tests): the per-pixel flatten — white paper, graphite,
  the live alpha in the lead's colour, ink through `DARKEN` — and `Dither` over it, in **one
  function both halves call**, because two copies of this arithmetic would drift apart on a
  panel rather than in a test. Its last test is the mirror itself: for four leads, four page
  greys, three inks, seven alphas and sixteen positions, the live half's answer and the
  display half's answer (reading the graphite image the bake will have left, modelled as the
  `SRC_OVER` the flecks composite with) are the same black-and-white picture, pixel for
  pixel.
- **`RattaPaperView`'s two halves.** The live one keeps its flatten and sends
  `LEVEL_BLACK` / `LEVEL_WHITE` per pixel instead of a `RattaPanelTone` level. The display
  one is a page-sized `ALPHA_8` `ditherDisplay`, rebuilt over exactly the rects
  `onRasterPixelsChanged` names, in 256 K-pixel horizontal bands so a whole-page rebuild
  allocates a megabyte rather than the page's four (the ms is logged); `drawRasterLayers`
  draws it with a black paint **instead of** the two rasters while the panel is open on a
  raster page, and defers to the base everywhere else. It is **dropped rather than cleared**
  when the page goes, because the committed display list holds its own reference to it and
  blanking one in place would wipe the panel a frame before the next page lands — the same
  courtesy the base extends to the page images.
- **`RattaPanelTone` stays** with its test and a KDoc saying no live pixel goes through it
  any more. It is a measurement, and the only record of one; black and white are also the
  two greys it maps without argument, so nothing it says has been contradicted.

**Deviations from the brief, and why**

1. **The dither compares `grey/255 < (threshold + 0.5)/256`, not `grey < threshold`.** The
   matrix holds every value 0…255, so under the plain form a page of **pure black** comes out
   with sixteen white pixels in every 64 × 64 tile — visible speckle in a black pen's ink, and
   the one thing a dither must never do to an end. The integer form makes both ends exact and
   leaves a flat grey within half a percent of `grey/255` white.
2. **`onRasterPixelsChanged` takes a nullable rect** (null = the whole page), which the
   brief's own "a null/whole-page call" allows, rather than a `Rect` plus a second entry.
3. **The erase fires it per rubbed batch, not at the progress/finalize redraws.** The pixels
   move in `eraseRasterAlong`; the redraw is throttled and the hand is not, and a cadence
   that presents every fourth batch still has to present a page that is right about all four.
   Same rects, strictly earlier.
4. **A `pageMode` flip drops the dither but presents nothing.** The brief asks for a redraw;
   the base's setter is a content swap, whose whole point is that the pixels hold until the
   host loads the new page. A redraw there would blank the panel a frame early — the bug
   0.1.25's "dropped, not erased" rule exists to prevent. The **panel opening** does
   rebuild and present (`refreshDitherDisplay`), because that one changes how the page is
   shown rather than what it holds.
5. **`compositeIntoRaster` announces one rect for the batch** (the union of the marks'
   bounds), where the *host's* news is one per run of each mark. The host's rects pay for a
   before-image, where the diagonal matters; this one pays for a repaint of empty pixels.

**What only a device can answer:** whether the dithered page reads as the greys the artist
picked (and so whether `DITHER_GAMMA` needs bending); whether a dithered *window* under a
dithered *panel* is as invisible at pen-up as the arithmetic says; how a page of dots looks
on the panel's own waveform after a full refresh, next to Atelier's; whether the whole-page
rebuild stays under a page turn's budget on a Nomad and a Manta (it is logged); and what a
pen, a rubber and a lasso look like on a page shown this way.

**Still unwalked:** every number above is a starting value. The device gate at the head of
this phase is open.

**Outcome (2026-09-19).** Four walks. The direct path opened from inside the library on both
devices at first launch. The first walk found alpha-graded flecks trailing the nib (the 16-grey
waveform passes through black) and tilt widening a hairline — flecks went opaque, the pencil
stayed upright by decision. The second found the whole-stroke grain recompute (3.5 ms/event,
rising) — `GraphiteGrain.Sweep`, byte-identical, 6 ms per 1252-event stroke. The third found
shade-as-density wrong by eye ("13 looks like a bug"). The fourth, with the page image kept grey
and the **display** blue-noise dithered live and at pen-up, was the winner: every shade lands under
the nib and keeps its shape. Measured against Atelier on the Nomad: our on-screen tone equals the
swatch's grey within 2 % at every shade (`DITHER_GAMMA` stays 1.0); Atelier's HB ladder runs
lighter overall and darker in the mids relative to its black — that is its pencil, not its shade
map, and pencils are a later phase. Grain comparable: 1–1.5 px dots, ~1500 per 1000 px of stroke
at mid tones, both merging as shades darken. Test counts at the freeze: core 264 · ratta 45.
`probe-ebc/` stays in the tree as the measurement door and its README as the reference. Futures,
each a fresh decision: a pencil library (Atelier's 4H/2H/HB/2B/4B/6B/8B as the base), live rubbing
through the panel, the ink pen through the panel, the template dithered with the page (**partly
answered by Phase 46's sheet**, a display-only underlay flattened with the page on the panel;
the template itself still is not), the
provisional 50 px start replaced by a landing-free grain. 0.1.41 to mavenLocal by the user's hand;
merge on the user's word.

**Maintenance (2026-09-19) — the first walk inside NSE · Sketch, and the two things it
found — and a third the walk after it.** Publishes **0.1.42**, branch `ebc-maint`. One —
the page-turn cost — stands; one — an idle clean pass for the halo — was built, walked and
taken out again; and the walk that judged the first found a **pen-up** holding the main
thread for most of a second — which took two goes to put right, and is the third and
fourth sections below.

*The pencil first and the ink a moment later.* A page open cost **two** whole-page dither
rebuilds — the host loads graphite and ink as two back-to-back `loadPageRaster` calls, each
announcing the whole page and each presenting afterwards — and the engine logged **494–551
ms** for one of them on a Nomad, so a page turn was about a second with a frame in the
middle showing a page that had graphite and no ink. Two fixes, one for each half of that
sentence. **Coalesced:** a whole-page (`rect == null`) rebuild is now deferred to a posted
runnable and the second call folds into the first (`DitherCoalescer`, pure, 5 tests), and
`redrawCommitted` is **held back** while one is pending so the present happens once, after
the rebuild — the base's own load presents would otherwise show the page half-built, or,
after a content swap dropped the image, blank. Per-rect rebuilds stay synchronous: a stroke
bake, an erase batch and an undo patch each precede a present already on its way, and a rect
arriving while a whole page is pending is simply subsumed. **And made tight:**
`DitherFlatten.band` is the bulk form of `black` — the blue-noise row fetched once per row
(`BlueNoise64.row`) and turned into the compare's right-hand side there, the gamma curve a
256-entry table rather than a call, the flatten written out longhand so nothing is called per
pixel, a band with nothing on either layer filled in one go, and bare paper — most of most
pages — costing one test of two alpha bytes. A layer with no image at all is answered with a
flag instead of a page-sized zero-fill (`readRasterBand`), which is every pencil page's ink.
The whole-page pass writes the bitmap's **own rows** as bytes and lands them with a single
`copyPixelsFromBuffer`, where `setPixels` was handing Skia two and a half million `Int`s to
extract one alpha byte from each; a rect still goes through `setPixels`, because `ALPHA_8`
has no sub-rect byte entry and a stroke's bounds is not where the half-second was. The
kernel is pinned against `black` pixel for pixel over a synthetic band, over every banding,
and on an absent layer whose array is deliberately full of black. **On a desktop JVM the
whole 1404 × 1872 page flattens in 4.4 ms** (5.5 ms through the per-pixel `black`, 0.9 ms
when the page is empty) — which bounds the arithmetic and settles nothing about ART, because
*where* the Nomad's half-second went was never profiled. Four things around the loop were
doing avoidable work and all four are gone; the Nomad's own log line is what decides whether
the target of **under 100 ms** was met, and if it did not, the next levers are the bands in
parallel across the four cores and reading the page premultiplied.

*More ghosting than before, and the clean that was not the answer.* The live path drives
only the pixels that changed and the pen-up mirror finds them already right, so nothing ever
re-drives the ground around a mark, where the bake this path replaced re-drove all of it in
one post. On that reading an **idle clean** was built: a union of every rect the direct path
had posted, re-flattened from the page images 1.5 s after the last pen-up and driven through
a full waveform (mode 4, the 0…60 scale) by `EbcPanel.clean`. The artist walked it on the
Nomad and it was worse, not better — *"the area I had just drawn in shows a light grey
background after a quick flash — it made matters worse. The ghosting mostly occurs with the
eraser and page flips, not while drawing."* So it was aimed at the wrong mechanism, and it is
**removed entirely**: `EbcClean`, `EbcPanel.clean` and the view's idle timer are gone and
`close()` is 0.1.41's again. **The eraser and the page flip are where the ghosting actually
lives, and that is an open question for a later phase** — neither is the live pencil's
partial update, and nothing has been measured about either yet.

*A pen-up that held the main thread for most of a second.* The first walk of the
coalesced page turn inside NSE · Sketch put a temporary timer on `onTouchEvent` and on
the firmware transactions, and the pen-up of one direct pencil contact came back
**`slow touch ACTION_UP: before 0 ms, base 848 ms, after 0 ms (direct=true)`** on a Nomad,
with another at 411 ms — entirely inside the base's commit, where a whole-page dither
rebuild is 160–200 ms and a rubbed corridor's rect is about 6. Two things multiplied.
`compositeIntoRaster` announced **one union rect for the whole mark** (the maintenance
deviation 5 above, reasoned as "a repaint of empty pixels"), so a long or diagonal stroke
named a large fraction of the page; and `regenDither` sent every non-whole rect down the
`IntArray` + `setPixels` path, which is several times dearer per pixel than the whole-page
`copyPixelsFromBuffer` one — so a page-spanning stroke would have cost about two seconds,
which is the stall the artist first saw. **Both halves are fixed.** The core seam now
announces **per run** — the same rects `rasterDirtyAlong` already computes for the host,
0.1.33's answer arrived at a second time from the engine's side, so a mark costs its ink's
area on both seams or on neither (`strokeBounds` and its union go with it; `compositeIntoRaster`
takes the caller's rect list, which is what makes "the same rects" true by construction
rather than by two call sites agreeing). And the two landing paths are now **chosen between
rather than assigned**: `ditherBytes` is the page's own rows permanently and is always the
truth — every rebuild, whole page or rect, flattens into it before anything reaches the
bitmap — and a rect from `DITHER_WHOLE_COPY_FRACTION` (an eighth, a starting value)
of the page upward lands through the same one-memcpy `copyPixelsFromBuffer` the page uses,
because past that share the fixed copy beats the per-pixel expansion (`DitherCost`, pure,
8 tests). Below it, `setPixels` of just the rect, as before. The separate band byte scratch
is gone with it, and the image and its bytes are now allocated and dropped together
(`ensureDither` / `dropDither`) — an array left over from a previous page would otherwise
be landed whole onto a fresh bitmap the first time a large rect arrived. The per-rect log
line is raised to **20 ms** (a page turn is still always logged), and the temporary
`slow touch` / `slow firmware transact` timers **stay for one more walk** — they are
temporary by construction and come out when the measuring stops.

*A mark lands once.* The per-run fix above worked for **lines**: measured on the Nomad
after it, two corner-to-corner pencil strokes commit in **138–198 ms** at pen-up where one
had cost 848, and no rect rebuild reaches the 20 ms log line. It did nothing for a **large
pencil scribble filling the middle of the page**, which committed in **651 ms** — also with
no single rect slow enough to log. That shape is the other half of the same lesson. A
scribble is not one long run; it is up to sixty-four short ones (the core's
`RASTER_DIRTY_MAX_RECTS`), each of them small, each of them cheap — and each of them a
separate `setPixels`, which costs something **fixed per call** whatever the rect. Sixty-four
of those, none over a few milliseconds, is most of two thirds of a second, and every one of
them is under the threshold that would have said so. So the runs stop arriving one at a
time. `compositeIntoRaster` now calls a new `protected open fun
onRasterPixelsChanged(rects: List<Rect>)` — the batch, **one mark, one piece of news** —
whose default forwards each rect to the single-rect form, so no other engine sees a change
and the single-rect form stays exactly what the erase batches, the undo patches and the
loads use. `RattaPaperView` overrides the list form: it flattens **each run's rect** into
`ditherBytes`, so the per-pixel arithmetic still costs the ink's area and never the union's
(which is the whole of 0.1.33's rule and must not be traded away to buy this), and then
lands them **once** — one `copyPixelsFromBuffer` of the page when the union is
`DITHER_WHOLE_COPY_FRACTION` of it or more **or** the runs number more than
`DITHER_MAX_SETPIXELS_RECTS` (8, a starting value: one page copy is a few milliseconds and
eight `setPixels` are more), otherwise one `setPixels` per run as before. Through the
coalescer exactly as a single rect is — a pending whole-page rebuild subsumes the whole
batch, because it will cover every run in it. `DitherCost` gains the count rule beside the
area one (`preferWholeCopyForRuns`, pure, 7 new tests — including that a batch of one
answers exactly as the single-rect form does, which is what keeps the two from drifting),
and `regenDither` is split into the three pieces both paths now share: `flattenDither`,
`landDitherRect`, `landWholeDither`. The batch's log line at 20 ms names what a walk needs
to judge it by: `dither: N runs, union WxH in M ms (page copy|setPixels)`. The temporary
`slow touch` / `slow firmware transact` timers stay.

**Deviations from the brief, and why**

1. **`copyPixelsFromBuffer` is one call for the page, not one per band.** It copies the
   *whole* bitmap from the buffer's position, so there is no per-band form of it; the
   whole-page pass therefore fills the page's own rows — sized from `rowBytes`, not from the
   width, because an `ALPHA_8` row may be padded and the call copies the bitmap's bytes,
   padding and all — and lands them in one call at the end. A rect keeps `setPixels`.
   **Superseded by the per-run fix below**: every rebuild now fills those same page rows,
   and how the bytes land is a size decision rather than a whole-or-rect one.
2. **There is no JVM test of the per-run announcement.** `compositeIntoRaster` is private
   on a `View`, and `onRasterPixelsChanged` — `protected open`, so observable in principle
   — can only be reached by constructing one: the unit-test classpath is the `android.jar`
   stub whose every method throws, and Robolectric would be a new dependency. What is
   pinned instead is the arithmetic on either side of it: `RasterDirtyTest` already holds
   *a corner-to-corner hairline covers itself for a fraction of the page*, which is the
   whole saving, and `DitherCostTest` holds the landing rule. The wiring between them —
   that the seam passes the caller's rects rather than a union — is read, not asserted.
   The same is true of the **batch**: that `compositeIntoRaster` makes one call of the
   runs and that `RattaPaperView` overrides the list form rather than inheriting the
   forwarding default is read, not asserted; what is pinned is that the default forwards
   (by construction — it is a `for` over the single-rect form) and that
   `preferWholeCopyForRuns` agrees with `preferWholeCopy` on a batch of one.
3. **The count rule is a second named function, not a widened `preferWholeCopy`.** A batch
   asks a different question — *is this many, or is this large* — and the single-rect form
   is still used, unchanged, by the erase and undo paths. One function answering both with
   a defaulted argument would have made the erase path silently carry a run count of one,
   which is true but is not what it means.

**Still unwalked:** whether the page turn is now under a page turn's budget on a Nomad and a
Manta — the ms is still logged, and the target it is judged against is 100 ms — and whether
a pen-up is now invisible **for a scribble as well as for a line** (the line is measured:
138–198 ms), which is what the batch's log line at 20 ms and the kept `slow touch` timer are
there to answer.

**Maintenance closed (2026-09-19, the user's Nomad walk — "It all works great").** Measured on the
final build: page turns wait 12–15 ms for the pixel copy (encodes of 0.5–0.9 s run behind them —
the face change is Notesprout's, § sketch.md "Saves"); pen-up 100–190 ms for lines and ordinary
marks, a 39-run scribble's batch landing 129 ms by page copy; **one dense scribble's pen-up 1185 ms,
of which the dither was 129 — the rest is the bake of the grain itself plus the host's before-image
reads, a known cost for a later phase (an asynchronous bake).** The temporary `slow touch` /
`slow firmware transact` timers are removed. The eraser / page-flip ghosting remains the open
question (candidates: an automatic full refresh at page turn; the rubber through the panel).
`ebc-maint` merged to `main`; 0.1.42 published.

### Phase 29 — The raster page goes direct: rubber, pen, and the bake is the live layer (post-v0.1.0)
**Status:** 🔄 Built, unwalked (opened 2026-09-19; landed the same day) · **Publishes:** 0.1.43 · branch `direct-raster`.
Opened on the user's word after the 0.1.42 walk: *"I'd like to try to have the rubber go through
the panel the way pencil does. And we should consider the same for pen. For the sketch face, it
would be great to have all go through our own panel implementation."* And on the dense scribble's
1.2 s pen-up: *"Async bake would be lovely if we can do it"* — answered here by something better
than async: **the bake is the live layer.** SN-side this is a re-pin (maintenance), not an arc.

**Design**
- **`directRaster`** replaces `directPencil` as the gate: on a raster page with the panel open the
  daemon is full-screen-disabled for **every** tool, and no firmware overlay, `pendingBake` or clear
  ladder is ever involved on that page. Stroke-mode pages keep the firmware path untouched.
- **The rubber, direct.** `eraseRasterAlong` already rubs the graphite raster per batch and
  announces the rect; on the direct path each batch's rect is flattened + dithered and **posted to
  the panel** (the same `toneAndPost` road, no live layer), and the throttled compositor redraw is
  **not** used mid-sweep (`rasterEraseRedrawIntervalMs` → end-only on this path) — the panel shows
  the rub as it happens, and one `redrawCommitted()` at the end of the sweep is the mirror. The
  16 ms cadence stays for the needle fallback.
- **The pen, direct.** A `PEN`-style contact (the gel pen, black, uniform width) previews through a
  second page-sized alpha layer, `liveInk`: each event renders only the **new segment** (round
  caps, so overlapping joins are exact) with `StrokeRenderer`'s pen path into the batch scratch,
  merges it into `liveInk`, and posts the rect flattened as `drawCommittedContent` flattens —
  graphite (⊕ liveGraphite) over white, then ink (⊕ liveInk) through `DARKEN`. Other styles on a
  raster page (MARKER/FOUNTAIN/…, none offered by SN) may keep the needle for now, gated per style.
- **The bake is the live layer.** At pen-up the direct pencil composites `liveGraphite` (alpha ×
  the lead's colour) into the graphite raster with the **same integer SRC_OVER** `DitherFlatten`
  uses — no second `GraphiteGrain.of`, no second `drawPoints` — plus the end cap, which the prefix
  sweep never laid: `Sweep.finish(points)` returns the cap's flecks, laid into the live layer first
  so the composite carries them. The pen likewise composites `liveInk`. This makes the mirror
  exact by construction (the raster now holds exactly the pixels the panel showed) and removes the
  whole-stroke recompute that cost a dense scribble ~1 s. Pinned by test: for every stroke in the
  incremental harness, `Sweep` runs + `finish` == `of(points)`, and the integer composite of the
  mask equals the flecks drawn one by one within ±1/255 per channel (the tolerance is documented;
  the dither compare is what makes ±1 invisible except at a threshold boundary).
- **Host contract unchanged:** `onRasterWillChange` per run before pixels move, `onStrokeCommitted`,
  `onRasterChanged` after — the runs are still `RasterDirty.along`; the before-image reads stay
  where they are. Undo/redo, `swapPageRaster`, `loadPageRaster` untouched.
- Demo: the raster page's status head or log says `direct: pencil+pen+rubber`. `docs/api.md`
  (Ratta section), `CLAUDE.md` (the Phase 28 bullets amended: every raster tool is direct; the bake
  is the live layer) in the same commit.

**Gate:** `./gradlew test` green; `:demo:assembleDebug`; the user's Nomad walk through SN's sketch
face after the re-pin: rubber live under the nib, gel pen live, pencil pen-up on a dense scribble
under ~300 ms, over-ink rubs unchanged (ink never erases), undo/redo, page turns; 0.1.43 published.

**Landed** (2026-09-19, branch `direct-raster`, unwalked — the device gate above is open).

- **`GraphiteGrain.Sweep.finish(points)`** (pure, 3 new tests + every existing chunking case
  run twice): the stations the last `extend` did not reach, then the **end cap** a prefix can
  never lay, and the sweep is spent. `advance(prefix = false)` is what it calls, because a
  finished stroke has nothing left for the decidability gate to protect — so a mark that
  previewed nothing at all (shorter than the landing window) still commits in full, and a
  stroke too short to reach a station commits as its **tap**, which is what `of` says. Pinned
  in `GraphiteGrainIncrementalTest` the way the brief asked: for all six strokes and every
  chunking, `extend…` + `finish` == `of(points, width, seed)` element for element.
  `GraphiteGrainPinTest` never moved.
- **Core seams, all `protected`, nothing public.** `bakeCapturedStroke(stroke, dirty)` —
  false by default, and when true the base skips `compositeIntoRaster` and announces the
  caller's runs itself, with `bakeAfterCommit`, `onStrokeCommitted` and both listener halves
  in exactly the order and with exactly the rects they had. `onRasterErasedBatch(rect)` fires
  in `eraseRasterAlong` the moment a batch's pixels land, before the listener's
  `onRasterChanged`. `rasterForWrite(layer)` is `rasterFor`'s writable twin (it allocates —
  a direct bake may be a page's first mark), `drawPenInk` is `drawPencilGrain`'s, and
  `rasterEraseRedrawEndOnly` exposes the sentinel a subclass in another module could not
  reach (the companion is private).
- **`DitherFlatten` has one flatten now, and it owns the bake.** `luma(graphite, ink)` is it;
  the live form composites each live layer into its page pixel with `srcOver` and then asks
  it. `srcOver` — the unpremultiplied integer `SRC_OVER` that was the *test's* model of the
  bake in 0.1.41 — is production code, and `RattaPaperView.compositeLiveInto` is the only
  caller besides the flatten. Tests: the pen's mirror beside the pencil's, the two halves
  equal **before** the dither (which is the wiring, not a coincidence), `srcOver` against a
  floating-point `SRC_OVER`, and a live layer on one side never touching the other.
- **The end of a mark reaches the panel at pen-up, from the live layer.** The cap (and the
  pen's last stretch, which arrives with the lift itself) is the one part of a mark the panel
  has never seen, so it is flattened and posted before the composite rather than left to the
  compositor's own rewrite of the window a beat later.
- **`RattaPaperView`**: `directRaster` (panel ∧ raster) replaces `directPencil` everywhere the
  daemon is pushed; `directStyle` gates which contacts get a live layer; `liveGraphite` +
  `liveInk` with `contactLayer` / `contactPenColor` / `laidInkPoints` beside the pencil's
  latches; `extendLiveInk` draws the new segment through `drawPenInk`; `toneAndPost` flattens
  **both** live layers and is told nothing about which is in use; `bakeCapturedStroke`
  finishes the sweep or lays the ink tail and composites over the runs; `onRasterErasedBatch`
  posts the rubbed corridor; `contactRubbing` skips the overlay machinery at both ends of an
  erase contact; `rearmForPageMode` re-pushes the whole tool on a mode flip (a pen re-arm
  would have left the daemon's eraser armed on a page we paint).
- Demo: the Ratta capability note names both log lines; the engine logs
  `direct: pencil+pen+rubber` when a raster page opens on a direct panel (and when the panel
  opens under one). `docs/api.md` (the Ratta paragraph, the eraser cadence) and `CLAUDE.md`
  (the Phase 28 bullets amended, a new standing rule for the bake) in the same commit.
- Test counts: core **268**, ratta **73**. `./gradlew test` green, `:demo:assembleDebug` green.

**A loaded page is presented through the panel first** (2026-09-19, same branch, unwalked,
behind `PRESENT_LOADED_PAGE_VIA_PANEL`). The user's finding after the 0.1.43 build: the rubber
and the pen direct are *"solid, much better"*, and what ghosts now is the **page flip** — on the
sketch face, hardly ever on the notebook face. Fable's hypothesis is the HWC's per-frame waveform
choice (`getBestDisplayMode` in `libeinkutils`): a dithered raster page is pure black and white
with no grey in it, which is the content that reads as "two-level", and two-level is the waveform
that ghosts; the notebook face's anti-aliased greys ask for the clean sixteen-level one. So the
whole-page rebuild (`ditherRebuild`, the coalesced one a load or a content swap schedules) now
converts the freshly rebuilt `ditherBytes` to the panel's two levels over the **view** rect and
`panel.post`s it — the same `MODE_GREY16` every fleck goes out on — **before** `redrawCommitted()`
presents the frame, so the compositor's own post a beat later finds identical pixels and drives
nothing. No flatten is repeated (the bytes are the page's truth and were just written), the levels
go in a page-sized scratch grown once, and where a page is smaller than the glass the levels are
white. Whole-page rebuilds only — a mark's or a rub's rect has already posted itself under the
nib — and never while a direct or rubbing contact is down, where the frame already on its way is
the thing that must not be got behind. One log line, `panel: page presented WxH in N ms`. A full
framework refresh at every turn cured the same ghosting and the user rolled it back (*"a bit
much"*); whether this is the quiet form of that cure is the walk's to say, and the constant is
there to take it back out in one line.

**Deviations from the brief, and why**

1. **The mirror is exact because the live half *calls* the bake's composite — not because two
   formulas agree.** The brief asked for a test that the live formula on (raster, mask) equals
   the display formula on (raster ⊕ mask) exactly. Written, it failed: an unpremultiplied
   integer composite rounds twice on the baked side and once on the live side, and the two
   lumas differed by one at a dither threshold (`pen #808080` over `0x90404040` at alpha 37 →
   144 live, 143 baked). Both roads were honest and neither is *the* answer, so there is now
   one road: `DitherFlatten.luma(graphite, liveA, colorA, ink, liveB, colorB)` composites with
   `srcOver` and asks the two-argument flatten. Exactness is then a property of the wiring,
   and that is what the test pins.
2. **The `±1/255` composite pin is against a floating-point `SRC_OVER`, measured
   premultiplied — not against a `Canvas`.** A `Canvas` cannot be driven here: an Android
   module's unit tests compile against the `android.jar` stub whose every method throws, and
   Robolectric is a dependency this repo does not have (the wall `PencilRenderHarness`
   already documents). And the bound has to be stated premultiplied, because the
   unpremultiplied channel of a nearly-transparent pixel is divided by an alpha that has
   itself been rounded to a byte — it can sit 2–3 parts in 255 off while contributing a
   fraction of one part to anything that ever reads it. Whether Skia rounds the same way in
   premultiplied pixels stays a device question, exactly as it was when this was the test's
   own model.
3. **A pixel is taken out of the live mask as it is composited.** A mark's runs deliberately
   overlap — the closing point of one is the first point of the next — so `for (r in dirty)
   composite` would have baked the overlap **twice**, darker than the panel ever showed it.
   Zeroing as it lands is also the clearing `clearLivePreview` was about to do.
4. **`onRasterErasedBatch` is gated on the page (`directRaster`), not on `contactRubbing`.**
   The cadence is end-only for the whole page, so a rub that arrived by some other gesture — a
   lasso eraser, a scribble — would not be seen until the gesture finished. The latch still
   decides the other half (which overlay machinery to skip at the ends of an erase contact),
   which is what the brief named it for.
5. **A style this path cannot preview gets no preview, rather than keeping the needle.** The
   brief allows "gated per style", but the daemon is disabled for the whole page by decision,
   so there is no needle left to keep: `MARKER` / `FOUNTAIN` / `DASH` / `CROSS` commit exactly
   as before and appear at pen-up. None is offered by SN. Drawing them incrementally *would*
   have been possible and would have changed what the mark is (a marker's single coverage
   pass, a dash's whole-path pattern), which is the Phase 11 mistake.
6. **`pageMode`'s re-push is the whole tool, not `rearmPenIfLive`.** 0.1.41 could re-arm just
   the pen because only the pencil was direct; now a page flipped to raster with the rubber
   armed would leave the daemon's own eraser wiping the panel we are about to paint.
7. **A lasso outline on a direct raster page now has no live trail**, which follows from
   "full-screen disable for every tool" rather than from a choice made here, and is written
   down because it is the one thing 0.1.43 takes away. The daemon drew that dashed trail and
   is off; the base draws none while the firmware is present (`rendersLiveTrail = !firmware`).
   The selection box still appears at pen-up, and nothing that ships uses the lasso on a
   raster page — the demo's has none, SN's sketch face is one tool. Giving it back means
   deciding whether overlay chrome may sit over pixels the app owns, which is a user
   decision, not a fix.
8. **No JVM test of the wiring**, for the reason Phase 28's maintenance already recorded:
   `commitCapturedStroke`, `bakeCapturedStroke` and `onRasterErasedBatch` live on a `View`.
   What is pinned is the arithmetic either side of them.

**What only a device can answer:** whether the gel pen's segment-at-a-time preview reads as
one line under the nib (the joins are exact in geometry; the anti-aliased seam where two
round caps meet is a device question); whether the rubber through the panel feels better than
the 16 ms redraw it replaces, and what it does to the eraser ghosting that is still the open
question from 0.1.42; whether the pen-up of a dense scribble is now under the ~300 ms the gate
asks for; whether a `SRC_OVER` composited in integers is indistinguishable from the `Canvas`
bake beside it on the same page; and every question of feel.

**Phase 29 closed (2026-09-19, the user's Nomad walk):** *"The pen and eraser work seem solid. And
much better this way!"* Page-flip ghosting: a full framework refresh at every turn
(`EinkManager.screenRefresh(_, 1)`, Notesprout-side) cleared it but was rolled back — *"a bit much;
I can always manually refresh"*; presenting a loaded page through the panel in mode 7 first
(`PRESENT_LOADED_PAGE_VIA_PANEL`) made **no difference** and is off. The user's own observation
settles the mechanism: solid pen strokes clear fine, dense pencil scribbles ghost worst, plain
pencil lines less — the ghost is the fine dot field itself (thousands of isolated single-pixel
transitions), not the waveform choice. Accepted as is; one future thread if ever wanted: a coarser
dither (fewer, larger dots at the same tone). `direct-raster` merged to `main`; 0.1.43 published.

### Phase 30 — Ink over graphite (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.44 · branch `ink-over`.
Opened on the user's word during Notesprout's arc 46 "Palette" walk: *"The white pen should be able
to write over the pencil. It correctly writes over the darker pen. In the real world, a white gel
pen can write over anything."* — and the decision, asked plainly: **ink sits on top of graphite
everywhere; pencil over an ink line is hidden by the ink.**

**Design**
- **The flatten is `SRC_OVER`, ink over graphite** — one operator change at the three sites that
  are the one flatten: `CanvasPaperView.drawRasterLayers` (a `null` paint; `flattenPaint` and its
  `DARKEN` xfermode are gone), `DitherFlatten.luma(graphite, ink)` (ink blended over the
  graphite-over-white result rather than `min`'d against it) and the `band` kernel (the same
  arithmetic written out). The live half is untouched: it still composites the live layer into its
  own image with `srcOver` and asks the one `luma`, so live and baked still dither identically.
- **Why `DARKEN` had to go:** it is `min` per channel, so a white or pale ink could never show over
  darker graphite — the one thing the user asked for. `SRC_OVER` is the physical order the two
  rasters were built to model (0.1.39: *ink is more permanent than pencil*): gel ink sits on the
  sheet over graphite; graphite laid over dry ink mostly slides off.
- **What moves and what does not:** on white paper with **black** ink the two operators are
  pixel-identical, so every page drawn so far with the black gel pen renders exactly as before.
  A page with pencil hatched *over* a black pen line now shows the line clean where the two cross
  (the graphite is under it). A grey or white pen now covers pencil.
- Prose everywhere `DARKEN` was named (`PaperView`, `RasterLayer`, `CanvasPaperView`,
  `RattaPaperView`, `RattaPanelTone`, `docs/api.md`, `docs/host-responsibilities.md`) says the
  new order and why. `DitherFlattenTest`'s darken test becomes the over test (a white pen covers a
  black pencil; half-transparent ink blends over graphite, not over white).
- No API change; SN re-pins 0.1.44 and flips the same operator in its own two flatten copies
  (`SketchRaster`, `SketchCover`).

### Phase 31 — Baked ink shows its true tone (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.45 · branch `ink-true`.
Opened on the user's word during the arc 46 walk: *"I understand that we are dithering the pen to
get the tone to work … But I see that the panel is capable of showing the true tone without
dithering. So, if the dithering is just so the stroke keeps with the nib, can we have it rebake
with the true tone of the pen? I'm only asking about the pen tool … not pencil."*

**Design**
- **One display rule, per pixel** — `DitherFlatten.coverage` (black coverage 0…255): a pixel the
  **ink image** covers with **no live ink** on it answers `255 − luma` (its true tone); every
  other pixel — bare graphite, and live ink under the nib — answers `255` or `0` through the
  dither, exactly as `black` does. The band kernel writes the same bytes. So the panel under the
  nib, the pen-up re-present and the window's frame all still come from one function.
- **Live ink stays a dither**, deliberately: the panel's waveform reaches a grey only through
  black, so a grey painted live trails the nib (Phase 28's second walk). At pen-up
  `bakeCapturedStroke` composites the live alpha into the ink image (which zeroes the mask) and
  then **posts each run again** through `toneAndPost`; with the mask gone the rule answers tone,
  and the line lands solid. The window's `regenDitherRuns` for the same rects agrees.
- **The display byte is now a coverage, not a bit.** The `ALPHA_8` display bitmap is drawn in
  black, so its byte already *is* "how black"; `landDitherRect` writes the byte as the alpha,
  `presentPageViaPanel` maps it through `LEVEL_OF_COVERAGE` (the compositor's grey → level table,
  `RattaPanelTone`, back on the path for exactly this), and `DITHER_INK` is gone.
- **Graphite is never shown in tone** — a pencil's grain is dots already, and a fleck's alpha
  through the tone table would be a smear where the dither is grain. The two halves of a page
  now look different on purpose, which is what Atelier does and what the user asked for.
- `DitherFlattenTest`: the band-kernel mirror is pinned against `coverage`; a new test pins tone
  for baked ink, dither for live ink and bare graphite, the blend at an anti-aliased ink edge.

**What only a device can answer:** what the pen-up re-present looks like — a dithered run going
to solid grey means its white dots pass through black on the way; whether a partly-opaque ink
edge over dithered graphite reads clean; and whether a grey pen line's pen-up feels late.

### Phase 32 — Ink settles, not at pen-up (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.46 · branch `ink-true` (on Phase 31).
The user's word after the Phase 31 walk: *"That looks okayish … Instead of on pen up, perhaps when
the tool is changed, or when flipping pages, or anything other than drawing. Let's try that …
anything other than drawing will rebake with the correct tone."*

**Design**
- The pen-up bake no longer re-presents; the mark stays on the glass as the dither it was drawn
  as. Its runs go into `pendingInk`, and `DitherFlatten.coverage` / `band` take a `toneInk`
  flag: false inside a waiting run (dither), true elsewhere (settled ink in tone).
- **`settleInkTone()`** re-renders the waiting runs in tone (window via `regenDitherRuns`, panel
  via `toneAndPost` when no contact is down) and forgets them. It is called from **every
  non-drawing event the engine sees**: the `tool` / `penColor` / `penWidth` / `penStyle` setters
  (a tool pick, a shade pick), and every `onRasterPixelsChanged` that is not the ink bake's own
  announce (`inkJustBaked` marks that one) — a rub's batches, an undo/redo swap, a page load
  (which clears the list, the whole page being rebuilt in tone anyway).
- What the engine cannot see — a chrome flip, a finger gesture with no raster change — does not
  settle; the host would need a door for that, which nobody has asked for.

### Phase 33 — The host's settle door (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.47 · branch `ink-true`.
The user's walk of Phase 32: *"when I tap the pen tool to change shades, it doesn't immediately
do the rebake. But once I select another shade, it does … if part of the pen stroke is under the
palette overlay, it paints that area over the overlay with the overlay still showing … If the
rebake happened before the overlay pops up, that probably wouldn't happen?"* Two causes: the
re-tap changes no engine property, and a settle posts straight to the panel, which knows nothing
of a bar floating over the page.
- **`PaperView.settleDisplay()`** — a defaulted no-op on the interface; Ratta settles the waiting
  ink through the window **and** the panel. The host calls it before its chrome opens (SN's sketch
  face: before the shade panel shows, before a chrome flip).
- **Setter-triggered settles are window-only** (`settleInkTone(panel = false)`): the tap that set
  the property is a button's, and that button's chrome may be over the page; the compositor
  carries the frame to the panel a beat later. Raster-change settles (a rub, an undo) and the host
  door still post to the panel directly.

### Phase 34 — The pencil settles in tone too (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.48 · branch `ink-true`.
The user's word after the Phase 33 walk: *"That works. Let's try to do something similar for
pencil. The grain looks good. But if it is just black being dithered, perhaps it will look more
natural with real tones with the grain?"*
- `DitherFlatten.coverage` / `band`: the `toneInk` flag becomes **`settled`**, and a settled pixel
  **either** image covers, with no live layer on it, answers `255 − luma` — a fleck at its own
  alpha in the lead's tone. The graphite bake's runs go into the same `pendingRuns` the ink's do
  (`markJustBaked`), and settle at the same events. A loaded page is shown settled, so the dots
  now appear only under the nib and between pen-up and the next non-drawing event.
- Phase 28's decision 7 ("the display is dithered") is amended by this: the dither is the
  **live** picture, the tone the settled one. Whether a pale lead's low-alpha grain survives the
  compositor's 16-level table (no level 9) is the walk's question.

**Phase 34 maintenance (0.1.49, 2026-09-19):** the rubber's per-batch post ran before the batch's
own announce settled what was waiting, so the first corridor across an unsettled stroke posted
dithered. `onRasterErasedBatch` now settles (window only, the hand being down) before it posts, so
a rub is always shown in tone. The user's question: *"Does the eraser work with this too … I just
want to be sure it isn't dithering if it doesn't need to."*

### Phase 35 — The pause settle (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-19, the user's Nomad walks — "This looks amazing … Let's freeze this") · **Publishes:** 0.1.50 · branch `ink-true`.
The user's word: *"I'd like to consider a timed rebake … a pause in drawing for like 2–3 seconds
… while active drawing, nothing gets rebaked, but a pause can give the screen an opportunity to
show the real raster without the tool change."*
- `armPauseSettle()` at every direct bake posts `settleOnPause` at `SETTLE_IDLE_MS` = **2500 ms**;
  any new contact (a pen kind's `beginLivePreview`, a rub's start) disarms it, so active drawing
  never settles; a settle from any other cause disarms it too (nothing left to settle). When it
  fires under an active pen (hover counts) it waits `SETTLE_RETRY_MS` = 500 ms and asks again —
  a frame never lands under a hand about to draw. It settles through window **and** panel: no
  chrome opens without `settleDisplay()` first, so nothing is over the page.
- **Page flips were already covered** (asked the same day): a load is `onRasterPixelsChanged(null)`,
  which clears the waiting runs and rebuilds the whole page `settled`, so a page turned to is
  shown in tone from its first frame.

### Phase 36 — The flank: the Supernote pencil leans again (post-v0.1.0)
**Status:** ✅ Complete + frozen (2026-09-20, the user's Nomad + Manta walks — "This feels good. Let's freeze the arc.") · **Publishes:** 0.1.51 · branch `side-lead` (merged to `main` 2026-09-20, deleted) ·
Opened by the user's decision for NSE · Sketch's arc 47 "Side" (Notesprout
`extensions/sketch/SIDE_PLAN.md`), off the back of the `probe-tilt` walk of the same day.

**Why.** Phase 22 took the lean out of the Supernote pencil because a hairline drawn at an
ordinary writing angle baked 10–15× wider than it previewed, and Phase 28 decision 5 wrote
that down as a policy — *"the Supernote pencil stays upright"*. Both were right about what
the artist saw. **Neither was right about why**, and the difference matters, because a policy
adopted to paper over a units bug outlives the bug and takes a whole feature with it.

**What the probe measured** (the user's hand, Nomad and Manta, 2026-09-19; `probe-tilt`
writes one CSV row a sample across five grips). Per grip, median polar lean from vertical:

| grip | Nomad | Manta |
|---|---|---|
| upright | 10° (p95 17°) | 7° (p95 10°) |
| writing | 39° (p95 43°) | 29° (p95 40°) |
| shading | 56° (min 54°) | 61° (min 55°) |
| flat | 54° (min 50°) | 61° (min 56°) |
| physical ceiling | 62° | 72° |

Two findings came out of it, and only one of them was the one being looked for.

**The HAL does not follow Android's axis contract.** `AXIS_TILT` carries signed **tilt-X in
degrees** and `AXIS_ORIENTATION` signed **tilt-Y in degrees** — both live, both in the
*panel's* frame. The polar lean is their hypotenuse, exactly as the NoteAir5C measurement
found on BOOX (Phase 11). `CanvasPaperView` read `AXIS_TILT` as radians, per the platform's
own documentation, so a raw `30` meant **1719°** and ran off the end of every curve in
`GraphiteGrain`. It hid for a year because the Nomad's sign happens to be negative, which
clamps to upright and looks perfect; the Manta's is positive, which saturates — **and that
saturation is the 10–15× bloom of 2026-09-17.** A units bug and a design decision are not
the same shape of thing, and one was taken for the other.

**And direction is there too, if the panel's turn is undone.** The lean azimuth is
`atan2(tiltY, tiltX)` in panel space. The same right-handed shading grip reads ≈42° on the
Manta, whose panel *is* the screen, and ≈137° on the Nomad, whose panel is a quarter turn
away; mapping `(x, y) → (y, −x)` brings 137° to ≈47° and makes the two one grip. That is the
*same* vector map the pixel rule applies, not its inverse — which is worth stating plainly
rather than deriving, because composing the inverse turns the other way and the only thing
that settles it is two devices agreeing (`EbcGeometry.screenAzimuth`, pinned by test).

**The user's decisions (locked).**
1. **Threshold response in polar lean:** tip only to **45°**, smoothstep bloom 45°→**54°**,
   full flank from 54°. Below 45° the mark is *exactly* today's upright mark — no widening
   at all. The two bands the probe found touch (writing p95 43°, shading min 54°), so the
   threshold is the gap itself rather than a fitted midpoint.
2. **Full-flank extent 20× the lead width** (4 px lead → 80 px), one named constant, the
   walk's knob.
3. **The flank pales as it widens** — `TILT_LIGHTEN`'s idea, retuned, so a fully-over lead
   reads grey however hard it is pressed.
4. **Asymmetric, physically.** The contact strip runs from the tip *along the azimuth
   towards the barrel*: a one-sided extension, densest at the tip and trailing off toward
   the barrel, never a symmetric widening across the travel normal. So a stroke dragged
   along its own azimuth stays thin and one dragged across it lays a broad band — **that is
   the real pencil and it is wanted**.
5. Pressure keeps its current role (darkness/coverage) on the flank too.
6. The needle fallback (panel closed) keeps `bakeTilt` = 0; the direct panel path passes
   tilt **and** azimuth through, live and baked from the same `Sweep`.

**This amends Phase 28 decision 5** — "the Supernote pencil stays upright" — to: upright for
every ordinary grip, flank only past a side threshold the hand can reach only deliberately.

**What landed**
- **`StrokePoint.azimuth`** (radians, screen space, last field, defaulted `0f`), and two
  `protected open` capture seams on `CanvasPaperView` — `sampleTilt(rawTilt, rawOrientation)`
  and `sampleAzimuth(…)` — whose defaults are today's behaviour exactly, so only Supernote
  moves. Decoding a HAL's axes is the **engine's** business; the base must not invent a
  direction it cannot place (Phase 11's rule, one level up).
- **`GraphiteGrain.Lead`** — `ROUND` (every caller before this phase; the disc that grows on
  `TILT_GAIN`'s curve) and `FLANK`. The contact is a **capsule** from the tip to
  `FLANK_EXTENT × width` along the smoothed azimuth, projected onto the travel normal, so
  the direction-dependence falls out of the geometry instead of being written down and a
  station still lays one cross-section. `ROUND` is **byte-identical**: `GraphiteGrainPinTest`
  passes untouched, which is exactly what it was written for.
- **The azimuth is smoothed causally over `TILT_SMOOTH_PX` and averaged as a unit vector**,
  seeded from the first window like the lean. Never as an angle: a lean pointing up the
  screen delivers `+179°` and `−179°` sample to sample, whose mean is the opposite
  direction, and the flank would lay itself on the wrong side of the nib. Pinned by a
  wrapping-azimuth case in both the prefix and incremental suites.
- **The paleness follows the band, not the lean** — found by rendering. `TILT_LIGHTEN`'s
  mark broadened in every direction, so lean and broadening were one fact; a flank's are
  not, and lightening by the lean alone made a deliberate 60° line drawn *along* its own
  lean ten times fainter than the same line drawn upright. It now rides
  `flankBloom(coverTilt) × |azimuth · travel-normal|`: zero down the lean, one across a
  full sweep.
- **`FLANK_LIGHTEN` = 0.38 and `FLANK_TAIL_BARE` = 0.30, and 0.45 could not be carried over,
  (0.38 → **0.61** at the first walk — see below; the reasoning is the same one, applied a
  second time)
  because `catches` is an S.** Coverage maps to the fraction of peaks that catch through a
  curve centred near 0.5, and the round lead has always worked at the *top* of it — a
  pressed hairline asks for 0.76 and catches 96 %. The flank works down the curve, where the
  same proportional cut costs several times the ink: the first attempt (0.62, and a 0.55
  tail) asked for 0.21, caught **one site in a hundred**, and rendered *fainter than the
  upright hairline it was supposed to be a broad version of* — and the tail had quietly
  become a truncation, the measured extent coming back at two thirds of the lead's reach.
  **A multiplier is only proportional in the part of the curve you fitted it in.**
- **Ratta:** `bakeTilt` relaxes on the direct panel path (the same rule that relaxed
  `bakePressure` at 0.1.41 — with the panel open the preview *is* the grain, so there is
  nothing left the preview cannot show) and stays 0 for the needle; `sampleTilt` /
  `sampleAzimuth` overridden; all three `GraphiteGrain` entries on the direct path pass
  `Lead.FLANK`. Arming it unconditionally is safe **because** decision 1 makes the flank
  identical to the round lead below the threshold, so a needle-previewed page gets precisely
  the mark it got before and "which model is this page drawn with" never has two answers.
- **`EbcPanel.isRotated`** exposed, because the stylus's axes live in the panel's frame too.

**Offline, at 1× (`FlankRenderHarness`, `$GPAPER_RENDER_DIR`), 4 px lead, press 0.65 — the
first build, i.e. the one the hand looked at:**

| cell | extent | × lead | ink /px | fill |
|---|---|---|---|---|
| a · upright 8° | 6.0 px | 1.5 | 3.69 | 0.61 |
| b · writing 40° | 6.0 px | 1.5 | 3.64 | 0.61 |
| c · mid-bloom 50° | 49.0 px | 12.3 | 21.13 | 0.43 |
| d · shading 60°, **across** the lean | 79.0 px | 19.8 | 17.59 | 0.22 |
| e · shading 60°, **along** the lean | 6.0 px | 1.5 | 3.65 | 0.61 |
| f · 60° across, pressed hard (1.0) | 82.0 px | 20.5 | 46.85 | 0.57 |
| g · 60° across, barely pressed (0.3) | 77.0 px | 19.3 | 2.10 | 0.03 |

**b is pixel-identical to a and the harness asserts it**, which is decision 1 made
falsifiable. d's band sits entirely below the nib (y 39…117, nib at 40): one-sided, as
decided. f is grey at 0.57 fill rather than a slab. **g is the open question for the walk** —
a light shading pass is very faint indeed, which is the S-curve again seen from the other
end, and whether that is "a light touch" or "broken" is the hand's call.

**Cost (`GraphiteGrainCostTest`, JVM, 2000-event stroke, 4 px lead):** flank **14.69 ms**
(0.0073 ms/event, 37 152 flecks) against the round lead's 6.48 ms on the same stroke —
2.3× for a cross-section a hundred lanes wide instead of six, and well inside the cadence
Phase 28's 6 ms / 1252 events set. Doubling the stroke costs 1.99×, so the sweep is still
linear and no re-derivation has crept back in.

#### First walk (the user, Nomad and Manta, 2026-09-19)

**The finding.** *"The dabs/flecks seem too blotchy. It seems like the grain got bigger
instead of just being wider overall. Almost like each particle just got bigger/wider instead
of the spread of the stroke with the grains being the initial sizes they are without the
tilt."*

**The cause — and it is not the one the words describe.** No fleck had changed size:
`fleckPx(level, width)` is a function of the lead and the darkness index, both untouched by
the lean, and the flank and the hairline lay the identical fleck. What had changed is **where
on `catches`'s curve the lead works**, and the sheet's say is not a constant across it.

A site catches when `U·(1−w) + (1−tooth)·w < cover` — `U` its own toss, `tooth` a field
correlated over `TOOTH_CELL_PX` (3.5 px) and three times that (10.5 px), `w = TOOTH_WEIGHT`
0.55. At the round lead's coverage — a pressed hairline asks **0.76** — the tooth only ever
moves a site's odds between about 0.8 and 1: nearly everything fills, the field is overruled,
and *the grit the artist approved is in fact the per-site toss*. At the flank's **0.3–0.4**
the same field moves those odds between 0 and about 0.5, so it stops shading the mark and
starts **deciding** it, in whole cells — and a cell decided whole is a blotch about the size
the hand reported. `skate` does the same along the other axis: 0.16 of coverage stolen is a
few percent of a hairline's sites and a fifth of a band's, so its 26 × 5 px runs turn from a
hint of streak into visible bars. **The blotches are the paper's own texture, arriving at a
coverage where it is no longer a texture but a stencil.**

Measured, not argued: `FlankRenderHarness` now reports a **clump** figure — the tiled standard
deviation of the band's darkness over the deviation independent pixels would give, so 1 is an
even spray and larger is patchy. The rejected build's shading band scored **2.89**; the
hairline it is meant to be a broad version of scores **1.10**.

**The grid** (`FlankRenderHarness`, the second test, skipped unless `GPAPER_RENDER_DIR` is
set). Twelve variants of cell d — rows: flank tooth weight 0.55 / 0.35 / 0.20 / 0; columns:
the patch octave on, off, and off with `skate` silenced too — **each one fitting its own
`FLANK_LIGHTEN` back to the first build's 17.6 ink/px before it is looked at**. That matching
is the method, not a nicety: a smoother `catches` fills more sites at the same coverage (the
untouched band ran 17.6 → 40.6 ink/px across the grid) and a sparser mark looks blotchier
whatever its correlation is, so an unmatched grid compares tones while pretending to compare
textures.

| tooth weight | fitted lighten | clump, patch on | patch off | patch + skate off |
|---|---|---|---|---|
| 0.55 (as built) | 0.38 | **2.89** | 2.62 | 2.61 |
| 0.35 | 0.50 | 2.32 | 2.21 | 2.21 |
| **0.20 (chosen)** | **0.61** | **1.84** | 1.88 | 1.86 |
| 0.00 | 0.75 | 1.54 | 1.54 | 1.53 |

**The weight does all of it, and it is one number rather than four.** Across the row the patch
octave and the skate are worth about 0.02 of clump each — inside the measurement — because a
weight of 0.20 has already flattened the field's whole influence. So they keep the sheet's own
values, which is the better answer as well as the smaller one: **the tooth is a property of
the paper, and two leads that disagreed about its octaves would be two leads drawing on
different sheets** — a crossing would stop sharing its hollows. By eye, 0.35 still mottles
visibly, 0 reads as television static, and 0.20 is even with a fibre still in it. (0.25 and
0.15 were rendered too, at 1.98 and 1.72; 0.25 still patches.)

**Chosen:** `FLANK_TOOTH_WEIGHT` **0.20**, blended in on the **spread** — the same quantity
`FLANK_LIGHTEN` rides, exactly 0 for every ordinary grip — with `TOOTH_FINE`, `TOOTH_COARSE`
and `SKATE_DEPTH` unchanged. `FLANK_LIGHTEN` **0.38 → 0.61**, re-fitted against the rendered
band because the untouched band came back at 33.6 ink/px. **The round lead is byte-identical**:
`GraphiteGrainPinTest` and the flank's own sub-threshold identity test pass untouched, which
is what the blend-on-spread is for.

**Offline, after (same harness, same seeds):**

| cell | before | after |
|---|---|---|
| a · upright 8° | 3.69 ink/px · fill 0.61 · clump 1.10 | *identical* |
| b · writing 40° | *= a* | *= a* |
| c · mid-bloom 50° | 21.13 · 0.43 · 2.68 | 19.12 · 0.38 · **2.29** |
| **d · shading 60° across** | **17.59** · 0.22 · **2.89** | **17.33** · 0.21 · **1.85** |
| e · shading 60° along | 3.65 · 0.61 · 1.32 | *unchanged* |
| f · 60° across, pressed hard | 46.85 · 0.57 · 3.01 | 37.36 · 0.45 · **1.85** |
| g · 60° across, barely pressed | 2.10 · 0.03 · 2.47 | **3.68** · 0.05 · **1.84** |

d lands **1.5 % under** the tone the hand has already seen, which was the constraint.

**Two consequences that are not free, stated rather than buried.** The single compensation was
fitted at d's coverage and the curve is flatter than it was, so the flank's **pressure range
compresses**: f drops a fifth and g rises three quarters, f/g going from 22× to 10×. Both ends
move *towards* the decisions — decision 3 wants a fully-over lead grey however hard it is
pressed, and f at fill 0.45 is greyer than f at 0.57 — and **the g that Phase 36 flagged as
"the open question for the walk" is no longer nearly invisible**, which is the S-curve
answering from the other end. Whether the narrower range is right is the hand's call, and
`FLANK_LIGHTEN` is the knob. The other consequence is bookkeeping:
`GraphiteGrainFlankTest`'s "much more graphite in total than a hairline" bound is re-fitted
4× → 3× (measured 3.82× hard, 3.03× light, against 4.8× before), with the reason in the test.

**What landed for it.** `catches` and `skate` take their numbers from the caller instead of
reading constants, and `deposit` / `cap` / `tapDisc` / `tapStrip` carry a `Grit` (the flank's
five numbers, including its `lighten`) and the station's `spread`. `Grit` is `internal` and
`FLANK_GRIT` is the only instance anything but a test ever sees — **no mutable global
anywhere**, the Phase 21 rule kept while still giving the walk a door: the harness's seven
cells honour `GPAPER_FLANK_TOOTH` / `_FINE` / `_COARSE` / `_SKATE` / `_LIGHTEN`, so a chosen
variant can be re-rendered without an edit. And the finding itself is pinned — the harness's
always-run test now asserts the shading band's clump stays under 2.2.

**No version bump: 0.1.51 is republished.** It was never walked good.

#### Second walk (the user, Manta, 2026-09-19)

**The finding.** *"The individual graphite feels clumpy and not natural at all"* — *"the grain
isn't the right size"*. A 4× crop of the settled panel shows the band made of connected,
worm-like filaments and blobs three to six px across with bare paper between them, while the
upright hairline on the same page is the fine even grit it should be. Offline, cell d at the
chosen tooth weight looks even. **So the synthetic stroke is not the input the device sees**,
and the first walk's fix was fitted against a straw man.

**So the harness reads the hand.** `FlankRenderHarness` now renders the `probe-tilt` CSV
itself — every stroke of the `shading` and `flat` passes, decoded exactly as `RattaPaperView`
decodes it live (the HAL's degrees undone out of the CSV's `Math.toDegrees`, the lean their
hypotenuse, the azimuth `atan2(tiltY, tiltX)` on the Manta's unturned panel) — together with a
**substitution grid**: the same real stroke with one column at a time replaced by the
synthetic value the harness used to assume. It also drives the same input through
`begin`/`extend` in the batches an event stream arrives in and asserts the live path and the
committed mark are the same flecks, on a real hand's jitter rather than on a straight line.
It is skipped unless `GPAPER_PROBE_CSV` and `GPAPER_RENDER_DIR` are both set.

What the hand's input actually is, which is the first half of the answer: **press 0.18–0.32**
(the harness assumed 0.65), lean 56–63°, azimuth ~41° and steady to the degree, samples 2–3.5
px apart, and a shading pass that **turns around every 150–270 px** — a scribbled patch of
overlapping passes, never the 340 px straight sweep the cells draw.

**The cause, measured.** Substituting the pressure, the lean, the azimuth, the sample spacing,
or smoothing the path, each on its own, moves the clumping by nothing (2.17–2.38 against the
real stroke's 2.24). **Unwinding the path does all of it**: laid straight with its own step
lengths, its own pressure and lean, and each sample's azimuth carried over as the angle it
made with the travel at that instant, the same stroke drops to 1.54 — and one single pass of
it, which cannot cross ink it has already laid, drops from 1.83 to **0.86**. Silencing the
sheet's tooth entirely does *not* help (3.24, worse), which rules out the first walk's
suspect.

**The fan.** A station lays one comb across the travelled direction and the stations sit a
tooth pitch apart *along the path*, which is the right spacing for every lane **only while the
comb translates**. Let the direction turn by `dθ` between stations and the lane `site` px out
advances by `pitch − site·dθ`, because the comb is rotating about the nib and that lane is out
on the lever arm. The user's own hand turns the smoothed direction a median **0.24°** and a
p95 of **4.6°** per station — a median 0.34 px and a p95 of 6.4 px of slip at the flank's
eighty px rim, against a pitch of 0.8 px. The rim's own spacing therefore swings from 0.7× the
lattice to nine times it, and three stations in a hundred fold back over the one before:
crowded, the same graphite lands three deep; opened, there is nothing at all for six px.
**That is the worm.** On the round lead the arm is three px and there was never anything to
see, which is why this survived every phase.

**What landed for it — two things, and neither is a smaller constant.**

- **`FAN_SPLIT_MAX`.** Deposit per unit of **paper** instead of per unit of comb-advance:
  every lane's coverage is scaled by how much paper that lane actually swept
  (`advance × |1 − site·curve|` rows of tooth — a magnitude, so a lane sweeping back across
  the strip it laid a station ago deposits on what it covers rather than nothing, which is
  what a shading turnaround looks like), and the stations are **split** where the fan opens so
  the fastest lane never skips a row — `pitch = TOOTH_PITCH_PX / (1 + |curve|·reach)`, floored
  at eight stations to the row. Scaling alone would fix the crowding and leave the gaps;
  splitting alone would fix the gaps and leave the crowding three deep.
- **`FLANK_TOOTH_DEPTH` = 0.5**, because the fan correction on its own *lost 40 % of the
  mark*. `catches` was never linear in the coverage: the sheet enters it as an **offset**,
  `U·(1−w) + (1−tooth)·w < cover`, whose size relative to the mark grows without bound as the
  mark gets lighter — rearranged, every site below `cover/w` of tooth height has a **negative**
  threshold and can never catch, however many passes go over it. At the round lead's 0.76 that
  never happens; at a real shading pass's 0.17 it happens over most of the sheet. So halving a
  station's coverage is nothing like halving its catches, **and every other correction in this
  file is distorted by it**. The flank now asks the sheet a proportional question instead —
  `U < cover·(1 + depth·(2·tooth − 1))`, peaks catching `1+depth` as readily as the average and
  hollows `1−depth`, a fixed contrast at every tone with no clamp in it. `0.5` is the depth the
  first walk actually chose: at cell d's coverage its approved weight put a peak's odds at
  three times a hollow's, and `1.5/0.5` is three. Blended in on the **spread** like everything
  else, so at zero it is the weighted average bit for bit.

**And `FLANK_LIGHTEN` 0.61 → 0.84, fitted against a different thing.** Both earlier fits were
made against the synthetic sweep at press 0.65 on the argument that it was "the tone the artist
has in front of them". It was not. The number is now fitted against the **hand's own strokes**,
rendered from the probe, until their measured fill is what the walk saw.

**Offline, after (`FlankRenderHarness`, same seeds):**

| mark | before | after |
|---|---|---|
| a · upright 8° · b · writing 40° · e · 60° along the lean | 3.69 / 3.64 / 3.65 ink/px | *bit for bit identical* |
| c · mid-bloom 50° | 19.12 · fill 0.38 · clump 2.29 | 16.99 · 0.34 · **1.91** |
| d · shading 60° across | 17.33 · 0.21 · 1.85 | 11.67 · 0.14 · **1.59** |
| f · 60° across, pressed hard | 37.36 · 0.45 · 1.85 | 22.51 · 0.27 · 1.61 |
| g · 60° across, barely pressed | 3.68 · 0.05 · 1.84 | 4.59 · 0.06 · 1.51 |
| **the hand's own shading strokes** (5) | fill 0.21–0.34 · clump 2.62–3.00 | fill **0.20–0.31** · clump **2.31–2.73** |
| **one pass of one**, which crosses nothing | 1.83 | **1.07** (its unwound twin: 1.11) |
| the synthetic sweep, wandering 0 / 0.3 / 0.6 px | 3.27 / 3.19 / 3.21 ink/px · clump 1.50 / 1.37 / 1.65 | 4.38 / 4.22 / 4.34 · **1.22 / 1.18 / 1.16** |

The last two rows are the fix stated twice: **a real pass now renders exactly as clean as the
same pass with its turning taken out**, and a synthetic mark's tone and texture no longer
depend on whether the hand wandered. The whole-patch figure stays near 2.5 and should: those
are scribbles of overlapping passes and the variation left in them is the gesture, at the scale
of the band, not of the grain — the pictures are an even grit where they were filaments.

**Three consequences, stated rather than buried.** The flank's pressure range compresses again,
hard over light 10.2× → 4.9×, because what has gone is the stencil that used to eat a light
mark — and a light mark is what shading *is*; both ends move towards decision 3, and
`FLANK_LIGHTEN` remains the knob. `GraphiteGrainFlankTest`'s "much more graphite in total than a
hairline" bound is re-fitted 3× → 1.8× (measured 2.06× hard, 3.61× light) for the third time and
for the same reason each time: the claim is about how much lead is on the paper and the bound is
about where on `catches` the two marks work. And a turning mark now costs what its turning is
worth — 2.8× the stations on the user's own sweep, **21.07 ms for a 2000-event stroke** against
the straight sweep's 14.72 (`GraphiteGrainCostTest`, JVM, now measuring a wandering stroke too),
which is 0.0105 ms an event and still an order inside Phase 28's cadence.

**The harness's grid follows the question.** Its rows swept the tooth *weight*; at a full sweep
that number no longer decides anything, and the grid says so itself by fitting the identical
`lighten` (0.84) at every one of them. It now sweeps `FLANK_TOOTH_DEPTH` — 0.25 / 0.5 / 0.75 /
1.0, clump 1.57 / 1.59 / 1.61 / 1.65 at a matched tone — which is the knob a walk can now argue
with.

**No version bump: 0.1.51 is republished again.** It has still never been walked good.

---

### Phase 37 — The settle is asked for, not timed (post-v0.1.0)
**Status:** 🔧 Built 2026-09-21, awaiting the user's Nomad walk · **Publishes:** 0.1.52 (republished after the first walk) · branch `settle-gesture`.
Opened by the user's word on NSE · Sketch: *"we set it to change from dithering to true tone after
2.5 secs of idle drawing. But that has caused some undesired side effects. What might be better is a
gesture to explicitly achieve the true tone bake."* — and, after the first walk: *"I see that it
still does it on tool change too. Let's make this only happen with the swipe gesture, page flip, or
closing the sketch. No longer on tool change."*
- **Phase 35 is withdrawn.** `SETTLE_IDLE_MS` / `SETTLE_RETRY_MS`, `settleOnPause`,
  `armPauseSettle` / `disarmPauseSettle` and their call sites go; nothing settles on a timer.
- **Phase 32's events are withdrawn too** (first-walk amendment): the `tool` / `penColor` /
  `penWidth` / `penStyle` setters, `onRasterPixelsChanged` (a rub, an undo) and
  `onRasterErasedBatch` (0.1.49) no longer settle. `markJustBaked` goes with them. A rub through a
  waiting run posts as the dither around it and goes to tone with the rest at the host's ask.
- **What settles now:** the host's `settleDisplay()` (0.1.47) and a page load (`onRasterPixelsChanged(null)`
  clears the waiting runs and rebuilds the page settled). No API change.
- **The host's gesture.** Notesprout SN's sketch face binds `PageGestures.onSwipeDown` — the
  one-finger swipe down, unassigned on that surface — to `paper.settleDisplay()`; its chrome-open
  calls to the door (0.1.47's reason was the setter settle painting over a panel, which no longer
  exists) are removed. Closing the sketch needs nothing: the notebook shows the flattened rasters.
- **Amends** Phases 32, 33 (the door's purpose), 34 (a rub no longer settles) and 35; Phases 31 and
  34's display rule (`settled` = outside the waiting runs) stands.
- **Second walk — one post** (*"instead of just a rebake and a simple refresh, it seems to do a
  multi-pass repaint section by section"*): the settle posted each waiting run to the panel by
  itself — a panel write and a refresh per run, hundreds on a drawn page. Now the runs' union goes
  in **one** write out of the just-rebuilt display bytes (`presentRectViaPanel`, the page present's
  body for any rect). 0.1.52 republished again.

### Phase 38 — The flank's grain is the point's, in grey — WITHDRAWN (post-v0.1.0)
**Status:** ⏸ Built, walked twice and **reverted 2026-09-21** (commits 0c2d1fe · 342bdce · 744ef2f, reverted in 59e8f4d · 271f6fe · 5ae1fd6 — the code is in history) · **Publishes:** none kept; 0.1.52 stands · branch `settle-gesture`.
The user's word: *"it still feels like it is clumping. It should be the same sort of grain as a
normal pencil stroke, only wider. Right now, it looks like charcoal instead of pencil."* Asked
"paler flecks at the point's density, or black flecks and a denser, darker flank?" → paler
flecks. Then, after two walks: *"Let's drop this feature and make a note to come back to it
later. It isn't working well and it's holding me back from moving forward with other stuff."*

**What was built** (for whoever picks it up): `Grain.pale`, a byte per fleck, `null` on every
full-ink grain (round lead bit-identical); the flank filled its tooth sites at the point's own
odds for the pressure (`sites = cover + (cover/tone − cover)·spread`, `pale = cover/sites`, ink
conserved), the barrel-end fall kept in the sites so the far edge feathered; `FLANK_LIGHTEN`
0.84 → 0.70 as an alpha; `MAX_FLECKS` 1M; `StrokeRenderer.drawPencilFlecks` as one counting sort
over (darkness, paleness) with one `drawPoints` per pair present; `FLANK_STATION_STRIDE` 2;
live batches drawn in path-ordered chunks with tight boxes (`LIVE_CHUNK_FLECKS` 1 500). Rendered
against the Manta probe CSV the grain was what was asked for: an even fine speckle, no clumps.

**Why it was withdrawn: the live path could not afford it.** The device log (`live graphite:`
lines) showed the *sparse* flank already spent ~85 % of a core on the main thread — ~3 µs a
tooth **site** on the RK3566, 125 sites per px of travel whether one in five or one in two
catch — and six-fold flecks tipped it: events coalesced (24 for a 6.6 s stroke instead of
~2 500), each batch's bounding box was mostly empty paper flattened and dithered whole, 237 ms
an event on the Manta and a 15 s ANR that lost the stroke; 787 ms on the Nomad. The stride and
the chunking halved it on the JVM and were never confirmed on the glass.

**To come back to it:** the grain is right; the cost is the problem, and it is the *site*
cost, not the fleck cost — so the levers are (1) the per-site price (two octaves of value
noise per site; a tooth field sampled once per cell and reused, or a precomputed tile), (2) the
sweep on a worker thread with the main thread only compositing and posting, (3) fewer sites
per px on the flank than the point's lattice, with the grain's look re-checked on the probe
renders. The Phase 37 swipe-down settle is unaffected and stays.

### Phase 39 — The Supernote pencil is upright again: the flank off (post-v0.1.0)
**Status:** 🔧 Built 2026-09-21 · **Publishes:** 0.1.53 · branch `settle-gesture`.
The user, after Phase 38 was withdrawn: *"What I meant was that I want to remove the side pencil
shading completely. Just normal pencil regardless of tilt."*
- `RattaPaperView.bakeTilt` returns `0` for `PENCIL` always (not only under the needle) and
  `pencilLead` is `Lead.ROUND`: the digitizer's lean is discarded for the pencil, so a leaned pen
  lays the upright mark — no flank, and no round-lead tilt bloom either. `rasterDirtyWidth`
  follows (reach = the lead's own).
- Nothing removed from `GraphiteGrain`: `Lead.FLANK`, `StrokePoint.azimuth`, the capture seams
  and the harness stay as an opt-in no engine uses, so arc 47 can be turned back on with two
  lines if the day comes (and Phase 38's grain, from history, with it).
- Phase 28 decision 5 stands again, this time by decision rather than by a units bug.

### Phase 40 — The finger smudge (post-v0.1.0)
**Status:** ✅ COMPLETE + FROZEN 2026-09-22 on the user's four Nomad hand walks (Notesprout SN arc 48 "Smudge"); unmerged, merge on the user's word · **Publishes:** 0.1.54 · branch `smudge` (off `settle-gesture`).
The user, on the Nomad, a pencil hatch that reads as separate lines: *"a smudge tool for sketches
… only smudge the pencil content … blend the pencil lines into more like a shading look when
smudged. It isn't to cause clumping. As the fleck is redistributed, it's possible that the tone
becomes a little lighter. Similar to the rub eraser. But this isn't removing … it's blending and
redistributing. Rather than a tool that uses the stylus, … a single-finger gesture of a natural
rub feel."*
- **`RasterSmudge`** (pure, `geometry/`, JVM-tested): the rubber's sweep with the arithmetic
  swapped. Under the finger every pixel is pulled toward the **mean of its neighbourhood** — a
  separable box of `spread` px to either side on **premultiplied** channels (a transparent
  neighbour lends emptiness, never colour) — by `strength × coverage` per batch; coverage is
  `RasterRub.coverage` (the same feathered corridor) — **per pass**, one stroke of the arm, on a
  pass mask exactly as the rubber lifts: the first Nomad probe compounded the pull per batch and
  eight strokes of the arm (240 batches) left 1 % of the tone; now a batch only raises a pixel's
  pass value and moves it the remaining fraction toward the mean, a reversal starts the next
  pass. `loss` (0.02) scales the alpha per pass the same way — the little a real smudge carries off.
  **Tone (`gamma`, default 2):** the alpha target is the mean of the neighbourhood's darkness raised
  to `gamma`, brought back by the root — the plain mean at 1 (ink conserved), the RMS at 2. The
  user's first hand walk: *"it looks like it is removing it"* — the pencil lays sparse dark flecks
  and the eye reads the hatch by them, so their plain mean spread evenly reads as a wash; real
  smudged graphite reads denser. At gamma 2 a hatch one fifth covered settles near half tone,
  and an even corridor is its own power mean, so the smudge converges and never runs away.
  **Cost is the swept area:** the coverage is a field laid down per segment over its own box
  (`coverageField`), the engine thins samples under 2 px apart and chunks a batch at 16
  (`SMUDGE_THIN_PX`, `SMUDGE_CHUNK_POINTS`) and logs any batch over 30 ms — the first build tested
  every pixel of the rect against every segment and the user's real finger hung the Nomad 12 s on
  one event (an ANR that closed the face). Finger-dense probe after: 3 600 samples in 5.3 s of
  main-thread time (~1.5 ms a sample), one batch over the line. **The second walk** — *"too light
  … closer to the original"* → `gamma` 3; *"it should be able to smudge out past the boundary …
  fade … just enough to dirty the paper under it"* → **the finger's load** (`RasterSmudge.Load`,
  `carry` 40 px, `deposit` 0.5): the darkest local tone under the finger's core is picked up,
  decays by `e^(−travel / carry)`, is topped up wherever the finger crosses something darker, and
  under the finger a pixel is pulled at least to `deposit` of it, in the load's colour where the
  pixel has none; `carry` 0 lays nothing. The corridor's *average* was tried first and laid a
  trail too faint to see — watered down by the paper beside the mark. The
  caller reads a rect padded by `spread` so the mean at the corridor's edge sees true neighbours,
  and writes back the corridor's rect only; graphite the blur pushes past the corridor is the
  other honest paling (a hatch smudged at its border pales there, as on paper).
- **`RasterSmudging(strength 0.45, spread 6, feather 0.5, loss 0.04)`** and `smudgeRadius`
  (32 px, a fingertip at 300 ppi) on `PaperView`; `beginSmudge()` / `smudgeAlong(points)` /
  `endSmudge()` — **host-driven**: the engine's own touch handling starts nothing on a finger
  (finger input is never a tool, unchanged). The sweep chains batches, announces
  `onRasterWillChange(GRAPHITE, dirty)` → blend → `onRasterChanged(GRAPHITE, dirty)` like a rub,
  hears itself on the engine seam (`onRasterSmudgedBatch` for a self-painting panel, then
  `onRasterPixelsChanged` for its second image), rides the eraser's redraw cadence, and
  `endSmudge` runs `finalizeEraseRedraw` + `onPenLifted` so a per-contact undo host closes the
  entry with nothing new. **Graphite only** by construction: `graphiteRaster` is the one bitmap
  the sweep names.
- **Ratta:** `onRasterSmudgedBatch` → `toneAndPost(rect)` on a direct page (the rubber's
  posting; a smudge settles nothing that is waiting, Phase 37's rule); `beginSmudge` takes the
  screen offset, since there is no stylus contact to take it at.
- **The gesture is the host's**: Notesprout SN's sketch face arms it on a one-finger
  back-and-forth (a reversal of travel while the finger has stayed near where it landed, so a
  swipe never arms it and it never fires a swipe), pen-gated like every finger gesture there.
- Tests: `RasterSmudgeTest` (8) — lines run together and the gaps fill in the lines' own grey;
  nothing beyond the finger moves; the corridor's graphite is kept when nothing is lost; loss
  pales by the fraction asked; a bare page is a no-op; strength scales and feather softens; a
  transparent neighbour lends no colour; the clipped box mean at an edge.

### Phase 41 — The Supernote panel is always dithered (post-v0.1.0)
**Status:** ✅ COMPLETE + FROZEN 2026-09-22 on the user's Nomad walk (the glass dithered, the export in tone, side by side in Preview); unmerged, merge on the user's word · **Publishes:** 0.1.55 · branch `always-dither` (off `smudge`).
The user, with the dithered and the settled page side by side on the Mac and on the glass: *"the
dither looks great on the device, and the true tone looks great on the Mac. But the dither looks
awful on Mac and the true tone doesn't quite look right on the device … turn off the settled
triggers and just leave the device displaying the dithered version for all of it … pencil and
pen. On device always dithered. On export, always true tone."*
- `RattaPaperView.DISPLAY_SETTLES` = **false**: every display flatten (`toneAndPost`, the
  rebuild's and the runs' `flattenDither`) passes `settled = false`, a loaded page is shown
  dithered, a bake's runs are no longer kept in `pendingRuns`, `settleDisplay()` is a no-op.
  Phases 31–34's tone display stays in the code behind the one flag.
- Nothing else moves: the page images, the covers and `renderToBitmap` keep the true greys
  (Phase 28's decision 7), so an export is the settled picture and the glass is the dither.
- Existing sketches: shown dithered from their next load; their stored pixels are untouched.
- Notesprout SN's sketch face drops its swipe-down `settleDisplay()` binding (the door is a no-op
  on this engine; the gesture goes back to unassigned there).

### Phase 42 — Ink on the panel: the stroke page goes direct on Ratta (post-v0.1.0)
**Status:** ✅ Complete 2026-09-22 — walked on the Nomad demo, then in Notesprout SN's notebook (P1) · **Publishes:** 0.1.56 · branch `panel-ink` (off `main`).
Opened on the user's word for Notesprout SN arc 49 "Panel" (`apps/notesprout_sn/PANEL_INK_PLAN.md`
§ 2 — ten decisions, P0 is this phase): the vector-ink *writing* faces get what the sketch face
got in Phases 28–41 — app-painted live ink with the daemon off, the panel dithered, exports in
true tone. Stroke-mode pages were left off the direct path for exactly one stated reason,
*"there is nothing to flatten against in stroke mode"* — never latency — so this phase supplies
the flatten base and nothing else changes shape.

**Design (the plan's derived shape, built as written)**
- **`PaperView.directInk`** — the host opt-in, false by default; every other engine ignores it.
  `DirectGate` (pure): raster = firmware ∧ panel ∧ RASTER (unchanged); stroke = firmware ∧
  panel ∧ STROKE ∧ directInk; `direct` = either. Everywhere "this page is ours" was asked of
  `directRaster` — the tool push, the pen re-arm, the exclusion rects, the contact latches, the
  eraser-radius re-arm — it now asks `direct`. The daemon is the fallback branch, every law
  intact, when the panel refuses.
- **The flatten base is the committed picture**: `committedPage`, a view-sized ARGB bitmap
  (~10 MB Nomad, ~20 MB Manta — the plan's known cost; RGB_565 would halve it at 6-bit luma,
  not taken) drawn by `super.drawCommittedContent(forDisplay = false)`, whole or clipped to a
  rect. `flattenBase(layer)` routes every read that took the graphite image to it on a stroke
  page (`readRaster`, `readRasterBand`); the ink image is absent. So `toneAndPost`,
  `ditherBand`, `regenDither*` and `postRectFromDither` are **unchanged code** working on a
  different base — and `DitherFlatten.band` gained one short cut, opaque white → blank without
  the flatten, pinned against `coverage` pixel for pixel.
- **The window records the dither** (`drawCommittedContent(forDisplay = true)` on a direct
  stroke page draws `ditherDisplay` over white), so the compositor's rewrite of frame 0 is a
  no-op — the raster page's mirror on a page that keeps its strokes. `renderToBitmap` and
  every cover are the vector, true greys.
- **Kept current by the change, not by the redraw.** `redrawCommitted` on a direct stroke page
  asks `CommittedCache` (pure): current → record + invalidate; else a whole rebuild through
  the existing `DitherCoalescer` (deferred, coalesced — the page-swap law's five redraws are
  one render, one dither, one present, exactly as a raster load). What marks it current:
  - `bakeAfterCommit(stroke)` — a **new core seam** (the no-arg form forwards, Onyx sees
    nothing): the mark's `RasterDirty.along` runs (`rasterDirtyAlong` made `protected`); a
    previewed contact composites its live layer in with `compositeLiveInto` — the raster
    bake's own integer `SRC_OVER`, so the page holds precisely the pixels the panel showed; a
    style not previewed re-renders its runs from the vector; then `regenDitherRuns`.
  - `onCommittedStrokesChanged(rect)` — a **new core seam**, fired with the padded bounds of
    strokes added (`addStrokes`) or removed (`removeStrokes`, the eraser's batch, a scribble
    erase, a lasso erase) before their redraw: re-render the rect, dither it; and **when a
    contact is erasing, post the rect to the panel at once** — decision 8, the stroke vanishes
    under the tip. `strokeEraseRedrawIntervalMs` (new seam) is end-only there, as the raster
    rubber's is.
  - `notifyContentChanged` invalidates the cache whatever else was marked (a host removing a
    content object mid-sweep must still cost a whole rebuild) — the one ordering
    `CommittedCacheTest` exists for.
- **The live pen** is Phase 29's `extendLiveInk` unchanged — `directInkStyle` admits `PEN`,
  `BRUSH`, `CALLIGRAPHY` (the round-capped line whose segments join exactly); the pencil is not
  previewed on a stroke page (its bake there is the vector render, a second derivation of the
  grain, and arc 49 decision 10 offers no pencil on the writing faces) and appears at pen-up
  with the other styles. A cancelled or gesture-consumed contact `dropLivePreview`s from the
  committed base. The window is never invalidated mid-stroke (the mid-contact exclusion-split
  commit is the one existing exception, as on the raster path).
- **The lasso trail is app-painted (decision 2)**, on raster and stroke pages alike (until
  now a direct raster page had no trail at all). `onLassoTrailExtended(points)` — a **new core
  seam**, `onLiveStrokeExtended`'s twin, fired from the base's LASSO branch at down, move and
  up — draws the new stretch with the base's own selection chrome (2 px black, 12/8 dash,
  aliased) into the ink live layer and posts it; `TrailSweep` (pure) keeps the arc length so
  each stretch's `DashPathEffect` phase continues the pattern across the join. At pen-up,
  cancel or a tool change under it, `wipeTrail` clears the mask and re-presents the committed
  picture under the trail's union rect in one post; the selection box is the window's and
  follows. Both lassoes get the same dashed trail (the daemon distinguished the lasso eraser's
  x-stream; this path does not — stated, not hidden).
- **Every post is cut around the exclusion rects** — `PanelClip` (pure), `postLevels`, and an
  origin-aware `EbcPanel.post` overload — because the daemon never painted inside a chrome
  zone and a segment's padded rect up to a bar would otherwise write page pixels over the bar.
  Applies to the raster path too (its rects are empty on the sketch face; nothing changes).
- **No page-turn refresh (decision 3)**: the rebuild presents through the window as a raster
  load does; `PRESENT_LOADED_PAGE_VIA_PANEL` stays false.
- The flag's setter releases the overlay under the old rule first, then re-pushes the whole
  tool and schedules the rebuild (on) or drops the image + dither and re-records the vector
  (off). `pageMode`, `releasePanel` and release drop the image with the dither.
- Demo: a `Direct` toggle on the stroke page (stroke-only chrome), `DIRECT` in the status
  head, the Ratta capability note. `docs/api.md` (surface table + the Ratta paragraph),
  `docs/architecture.md` (the direct path's four pure helpers), `CLAUDE.md` (the standing
  rule), 0.1.56 published to mavenLocal.
- Tests: `DirectGateTest`, `PanelClipTest` (pixel-counted against a mask), `TrailSweepTest`
  (shared joins, phase continuity, bounds), `CommittedCacheTest`, and the band kernel's
  opaque-page pin. Core **306**, ratta **97**; `./gradlew test` green, `:demo:assembleDebug`
  green. No JVM test of the `View` wiring, for the reason Phases 28/29 recorded.

**Gate:** the user's Nomad walk of the demo's stroke page with `Direct` on — black pen under
the nib and nothing moving at pen-up; lasso trail + close + the box; point eraser vanishing
strokes under the tip; undo (host `removeStrokes`) and clear; page swap (`Swap pg` is raster —
use Clear + write); a dense page's first render (`committed: whole page … ms`); chrome over
the page (the notes overlay); the `Direct` toggle both ways under ink. Measure: `live ink: …
tone N ms`, `dither: …`, `committed: whole page …`, PSS. Then SN P1.

**What only a device can answer:** whether the dithered committed picture reads well where
the window used to show anti-aliased greys — template lines, a heading's text edges — and
whether a text-dense page's flip ghosts worse than the sketch face's (decision 3's revisit
clause); the whole-page render's cost on a dense vector page; whether the trail's joins read
as one dashed line; and whether the ±1-rounding difference between a live composite and a
later vector re-render ever shows as a dot flipping at a page reload.

### Phase 43 — The lasso eraser's trail is an x-stream on the direct path (post-v0.1.0)
**Status:** ✅ Complete 2026-09-22 (8faae52) — walked on the user's Nomad in Notesprout SN ("So much better. We're good now"); the first walk found the x's too sparse, pitch 16 → 10 px · **Publishes:** 0.1.58 · branch `panel-ink` (off `main`, on top of Phase 42).
Opened on the user's word after Notesprout SN arc 49's P3 walk: *"I don't like the lasso eraser.
It works. But the look isn't different from the lasso selecter. The Supernote lasso eraser uses
a bunch of little x's. Can we do something similar."* Phase 42 stated the gap it left — *"both
lassoes get the same dashed trail (the daemon distinguished the lasso eraser's x-stream; this
path does not)"* — and this phase closes it with the daemon's own answer: the lasso eraser's
open loop is a stream of small x-marks, the lasso's stays the dash.

**Design (built as written)**
- **`LassoTrailChrome`** (core, `canvas`): the one statement of both trails — 2 px black,
  aliased; the lasso's 12/8 dash; the lasso eraser's x-marks every 10 px of arc length with
  5 px arms (16 px on the first walk — the user asked for them closer) (the committed `CROSS` style's rule at chrome size). The base view's window trail
  reads it too, and draws the x-stream for `Tool.LASSO_ERASER` where it drew the dash — so the
  generic engine and Onyx's window trail (if it ever paints one) agree with Supernote.
- **`TrailSweep(period, crosses)`**: with `crosses` a segment carries the centres of the marks
  that fall on it (`marks`, x/y pairs) instead of a phase to dash from — the first point
  carries one, then one every pitch of arc length, and a mark exactly on a join belongs to the
  segment that reached it (inclusive reach, the next segment starts past what is laid). The
  pitch continues across joins as the dash phase did.
- **`RattaPaperView`**: `beginTrail` latches `contactTrailCrosses` off the tool with the other
  contact latches; `onLassoTrailExtended` builds the sweep for the latched kind, skips a stretch
  with no mark on it (nothing to post), pads the rect by the arm rather than half the width,
  and draws each mark as two aliased lines (butt caps) or the dash as before (round caps, the
  phase set per segment). `wipeTrail` is unchanged — the union rect covers the marks.
- Tests: `TrailSweepTest` + 3 (piecewise marks equal the whole path's, none doubled at a join;
  the first point's mark and a dashed sweep's none; a short stretch carries none and the next
  catches up). No JVM test of the window draw, as before.

**Gate:** the user's Nomad walk in Notesprout SN (`:sn-screen` → 0.1.57): the lasso eraser's
loop shows x's under the pen on every writing face, the lasso's loop still dashes, both wipe
clean at pen-up, the erase itself unchanged.

### Phase 44 — The erase narrow phase stops being quadratic (post-v0.1.0)
**Status:** ✅ Complete 2026-09-22 — walked on the user's Nomad in Notesprout SN (arc 49 P4, "Tests pass") · **Publishes:** 0.1.59 · branch `panel-ink` (on top of Phase 43); `panel-ink` merged to `main` 2026-09-22 (10d35b4) and deleted.
Opened by a crash on the user's Nomad during Notesprout SN arc 49's P4 walk: *"I had just drawn a
very long squiggly white line over a bunch of writing. And was trying to undo it when that
happened."* The ANR trace (`/data/anr`, via a bugreport — the crash buffer had nothing) put the
main thread in `EraseHitTest.hitStrokeIds` → `Geometry.polylineWithinDistance` →
`distanceSegmentToSegment`, called from `recognizeGesture` at the squiggle's pen-up: the
scribble-shaped stroke was being hit-tested against the page, **every sweep segment against every
segment of every stroke whose bounds it touched** — thousands of samples × hundreds of strokes ×
hundreds of points, on the main thread, 15 s, and the system killed the process. Not the undo,
not P4's code: the same walk with a black pen would have done it, the white pen only invited a
scribble over writing.

**Design (built as written)**
- **`PolylineIndex(points, distance)`** (core, `geometry`): the sweep polyline's segments in a
  uniform grid (cell = max(2 × tolerance, 24 px), doubled until ≤ 16 384 cells; CSR buckets in
  flat `IntArray`s, no boxing), each segment in every cell its tolerance-inflated bounds cover.
  `withinDistanceOf(a)` walks the other polyline's segments, visits only the cells each one's
  bounds cover, stamps each candidate once per query segment, and measures the survivors with the
  exact `distanceSegmentToSegment` — **the pairwise answer for every input** (the grid decides
  what to skip, never what to hit), stopping at the first hit.
- **`EraseHitTest.hitStrokeIds`** builds the index once per sweep and asks it per candidate
  stroke, after the same broad phase. Every caller — the scribble gesture, the point eraser's
  `eraseAlong`, the lasso eraser's drain — gets it; `Geometry.polylineWithinDistance` stays for
  its tests and as the reference.
- Tests: `PolylineIndexTest` + 4 — the pairwise rules on empty / single-point inputs; a crossing
  with no sample near the other polyline still hits and a 10 px parallel still misses; **600
  random polyline pairs answer exactly as the pairwise test**, twice on one index; and the
  walk's own shape — a 4 000-sample page-wide scribble against 300 strokes of 300 points —
  finishes in bounded time (~0.3 s on the JVM, where the pairwise walk is ~360 M pairs) with the
  pairwise answer stroke for stroke.

**Gate:** the user's Nomad walk in Notesprout SN (`:sn-screen` → 0.1.59): a long squiggle over a
page of writing at pen-up erases at once, no hang; the point eraser and the lasso eraser
unchanged.

### Phase 45 — The smear follows the hand, and a stylus smudge tool (post-v0.1.0)
**Status:** ✅ COMPLETE + FROZEN 2026-09-23 on the user's six Nomad walks in Notesprout SN (arc 50 "Stump" — *"we have nailed the smudge"*); `smudge-tool` **merged to `main` 2026-09-23 (`--no-ff`, 46ec218) and deleted** · **Publishes:** 0.1.60 (republished four times on the walks: `across` 2 → 4 + `loss` 0; the gathered kernel → separable on the lattice's four axes after 2–3 s an event; one-sided + travel-gated; the deferred smudge mirror).
The user, on the finger smudge: *"does it push graphite around based on the direction of the
finger movement? … If we can do that, let's give it a try. And let's also add a smudge toolbar
button to implement the ability to also do this with the stylus. Finger smudge would always be
available. But to use the stylus for the work, an explicit tool selection would be needed."*
Phase 40's box was a square, the same in every direction; the only directional thing was the
carried load.
- **`RasterSmudge.axis(sweep)`**: the sweep's principal axis — the eigenvector of its segments'
  structure tensor, so a batch that runs out and back reads as one line of travel where a
  first-to-last displacement would read as nothing; null under `RasterRub.MIN_TRAVEL_PX`.
- **The oriented kernel**: with an axis, every plane's mean is gathered over `orientedOffsets`
  — the box turned to the axis, `spread` px to either side along it and **`RasterSmudging.across`**
  (new, default 2) to either side across it, rounded to the lattice and deduplicated, cached on
  the `Scratch` for a repeated axis — clipped at the padded rect's edge and divided by what it
  covered, as the box is. Without an axis (a dwell, one sample) the square box stands. The read
  is still padded by `spread` (the longer reach). Cost per pixel is the offset count,
  (2·6+1)(2·2+1) = 65 at the defaults, over the padded batch rect — a few ms on the Nomad.
- **`Tool.SMUDGE`** — the stylus smudge: `GestureMode.SMUDGE` in the base's touch handling drives
  `beginSmudge()` → `smudgeAlong` → `endSmudge()` from the nib exactly as the host drives it from
  the finger, within **`PaperView.smudgeToolRadius`** (new, default 16 px — a stump, half the
  fingertip's `smudgeRadius`; `smudgeReach` is fixed at `beginSmudge`). A cancel still ends the
  smudge (pixels moved; the host's entry closes). Ratta: `firmwareInkSuppressed` now includes
  `SMUDGE` (the needle must paint nothing under it); `beginSmudge` takes the screen offset again,
  the same answer the contact took. Onyx: raw drawing off, as under `NONE`. The barrel button /
  eraser end point-erases, as under every capturing tool.
- Tests: `RasterSmudgeTest` + 5 — the axis (out-and-back, diagonal, dwell); a rub across a hatch
  fills its gaps while a rub along it leaves them and the lines untouched; a diagonal rub smears
  a dot along the diagonal only; `across` widens the smear beside the travel; the offsets are
  the turned box, deduplicated and cached.

**Gate:** the user's Nomad walk in Notesprout SN (`:sn-screen` → 0.1.60, the sketch face's new
Smudge button): a left-right rub over a vertical hatch runs it together, an up-down rub streaks
it along itself, a diagonal rub follows the hand; the stylus under Smudge blends like the finger
at half its reach and leaves no needle mark.

### Phase 46 — The sheet under the raster page (post-v0.1.0)
**Status:** ✅ Complete + FROZEN 2026-09-24 on the user's Nomad hand walks through NSE · Sketch (arc 51 "Guides": a grid and a reference photo under the sketch, every tool over both, the export the rasters alone — 0 colour pixels) · **Publishes:** 0.1.61 · `sheet` merged to `main` (`--no-ff`, 677ce17) and deleted 2026-09-24.
Notesprout SN's sketch face wants a tracing/layout guide under the sketch — a grid of lines or
dots, a semi-transparent reference photo — that the artist draws over and that is never
exported. Phase 13 left room for exactly this ("a textured sheet sit under a raster page
later").
- **`PaperView.setSheet(bitmap?)`**: a page-sized ARGB bitmap with alpha, held by reference,
  read 1:1 from the page origin. Null clears; sticky across page loads; dropped on a
  `pageMode` change and on `release()`; a no-op in `PageMode.STROKE`. **Not a wider
  `setTemplate`** — the template's contract includes `renderToBitmap`; the sheet's is the
  opposite.
- **Core** (`CanvasPaperView`): drawn in `drawRasterLayers` only when `forDisplay`, before the
  graphite blit — so `renderToBitmap` and Ratta's `renderCommittedPage` exclude it by
  construction. `getPageRaster`, `eraseRasterAlong`, `smudgeChunk` name the page images only
  and never see it. `setSheet` fires `onRasterPixelsChanged(null)` then `redrawCommitted()`, a
  load's own order. `sheetFor()` is the device engines' read-only door (null on a stroke page).
  Onyx: `setSheet` through `epdRepaintHandoff`, as `setTemplate`.
- **Ratta** (`DitherFlatten`): a third input, exact integer arithmetic, white → sheet →
  graphite → ink, all `SRC_OVER` on unpremultiplied ARGB; the graphite step is now the general
  blend, integer-identical over white, so no sheet and a white or transparent sheet are
  bit-identical to 0.1.60. The sheet is **never coverage** (the settled tone keys on the page
  images; `band`'s settled branch gained the same gate). `RattaPaperView` reads it through
  `sheetFor()` — never `flattenBase` — into `toneAndPost` (the live half under the nib) and
  `ditherBand` (the display half); the window shows it dithered with the page for free. A
  sheet keeps a blank page from being "gone" (it rebuilds like a load) — **except inside
  `clearForContentSwap`**, where the dither is still dropped so the old page holds on the panel
  until the new one lands (a deviation from the brief's plain `sheetFor() == null` test, which
  would have scheduled a rebuild of blank-page-plus-sheet between the swap and the load).
  `setSheet` releases the firmware overlay first, as `setTemplate`.
- **Demo**: a raster-only `Sheet` cycler — none → a centred light-grey (#aaaaaa, 2 px) grid
  every quarter of the width → a generated stand-in photo at 25 % alpha — so `Dump` can prove
  the export has no sheet.
- Tests: `DitherFlattenTest` + 5 — transparent and white sheets are no sheet (luma, coverage,
  band); an opaque black sheet is black everywhere; a grey sheet dithers as its grey, settled
  or not; ink covers the sheet and a white pen covers it whole; graphite over the sheet and
  under the ink — and the random band, the absent-layer and the banding tests extended with a
  sheet. Core 317 · ratta 105 (each run twice, debug + release).

**Gate:** the user's Nomad walk through NSE · Sketch (`:sn-screen` → 0.1.61, the sketch face's
grid / reference photo): the sheet shows under pencil, pen, rubber and smudge on the glass,
rubbing lifts graphite and never the sheet, a white pen covers it, a page turn keeps it, and
an export, a cover and a save carry no trace of it.

### Phase 49 — A lost lift is a lift (post-v0.1.0)
**Status:** ✅ Code complete 2026-10-03 · **Publishes:** 0.1.65 (0.1.64 regressed, see below) · **Gate:** the user's Nomad walk through Soil's Notesprout (the palm landing mid-stroke; every stroke stays), with the `touch:` trace read if one still goes.
With 0.1.63 installed a stroke was lost again, and this time the window's log showed nothing at
the pen's lift at all: a finger landed 230 ms after the pen, the pen's lift was seen by the
system 60 ms later, and no up, pointer-up or cancel reached the engine — the pen's gesture had
ended at the source. The next contact's `activePoints.clear()` took the mark.
- **Core** (`CanvasPaperView.endLostDraw`, `drawInProgress`): a draw contact still in progress
  is ended as a lift; a tap-sized one is dropped. Called before a new stylus `ACTION_DOWN` is
  handled, and when a **cancel carried by a finger's pointer** arrives — the 0.1.64 trace showed
  that is how the system's cancel of the pen's gesture reaches the window (`ACTION_CANCEL
  pointers=[finger#0]` the moment the palm lands, then the finger's own `ACTION_DOWN`).
- **0.1.64 regressed**: it also ended the draw on a finger's down, move and up. The pen's own
  stream keeps coming while a hand rests on the glass (two streams, each pointer id 0, on this
  device), so every later stroke was cut to a fragment at the hand's first move. A whole word
  went. 0.1.65 ends a draw on a finger's cancel only.
- **Ratta** (`RattaPaperView`): calls `endLostDraw` at `ACTION_DOWN` **before** its own contact
  bookkeeping, so the old mark bakes under the old contact's live layer; and `traceTouch` logs
  every non-move event and every multi-pointer event the window received (action, action
  index, each pointer's tool and id, flags).
- **Docs:** architecture.md § input.

### Phase 48 — A cancelled mark is kept (post-v0.1.0)
**Status:** ✅ Code complete 2026-10-03 · **Publishes:** 0.1.63 · **Gate:** the user's Nomad walk through Soil's Notesprout (write with the heel of the hand landing mid-stroke; every stroke stays and undoes).
Phase 47 was half the Supernote finding. With 0.1.62 installed a stroke still vanished when the
palm landed mid-stroke: the log paired the pen's contact with no finished stroke again, a
finger (`toolType 1`) landing 90 ms after the pen, and this time the pen's stream ended in
`ACTION_CANCEL` — the system cancels the pen when a palm arrives, rather than reporting the lift
as a pointer up. The base dropped the points on a cancel, the Ratta engine wiped the live ink
from the panel, and the mark was gone with nothing to undo.
- **Core** (`CanvasPaperView`, the DRAW arm of `ACTION_UP`/`ACTION_CANCEL`): a cancel that
  arrives once a real mark is on the glass (`CANCEL_COMMIT_MIN_POINTS` = 2) commits it as a lift
  would, `onPenLifted` included; a cancel at a tap-sized contact still commits nothing.
- **Ratta** (`RattaPaperView.contactCommitted`): set by either `bakeAfterCommit`, reset at
  contact start; a cancel after a commit neither drops the live preview nor releases the
  gesture trace, since the panel already shows what the page now holds.
- **Docs:** architecture.md § input.

### Phase 47 — The stylus among fingers (post-v0.1.0)
**Status:** ✅ Code complete 2026-10-02 · **Publishes:** 0.1.62 · **Gate:** the user's Nomad walk through Soil's Notesprout (write with the heel of the hand on the glass and on the side bar; every stroke lands and undoes).
Soil's Notesprout lost strokes on the Nomad, intermittently, with nothing to undo: a stroke
written while the hand rested on the glass "didn't finish". The log paired every pen contact
with its finished stroke and found the orphan: a finger landed (`toolType 1`, the heel of the
hand near the side bar) while the pen was down, and the pen's lift then arrived as
`ACTION_POINTER_UP` — on a Supernote the pen and the hand share one touch stream, so the pen
was pointer 1. Every engine reads pointer 0 and handles `ACTION_DOWN`/`ACTION_UP` alone, so the
lift was never seen, the stroke never committed, and the next contact's `activePoints.clear()`
threw its points away while the Ratta engine wiped its live ink from the panel.
- **Core** (`CanvasPaperView.stylusOnly`): a multi-pointer event that holds a stylus pointer is
  `MotionEvent.split` down to that pointer, which turns the pen's `POINTER_DOWN`/`POINTER_UP`
  into `DOWN`/`UP` and a finger's into a `MOVE` of the pen, history kept; the fingers of such
  an event are dropped (with the pen down they are never input). An event with no stylus
  pointer, or the stylus alone, is untouched. Every engine's `onTouchEvent` begins with it —
  the base's, Ratta's (before `compensateRegistration` and its contact bookkeeping) and
  Onyx's — by re-entering itself with the narrowed event and recycling it after.
- No test: `MotionEvent` is Android, and the core suite stays JVM-only. The proof is the walk.
- `docs/architecture.md` § the input model carries the rule.

## Standing Open Questions (ask as they become relevant)

- ~~Pressure/tilt~~ **Decided (Phase 1):** capture both pressure and tilt in `StrokePoint`; rendering may ignore them initially.
- ~~Multi-page semantics~~ **Decided (Phase 1):** confirmed — one surface; host swaps content for "pages".
- ~~Undo/redo~~ **Decided (Phase 1):** confirmed host-owned; component exposes deterministic load/add/remove.
- **Pen types — Decided (Phase 1, API review):** abstract `StrokeStyle` enum
  (`PEN`/`FOUNTAIN`/`MARKER`/`PENCIL`/`BRUSH`/`CALLIGRAPHY`/`DASH`/`CROSS`) on `Stroke.style` + `PaperView.penStyle`
  from day one, so the host data shape never breaks. The set is the union of what the hardware can
  approximate live, from the device surveys (Onyx: 9 firmware styles verified on 5 devices, Notesprout
  `docs/onyx-pen-tools.md`; Ratta: the 0…31 pen-code sweep — solid 0/5/8/10/11, pressure 1/2/16,
  dash 4, x-stream 3, calligraphy 14/15, 12 broken, 6/7/9/13 dead, 17–31 alias 16 — recorded in
  Notesprout's debug `AndroidManifest.xml` comment). Native codes never surface in the public API.
  Committed appearance is core-rendered and portable; live ink maps per engine (mapping table in
  `StrokeStyle` KDoc and `docs/api.md`), confirmed on-device in Phases 3/4. Both lasso-trail
  *appearances* are host-usable pen types — `DASH` (native live on both) and `CROSS` (Ratta code 3
  native; Onyx approximates live with CHARCOAL, exact when baked) — while the trail chrome the engines
  arm during lasso gestures stays internal. Rendering lands incrementally: engines may render richer
  styles as `PEN` until their committed renderer exists.
- ~~Publishing target~~ **Decided (Phase 6):** mavenLocal-only.
- ~~Demo app visual language~~ **Decided (Phase 2):** e-ink-first minimal — black-on-white,
  flat 2px-bordered buttons (selected = solid black), no Material theming/deps; reads
  correctly on EPD panels in Phases 3/4 and on LCD alike.

### Phase 50 / 0.1.66 — the writing-test trace (no behaviour change)

Lost strokes while writing with a hand on the glass, in Soil's Notesprout on the Nomad, that
Notesprout SN (0.1.61) never showed. 0.1.63–0.1.65 changed behaviour on a guess each time and
made it worse, so this release changes nothing and records everything, `GPaperRatta`/`GPaperCore`
lines prefixed `trace:` (the touch line keeps its `touch:` prefix): every touch event the
window receives, MOVE included, with each pointer's tool, id and position, the event time,
history size, flags, buttons and whether a draw is in progress; a mixed event before it is
narrowed; a down refused by an exclusion rect; a draw point falling into one (the fragment
split); every draw's lift or cancel with its point count; every commit (id, points, fragment,
tool, mode) and every gesture consumption (scribble hits, smart-lasso contents); the exclusion
rects as set; hover enter and exit; the bake; a cancel's drop of the live preview or wipe of
the overlay. The log is read against the page the person wrote; what is found decides the fix.

### Phase 50 / 0.1.67 — the trace comes out; an interrupted contact commits as ink only

The writing test found its cause outside the engine (Soil's accessibility key filter let a palm
on the Supernote's edge strip cancel the pen's stream; fixed in Soil), so the per-event trace of
0.1.66 goes; the contact-boundary `touch:` line of 0.1.64 stays, in its richer form. One
behaviour change: a contact ended by a cancel (Phase 48) or by a lost lift (Phase 49) is never a
completed gesture — it commits as ink only, as an exclusion-rect fragment does, never as a
scribble erase or a smart lasso. Phases 47–49 reviewed against the five pages: 47 (the stylus
among fingers) is right on the hardware; 48 keeps what the person drew wherever a cancel does
arrive; 49's next-contact end turns a silent drop of the old contact's points (the DRAW `DOWN`
cleared them) into a committed stub, and its finger-cancel end is moot but harmless. All kept.

### Phase 51 / 0.1.68 — the marker's own raster (post-v0.1.0)

Soil's Sketchsprout asked for a marker (Greg, 2026-10-08): translucent, over pencil and pen
alike, two strokes darker where they cross, off by undo alone. `StrokeStyle.MARKER` existed
(45 % alpha, butt ends) but landed on the ink image, where its translucency was only as good
as the pixel it shared, and the direct path previewed it with the firmware's opaque needle.
So: `RasterLayer.MARKER`, a third page image drawn over the other two everywhere the page is
seen (`drawRasterLayers`, hence `renderToBitmap`); `RasterLayer.of(MARKER) = MARKER`; the
rubber and the smudge name the graphite image and never see it; the un-layered calls still
mean graphite. The direct path: `DitherFlatten` has one body, `flatten(sheet, graphite, ink,
marker)` (a fourth `Int` on `luma` would clash with the live-graphite `luma`'s JVM signature),
and every public form takes the marker as trailing defaults, so every answer before it is
bit-identical; the marker is coverage, the sheet is not. The live preview draws the **whole**
path so far each event, clipped to the new segment's rect, and **max-merges** it into a third
live mask — the only way a translucent butt-ended pass can be built up an event at a time
without a darker blob at every join — and the mask holds the translucent alpha, so the live
flatten and the bake treat it as they treat ink. A one-sample marker is left to the base's
dab. Gate: Greg's Nomad walk through Sketchsprout (a marker over pencil and ink, crossings
darker, rubber and smudge leave it, undo takes it, export and cover carry it in tone, the
glass shows it as a dither while drawing).

### Phase 52 / 0.1.69 — the marker's ends stay flat

Greg's first marker walk (Soil, 2026-10-08): a notch or a small fan at some strokes' ends. A
butt-capped path with round joins ends however the hand's last samples wobble inside the width —
a stub turning out of the join's disc is a V, a hook is a rounded end. Decision (Greg): keep the
flat ends, trim the wobble. `MarkerTrim` (pure) drops the samples within half the width of either
end; the renderer draws the trimmed path, so the bake and every engine agree. On the direct path
the trimmed end changes as the stroke grows, so the live lay now **rewrites** its layer from where
the end's zone began at the last lay (whole path drawn, the rect replaced) instead of
max-merging — exact by construction, and simpler.


### Phase 53 / 0.1.70 — code review fixes

A review of the engine for Soil (2026-10-08); no new behaviour asked for, each fix the smallest
that keeps the decisions recorded above.

- `getPageRaster` throws `IllegalStateException` when the copy cannot be allocated, rather than
  answering null — null means blank, and a host saving it wrote an empty layer over the art.
- The base's eraser contact starts a fresh sweep (`beginEraseSweep`), as Onyx's always did: the
  last contact's rub pass mask no longer holds this one back. `dropRasters` drops both pass
  masks, so neither survives a page swap.
- A tool change, a mode change or `clearForContentSwap` under an open draw (a lost lift) commits
  the mark as a lost lift does, rather than dropping it.
- `endLostContact`: a lost lift ends a rub (end-of-sweep redraw + `onPenLifted`) and a stylus
  smudge (`endSmudge`) as well as a draw, at the next contact and at the boundaries above — a
  host's undo entry per contact no longer swallows the next one. Ratta calls it at its down.
- `MarkerTrim.dab`: a scrub that never leaves a width-sized patch, or whose trimmed path is under
  a pixel, is drawn as one dab at its middle, never a sliver or nothing.
- `readPageRaster` clips to the layer's image as well as the page, as `copyPageRaster` does.
- Ratta: a direct stroke-page fragment cut by an exclusion rect lays its unlaid tail before the
  bake composites it (no gap on the panel); the marker's live lay rewrites from the first point
  while the start's zone is open (`MarkerTrim.startUnsettled`); a lost lift's lasso trail and
  uncommitted live mark are wiped at the next down, and a new preview or trail clears what the
  last left in the mask.
- Onyx: the stylus smudge reaches the base's sweep (it fell to the SDK path, which ignores it).
- `EbcPanel.close` lets the fd and the mapping go on the display thread, after any drain in its
  ioctl, so a blocked `DISPAREA` never lands on a reused fd number.
- KDoc: `releasePanel` (the panel is re-opened at re-attach), the direct-stroke bake's KDoc back
  on `bakeAfterCommit(stroke)`.

888 tests (444 a variant; 7 new, `MarkerTrimTest`). Gate: Greg's Nomad walk through Soil.

### Penstar engine — 0.1.71 (merged 2026-12-31)

`gpaper-penstar`, for the eNote Mini, from the probe's walk (`probe-penstar/README.md`). First
step, granted by Greg 2026-12-29: the even black pen by the pen service (pen 15), the eraser end
and the side button through the base, the "Ink under" hand-over, tried in the demo. One new core
seam, `committedPoints` (identity elsewhere). Edge bars shrink the claimed area; the
service's one hole goes round all floating chrome (MINI reports no hover, so nothing can be decided
as the pen nears). The lassoes' loop is the service's dashed line, off while a selection is up. With a menu open the host blocks the
whole page (Greg, 2026-12-29: nothing is written then, a tap only closes it, at its lift); the area is
kept meanwhile.

12 new JVM tests. Greg's walk, 2026-12-29: writing, eraser end, side button, widths 3 to 16, tool
changes, the lasso and its drag, a refresh, a popup, leaving and returning, menus, sleep,
smart lasso and scribble: 13 tests, all passed. Greys (tests 14 and 15): previewed live with the
service's two dot patterns, the true grey shown when the hand pauses. They need the panel in mode 7;
Greg sets that per app in the tablet's own settings, with the contrast left at its default (test 16),
and the engine never does (2026-12-29).

**A raster page is painted by us** (Greg, 2026-12-31; 0.1.71, walked in Sketch, tests 14 to 23): pencil, gel pen
and marker as black dots into the panel's ink layer (`InkPanel`), over a window that shows the page as the
same dots (`RasterInk`), so nothing is meant to change at the lift. The module now carries a small C file, as
`gpaper-ratta` does. `DitherFlatten` moved to core, unchanged, so both engines flatten by the one rule.
Limit: the layer can darken the window and never lighten it, so a pale ink over a dark one shows at the
lift. In core, and so on the Supernotes too: `GraphiteGrain`'s landing trim scales with the lead's width.

### The marker's ends and its screen — 0.1.72

Greg, 2026-12-31: a marker's first mark must not shift once the direction is known. The shift was the flat end turning
while the start's zone was open. Tried first with the nib's square kept upright (its corners showed on a diagonal), then
**round at both ends**, which he took, on the Nomad and on MINI. It reverses the flat ends of 0.1.69; `MarkerTrim` is gone, and
the live lay of both engines rewrites the new segment only. In core, so on every device.

On Penstar only, the marker is dithered by `MarkerScreen` rather than blue noise: MINI's panel drives afresh every white
pixel with black on three or four sides, which was the change at the lift. Every other tool, and the marker on the
Supernotes, dithers as before. The demo's raster page has a Marker button, and `--ez markers true` draws a set of them.
Walk: tests 25 to 30, `probe-penstar/README.md`; test 31 in Sketch itself on MINI, passed. Merged 2026-12-31.
