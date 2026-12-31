# probe-penstar — what a Penstar tablet lets an ordinary app do

A from-scratch, dependency-free app (nothing from g-paper), worked entirely with the pen: these
tablets have no finger touch, on purpose. It asks four things before a Penstar engine is designed:
live ink, the pen itself, the panel, and the hardware buttons.

    ./gradlew :probe-penstar:assembleDebug
    adb -s <serial> install -r probe-penstar/build/outputs/apk/debug/probe-penstar-debug.apk
    adb -s <serial> shell am start -n com.symmetricalpalmtree.gpaper.probepenstar/.MainActivity
    adb -s <serial> logcat -s PenstarProbe:I

First device: Penstar eNote Mini (`HANVON` / `N10mini`, Android 14, RK3576, 1404×1872, system 1.00.08).

## Read out of the firmware (eNote Mini, 2026-12-29)

- **Live ink: binder `hvpen`**, token `android.os.IHvPenDrawService`. The vendor policy lets
  `untrusted_app` find it, and the service checks no caller. Codes: 1 claim(l t r b, listener) → handle ·
  2 release · 3 draw area · 4 hole (one per area) · 5 status · 6 pen · 7 width · 8 colour ·
  9 enable · 10 active · 11 orientation · 12 reset · 13 overlay on/off.
- Areas are in **panel** coordinates: `x' = H − y`, `y' = x` from the portrait screen.
- At pen-up the service hands back the stroke: `n`, then `n` × (x, y, width). No pressure, no time.
- The vendor's note app uses pens 1 crayon, 15 pencil and marker, 6 graffiti, 20 and 22 fountain, 2 dip.
- **Panel: `/dev/ebc`**, Rockchip's driver, not Ratta's `HTEINK` one. Requests in `Panel.kt`.
- **Refresh mode: binder `eink`**, property `sys.eink.mode`. 7 part GC16 · 12 A2 · 13 A2 dither · 14 DU.
- The kernel's pen device reports pressure 0–1024, one contact, no tilt axis.

## Measured from the app (`untrusted_app`), no hand on the pen yet

- `hvpen` accepts a claim, a pen, a width, a colour and a hole.
- `/dev/ebc` opens and maps. Info: 1872 × 1404, format 1 (one byte a pixel). The ink layer sits at
  offset 20971520. Ink layer and full frame both send with ret 0. **What the panel showed is
  not yet recorded.**
- The system moves an unknown app to mode 13 (A2 dither) shortly after it opens.

- **Never send an unknown pen number.** The service lives in `system_server` and does not check it.
  Pen 4 (no brush behind it) crashed the whole Android system: SIGSEGV in `SetPenStyle`. The probe
  now sends only the vendor's own 1, 2, 6, 15, 20, 22, and only the vendor's statuses.
- Pressure: raw values up to 1023 with a finest step of 1. The kernel offers 1,024 levels, not 8k.
- Points: about 250 a second, all of them in the MotionEvents, with fractions of a pixel.
- Tilt: always 0.
- The service's stroke starts at the same place as ours to the pixel, but holds different points (its own
  smoothing), and its widths follow the pen's brush: the finest 1.02, up to the width asked for (pen 2: twice it).

### The six pens, by eye (Greg, 2026-12-29; width 6, mode 13, live ink left standing)

Every pen: no visible lag, ink right under the nib, no change at pen-up.

| pen | looks like | pressure | reported width |
|---|---|---|---|
| 1 | pencil | darker, slightly thicker | 1.02–6 |
| 2 | black gel pen | thicker only | to 12.7 — twice the width asked for |
| 6 | black ballpoint, skips when light | more solid, slightly thicker | 1.02–6 |
| 15 | solid pen, even width | none | 6 throughout |
| 20 | between gel and ballpoint, spotty when light; not a fountain pen | more solid, slightly thicker | 1–6 |
| 22 | dip pen: down strokes thinner than strokes to the right | little | 6 throughout |

### Areas and the side button (Greg, 2026-12-29)

- **The hole** (one per area): no ink inside, ink resumes past it, edges exact by eye. The app still gets the whole stroke.
- **Two areas:** both ink normally, but a stroke belongs to the area it starts in. Its live ink does not
  resume in the other area after crossing the gap, in either direction.
- **Side button** (B5 stylus), held or pressed mid-stroke: `BTN_STYLUS`, Android button state 32, with
  `ACTION_BUTTON_PRESS`/`RELEASE`. The tool type stays stylus and the points keep coming. The service treats it as
  its eraser: no live ink, and a stroke under way stops inking at the press. It erased nothing.
- Clicked in the air, about 1 cm up, the button sent nothing at all: it only reports with the nib down.

### The eraser end (Greg, 2026-12-29)

Arrives as its own tool type (eraser, `BTN_TOOL_RUBBER`), with no pressure on the wire. No live ink, and it
erases nothing by itself; the nib writes normally straight after.

### The five side buttons, top to bottom

MINI's own popup (a hold of button 1) names them: Prev Pg, Next Pg, Back, SysMenu, Refresh.

| button | scan | reaches the window as | when | held |
|---|---|---|---|---|
| 1 | 0x254 | `VOLUME_UP`, down and up together | about 0.2 s after release | the system's popup after 0.5 s; nothing to the app |
| 2 | 0x255 | `VOLUME_DOWN`, down and up together | at the press | the same single event, no repeat, no popup |

| 3 | 0x2e8 | `BACK`, down and up together | at release | after 0.5 s the system's full refresh; nothing to the app |
| 4 | 0x256 | nothing (511, the system menu) | the system acts at the press | same as a press |
| 5 | 0x257 | nothing (515, full refresh) | the system acts at the press | same as a press; a quick second press does nothing |

A window that consumes the volume keys gets no volume panel, and one that consumes Back stays put.
What a button does is a code in secure settings `hanvon_usercustomkeyN` (4 = N 6, 5 = N 7). The system keeps the
codes in `isHanvonGlobalCustomKey` and sends the rest to the window in front; the vendor's note app gets its
toolbar button that way (531, not kept), from a map of its own chosen by package name. So 4 and 5 reach us when set
to a code that is not kept: tried with FullScrn (531) on 4 and Undo (519) on 5, and every press arrived, at the press, down
and up together, a hold as one press. The person can set them on MINI's own Quick Button Functions screen, whose Default
tab covers every app but the vendor's notes and readers. By the code, all its Handwriting and Reading choices are passed on. The system acts in `interceptKeyBeforeQueueing` and
then drops the event, and the accessibility filter passes such events by, so a key filter should not get them.

Double presses arrive as two presses. While the popup is up the pen service drops our area; it is claimed again after.

### Refresh and the hand-over at pen-up (Greg, 2026-12-29; pen 15)

- **Kept** (the service's ink alone): a full refresh hides it, and it comes back by itself 5 to 15 s later.
- **Lifted** (ours drawn, then reset and overlay off, every stroke): survives refreshes, nothing lost, but each
  pen-up flickers, and our shape differs a little from the live one.
- **Under** (the service's own points and widths drawn into the page, its ink left standing): no flash, flicker or
  shift at pen-up, fast writing whole, unchanged by a refresh and 20 s after it. **This is the hand-over to use.**
  An injected stroke cannot test it; the service reads the pen itself.

### Drawing to the panel ourselves (Greg, 2026-12-29)

- **Ink square** (our bytes in the ink layer, `/dev/ebc` 0x7006 and 0x7007): on the glass at once, solid black, in the right
  place, still there after 20 s, and the live ink carried on normally beside it.

- **The panel's memory**, read back under a chart Android drew: 5 MiB slots, 0 to 3 the frames, 4 the ink layer. A frame's byte
  holds the grey in its high half (0x00 black, 0xf0 white); the low half belongs to the driver, and a grey written into both
  halves goes wrong from level 8 up. The ink layer is 0x00 black, 0xff nothing. A frame's x runs from the screen's top
  (x = y, y = 1404 - x), the other way round from the pen service's areas.
- **Grey bands** (our bytes as a frame, 0x7000 and 0x7001): reached the glass (first try: levels 0 to 7 right, 8 up wrong as
  above; then all sixteen, smooth, black at the top, in Greg's photo). Sent every 2 s it flashed now and then; slight
  ghosting after. A redraw of any window replaces them, and the system put its own frame back by itself a few seconds later.
- In mode 13 Android's own greys reach the frame as pure black and white dots.
- **In mode 7 (part GC16) Android's own drawing gives real greys**: each band is one or two neighbouring levels lightly mixed,
  and looks smooth. Live ink with Ink under: no lag, no flash or flicker at pen-up, nothing changed by itself in 20 s. So
  greys do not need our own frames; the app asks for the mode through the `eink` binder.

### Found after the walk

- **Status 1 is a dashed loop** (Skia dash 6 on, 12 off), read from the service's own library: the note app sends it for
  its lasso and for its area eraser, colour 1, and calls reset 300 ms after the lift. The probe called it "area eraser".
- **No hover at all**: not one hover event reached an app in the whole walk. Nothing warns of a contact before it lands.
- **Release (2) can take half a second**: the service ends its drawing thread before it answers. Move an area with 3 instead.

- **The note app's own inks** (Greg wrote with each, the log read, 2026-12-29): pencil, ballpoint, brush, pen, dip pen,
  marker; fourteen colours. Live it sends colour 1 for black, 2 for white and 3 for all twelve others: one dot pattern.
  In the service's library 3 is every other pixel black, 4 one pixel in four, 5 as 3.
- **Mode and contrast are kept per app by SystemUI** (`EinkSettingsProvider`): an unknown app gets mode 13 and contrast 5.0
  (`debug.sys.clr_adj_contrast`), the launcher and the note app mode 7, the launcher contrast 0. A `#505050` stroke looked
  black in 13 with 5.0. Both are properties the `eink` binder sets (5), and SystemUI sets them again at every app change.

### The pencil's live line, two ways (Greg, 2026-12-31; `PencilActivity`, lead 1 px, shade #505050)

Drawn by the window, as any pen but the even one is today: "unbearable" lag, in Sketch itself.

- **B, the service's pencil** (pen 1, width 4, ink 1), our flecks shown 0.7 s after the pause: keeps up, looks like pencil,
  darkens with pressure; but at the pause it "flashes badly", with a small change of darkness and texture. The same
  in both refresh modes tried. Width 3 was not tried.
- **C, our own flecks into the ink layer** (0x7006 and 0x7007, the service's area claimed but off), dithered to black dots, the
  window drawing the same dots beneath: keeps up, looks like pencil, darkens with pressure, and **nothing changes at the
  lift or after it**. Greg's own strokes, in a debug build: drawn 3 to 8 ms behind the sample on average, 29 at worst; a send
  0.2 to 0.3 ms.
- **The ink layer lies as the frames do**: (x, y) = (screen y, 1404 - 1 - screen x), both ways round from the service's
  areas. Found by looking for the service's own strokes in it.
- **C is the way (Greg, 2026-12-31), and for all three pens**: "the closest to what you see is what you get is best". Built into
  `gpaper-penstar` for every raster page (`RasterInk`, `InkPanel`), 0.1.71-penstar.2. Injected strokes in Sketch, a debug build: 0.9 to
  1.9 ms an event for the pencil and the gel pen, 2.8 to 3.8 for a 36 px marker, 2 to 4 ms behind the sample.
- **Test 18, Greg's walk of it in Sketch, 2026-12-31**: all three pens keep up and look right; crossings acceptable. Two
  findings, both fixed the same day in 0.1.72: the marker's start shifted a little, and it changed slightly at the lift (below).
- **Test 19, eraser and undo in Sketch, 2026-12-31**: passed. Pencil comes up as he rubs, with a slight but noticeable lag: the ink
  layer cannot lighten, so a rub is shown by the window's own frames. No flashing, nothing left behind by Undo or Redo.
- **Test 20, the stylus smudge in Sketch, 2026-12-31**: passed. "The blending looks really good"; less lag than the eraser, no flash.
- **Test 21, guides and a page template in Sketch, 2026-12-31**: passed on every point.
- **Test 22, page turns, sleep and wake, leaving and returning, 2026-12-31**: passed; the pen is live from the first stroke each time.
- **Test 23, hidden toolbars, copy page and paste ink, 2026-12-31**: passed. The Sketch walk is complete.
- **Test 24, the landing trim on the Nomad, 2026-12-31** (the demo's raster page, leads 1.2 and 4 px): passed. Letters whole, clean
  starts, the pencil he is used to, nothing changes at the lift.
- **Why a marker changed at the lift, 2026-12-31**: not our pixels. Read back 2.5 s after a stroke, the ink layer, the window and the
  panel's frame held the same 11,819 black pixels in the same places. But the system wrote 0xe8 in place of 0xf0 into the
  frame at **every white pixel with black on three or four of its four sides** (5,011 of them, and no others), which looks like the
  panel's own clean-up (`persist.ebook.regaltype` 4), and those are driven afresh. A marker's fine dither is full of them, pencil shading has some, a
  solid pen none. With the marker dithered in 2 x 2 blocks, at the same darkness, the same stroke had 2, and
  the change was gone, but the texture was "much worse" (Greg, test 28). So `MarkerScreen`: single-pixel dots in 3 x 3 cells.
  Its darker tones must keep every black pixel of the lighter ones: a first version did not, and overlaps refreshed (test 29).
- **MINI's pen lands firm**: the first sample of a written stroke reads 0.27 to 0.57, and only light shading starts under 0.1.
- The start of small curved letters was missing in both, and in Sketch: `GraphiteGrain`'s landing trim, not the device. It now
  scales with the lead's width.
- A width of 1404 went to the service once by mistake (a View's own `width`); nothing was drawn with it and nothing
  crashed. The probe refuses anything outside 3 to 80 now.

## Not yet tried

Our own drawing matched to the textured pens (1, 6, 20, 22), with Ink under · pens 20 and 22 wider
than 6 · whether the mode holds after leaving the app and coming back · a full page of Soil's own size and speed.
- **Tests 25 to 30, the marker's start and its lift, 2026-12-31** (the demo; 25 and 26 on the Nomad, the rest on MINI): an upright square
  kept at the start did not shift but showed its corners on a diagonal; round ends passed on both. On `MarkerScreen` a single
  coat "still works perfectly" and does not change at the lift; an overlap refreshes "only slightly", acceptable. The same in every refresh mode.
