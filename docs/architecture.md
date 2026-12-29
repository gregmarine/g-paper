# g-paper Architecture

How the library is built and why. The host-facing surface is documented in [api.md](api.md);
this page is for people working on g-paper itself or wanting to understand what the engines do
under the hood.

## Modules

```
gpaper-core    public API + generic Canvas engine     (near-zero deps)
   ▲       ▲
gpaper-onyx  gpaper-ratta                              (each `api`-depends on core)
BOOX adapter Supernote adapter
(Onyx SDK)   (zero deps — direct firmware Binder)

demo           demo app          consumer-smoke   standalone published-artifact consumer
```

Core never depends on the adapters. Adapters register `PaperEngineProvider`s with the `GPaper`
registry explicitly — no ServiceLoader, no reflection, R8-safe. `GPaper.create` picks the
highest-priority engine whose availability probe passes (device modules at priority 100, generic
at 0), once, at creation, logged at `Log.i`. **There is no runtime fallback**: an engine failure
after construction is loud, never a silent swap — a probe that fails at creation time is engine
*selection*, which is the only fall-through that exists.

## One shared base, thin device engines

The central design decision, made against the reference codebase's biggest defect: Notesprout
maintained its Ratta view as a hand-edited copy of its generic view, and the copies drifted.
In g-paper the whole canvas engine lives **once**, in `core/canvas/CanvasPaperView`, and both
device views subclass it:

```
CanvasPaperView (core)         ← the generic engine, and the base class
├── OnyxPaperView (gpaper-onyx)
├── RattaPaperView (gpaper-ratta)
└── PenstarPaperView (gpaper-penstar)
```

The base owns: the stroke model working copy, committed-layer rendering, live-stroke drawing,
eraser sweep + hit testing, template/page geometry, host-content renderers, the pen-activity
gate, exclusion-rect filtering, the **entire selection/drag state machine** (lasso outline
capture, tap-vs-outline classification, selection box, drag with hidden-strokes re-record and
translated drag layer, finger drag/dismiss with palm gating), and the **pen-gesture
recognizer wiring** (smart lasso / scribble erase — detection sits in the single stroke-commit
path, so every engine's capture pipeline gets it for free; the pure geometry gates live in
`geometry/GestureRecognizer`). The reference triplicated that recognizer logic across its
three sibling views; here a consumed gesture funnels through one seam, and each device engine
contributes only its ink retraction: the recognized stroke is already on the panel as live
hardware ink and must be wiped — Onyx via render-off + `handwritingRepaint` + retry at contact
end (frames presented during a live raw contact are withheld), Ratta via the gesture-trace
clear ladder. A smart lasso switches `tool` to `LASSO` through the normal setter, so the
engines' proven tool-boundary handoffs run unchanged, and restores `PEN` when the session's
selection lifecycle ends.

Penstar's answer is the simplest (**Ink under**): its pen service's ink stays on the glass at
pen-up and the same stroke is drawn in the window beneath it, so nothing changes. To be the same
stroke it must be the service's own path, which arrives a few milliseconds after the lift: the
lift is held back for it (60 ms at most) and `committedPoints` puts it in place of the captured
one. The standing ink is lifted only when the page changes under it, after the frame that shows
the change. Pens the service cannot match are drawn live in the window by the base.

Device engines override protected seams only — where the ink pixels come from and how the EPD
panel is handed off. They contribute trail chrome and firmware plumbing, never model logic.
A seam may also be a *number* rather than a behaviour: `rasterEraseRedrawIntervalMs`
(0.1.32) is how often the raster eraser may redraw mid-sweep, which costs a different thing
on every panel — one frame where the engine can repaint a region, far less often where every
redraw is a whole frame handed to a firmware ink daemon — so the cadence is measured per
engine rather than fixed in the base.
`StrokeRenderer` is the single source of truth for committed stroke appearance: live ink is a
per-engine best-effort preview; the baked stroke is the truth, identical on every engine.

`canvas/` is public **only** so the device modules can subclass it. It is never host API; hosts
go through `GPaper.create`.

## Purity split

`model/` and `geometry/` are pure Kotlin — no Android imports — which is what lets the unit
tests (86 as of Phase 9) run on the JVM with no Robolectric: stroke/bounds semantics, erase
narrow phase (segment-to-segment distance, so fast sweeps can't jump strokes between samples),
lasso hit testing (any-point-in-polygon for strokes, polygon-vs-rect for host content), the
pen-gesture recognizer gates (smart-lasso velocity/closure/winding, scribble
diagonal/density/reversals with the jitter filter), and the Ratta grey-threshold ink map.
It also holds the rule for **what a raster change announces** (`geometry/RasterDirty`): the
generous, page-clipped rect a mark of a given width can touch, and since 0.1.33 the run of such
rects a whole polyline is cut into — a bounding box makes a corner-to-corner hairline announce
the entire page, and what a host's before-image costs is the announced area, not the ink's. That
the runs still cover every segment is a property worth proving rather than eyeballing, which is
exactly what being pure buys.
Android bridging lives in `model/AndroidInterop.kt`.

## Rendering model (base engine)

- **Committed layer** — template + host content + baked strokes, recorded into a hardware
  `RenderNode` display list. Re-recorded only when content mutates (commit, erase, load,
  template/renderer change), never per frame; `onDraw` blits it. A software-canvas fallback
  draws the vectors directly (EPD repaint paths run software canvases).
- **Live layer** — the in-progress stroke, drawn in `onDraw` at input rate through the same
  `StrokeRenderer` as the bake.
- Erase and lasso sweeps throttle redraws to 60 ms; nothing re-tessellates per stroke per
  frame.

Input is stylus-only. Finger events are never consumed (host gestures work above the paper),
with one narrow exception: while a lasso selection is active, a single finger can drag it and a
finger tap dismisses it, palm-gated.

**The stylus among fingers (0.1.62).** On a Supernote the pen and a resting hand share one touch
stream, so the pen can be a pointer other than 0 and its down and lift arrive as
`ACTION_POINTER_DOWN` / `ACTION_POINTER_UP`. Every engine's `onTouchEvent` first narrows a
multi-pointer event that holds a stylus pointer to that pointer alone (`MotionEvent.split`), so
the engine sees the pen as if nothing else were on the glass; the fingers of such an event are
dropped. Before this a stroke lifted under a landing palm was never committed and its live ink
was wiped from the panel, with nothing to undo.

**A cancelled mark is kept (0.1.63).** The other half of the same Supernote finding: when a palm
lands mid-stroke the system may end the pen's stream with `ACTION_CANCEL` rather than a lift. The
base used to drop the points on a cancel, and the Ratta engine wiped the live ink from the panel,
so the mark the person had just drawn vanished with nothing to undo. A cancel that arrives once a
real mark is on the glass (`CANCEL_COMMIT_MIN_POINTS`, two points) now commits it exactly as a
lift would; the Ratta engine remembers that the contact committed (`contactCommitted`) and leaves
the panel alone. A cancel at a tap-sized contact still commits nothing.

**A lost lift is a lift (0.1.64).** The third shape of the same finding: the pen's pointer can
vanish from the shared stream when a palm lands, with no up and no cancel at all. A draw contact
still in progress is therefore ended as a lift (`endLostDraw`) when a cancel carried by a
finger's pointer arrives (the system cancelling the pen's gesture), or the next pen contact
begins — never on a finger's down, move or up, since the pen's own stream keeps coming while a
hand rests on the glass (0.1.65); device engines call it before their own bookkeeping for
the new contact, so the old mark bakes under the old contact's state. Since 0.1.70 the same end
covers every contact (`endLostContact`): a rub whose lift was lost gets its end-of-sweep redraw
and its `onPenLifted`, a stylus smudge its `endSmudge`, so a host's undo entry per contact never
swallows the next one; and a tool or mode change, or a `clearForContentSwap`, under an open draw
commits the mark rather than dropping it. The Ratta engine also logs
every contact boundary the window received (`touch:` lines), the record to read when a stroke is
lost.

## The Onyx engine (BOOX)

Live ink is painted by the firmware through the Onyx SDK's raw-drawing pipeline
(`TouchHelper` → `EpdController`); everything else is the base. The ported-and-improved device
knowledge:

- **First-stroke fast-mode pin** — an app-scope handwriting waveform removes the 1–2 s
  first-stroke lag. It is registered with the EPD service *by name, not process*, so it
  survives process death; `OnyxEngine.register` heals leaked state at every process start.
- **Process-global pen ownership** — one view owns the raw pipeline; Android runs the incoming
  screen's open before the outgoing screen's close, so every close checks ownership.
- **Overlay handoffs** — disabling raw rendering does not clear the hardware buffer; every
  content swap runs a render-off → repaint → `handwritingRepaint` → re-arm dance, coalesced
  when several land in one frame. Erase repaints only at gesture end (per-move would flash the
  panel).
- **Withheld frames** — frames presented during a live raw contact never reach the panel, and
  a damage-free pen-up invalidate doesn't repaint. Overlay-chrome changes made at pen-down
  (e.g. tap-away selection dismissal) need an explicit `handwritingRepaint` at contact end plus
  a ~250 ms retry; the lasso trail arms at the first *move* sample, never pen-down.
- **Pen proximity** — BOOX emits no pen-approach signal at all until the SDK's post-input
  master switch is on; with it on, the engine subscribes to the SDK event bus for
  pen-active/deactivate events (enter/leave EMR range) feeding the shared palm gate. The bus is
  the only safe feed: the host-facing callback is Handler-marshalled and a stale backlog can
  re-latch the gate after the real deactivate.
- Live style mapping to the nine firmware styles is device-proven no-restart and
  fast-mode-safe; tilt is captured as 0 on every model (`REPORT_TILT`, 0.1.24). The NoteAir5C's
  lean was measured to be degrees from vertical and drove the pencil's width for Phases 10–11;
  the artist rejected that pencil, so the measurement stays and the policy does not. Unmeasured
  models were always zero (per-device firmware scales, no normalizer).

## The Ratta engine (Supernote)

Live strokes are painted by the firmware's ink daemon on the EPDC overlay, driven by
`SupernoteInk` — a Binder client speaking raw `Parcel` transactions to the firmware service.
No SDK exists; this is why the module has zero dependencies. The firmware returns **no point
data** — points arrive as ordinary MotionEvents, so capture is exactly the base engine's.

- **Deferred bake** — finished strokes enter the model at pen-up, but the visual bake waits
  for a natural boundary (tool switch, chrome, page turn); baking per lift fights the hardware
  (flash + ghosting). The overlay keeps showing firmware ink until the bake clears it.
- **The four overlay laws** — (1) a `clearAll` reconciles nothing without a co-presented app
  frame; (2) clears near pen-lift/pen-down can be eaten by the daemon's stroke-finalization
  window — remedied by a retry ladder (≤450 ms self-heal); (3) the firmware latches pen state
  at contact start, so suppress/disable must be issued from the **hover** stream, before the
  tip lands; (4) the bake handoff must issue `clearAll` *between* recording the committed node
  and invalidating, or the clear pairs with a stale in-flight frame and the just-written ink
  vanishes (found in g-paper — its hosts may present frames at input rate; the reference never
  did).
- **Disable areas are screen-space** and the only "firmware off" switch: complement bands
  around the view plus the host's exclusion rects; re-pushed on every resize.
- **Registration compensation** — the MotionEvent stream lands slightly left of the physical
  tip; a +2 px (Nomad) / +3 px (Manta) shift is applied at input entry, branched on screen size
  because the Manta reports itself as a Nomad in every build property.
- Process-global ink ownership mirrors the Onyx guard; a pen-approach re-arm recovers sessions
  the daemon silently dropped during window transitions.
- **The direct path (Phases 28–42)** — where `/dev/ebc` opens, a raster page (always) and a
  stroke page (`directInk`) are painted by the engine itself: the live mark into a page-sized
  alpha mask, flattened against the page images (raster) or the committed picture kept as an
  image (`committedPage`, stroke), dithered by `DitherFlatten` and written into frame 0; the
  window records the same dither, so the compositor's rewrite is a no-op. `DirectGate` is the
  gate, `CommittedCache` the "is the committed image current" state a redraw consults,
  `PanelClip` cuts every post around the exclusion rects, `TrailSweep` carries the lasso
  trail's dash phase across segments. All four pure, JVM-tested.

## Palm rejection (shared gate)

`isPenActive` = writing ∨ hovering, plus a 350 ms tail — the palm lands before the pen tip, so
proximity must close the gate. Feeds differ per engine (MotionEvent hover on generic/Ratta, the
SDK bus on Onyx) but the gate and its contract live in the base. Hosts gate finger gestures on
it, re-check at finger-up for tap-like gestures, and escrow tap-*actions* for the tail duration
— a palm micro-tap can complete ~190 ms before the pen enters hover range, invisible to any
proximity signal at up-time. Contact size is no substitute: EPD touch panels may report no
contact geometry at all.

## Firmware geometry is captured, not tracked

Anything pushed to firmware in screen coordinates (Onyx limit rect, Ratta disable areas) is a
snapshot — a resize (rotation, insets change) re-pushes it from `onSizeChanged`.

## Testing strategy

- **JVM tests** cover everything pure: geometry, hit tests, model semantics, ink-map
  thresholds. `./gradlew build` runs them.
- **On-device, eyes-on** covers everything else — EPD pen overlays are invisible to screencap,
  and adb input injection can't synthesize stylus tool types, so ink behavior is verified by
  a human on real BOOX/Supernote hardware. Each engine phase carried a device checklist
  (first-stroke latency, styles live+baked, erase handoffs, palm gate, selection, app-switch
  release); the histories live in `PLAN.md`.
