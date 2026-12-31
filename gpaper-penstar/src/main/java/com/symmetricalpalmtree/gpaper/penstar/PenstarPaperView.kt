package com.symmetricalpalmtree.gpaper.penstar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.ViewTreeObserver
import com.symmetricalpalmtree.gpaper.core.PageMode
import com.symmetricalpalmtree.gpaper.core.RasterLayer
import com.symmetricalpalmtree.gpaper.core.RasterPatch
import com.symmetricalpalmtree.gpaper.core.Tool
import com.symmetricalpalmtree.gpaper.core.canvas.CanvasPaperView
import com.symmetricalpalmtree.gpaper.core.canvas.PencilInk
import com.symmetricalpalmtree.gpaper.core.geometry.GraphiteGrain
import com.symmetricalpalmtree.gpaper.core.model.Bounds
import com.symmetricalpalmtree.gpaper.core.model.OrientedBox
import com.symmetricalpalmtree.gpaper.core.model.Stroke
import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import com.symmetricalpalmtree.gpaper.core.model.StrokeStyle
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * The Penstar engine: the firmware's pen service ([HvPen]) paints the live ink, the shared
 * base does everything else.
 *
 * **Ink under** is the one idea here (walked on the eNote Mini, 2026-12-29). At pen-up the
 * service's ink is left standing and the same stroke is drawn into the window beneath it, so
 * nothing on the glass changes. Lifting the ink after every stroke flickers; leaving it alone
 * with nothing beneath loses it at the next full refresh. Two rules follow:
 *
 * 1. **The kept stroke is the service's own** ([ServiceStroke]). It arrives 2–22 ms after the
 *    lift, so the lift itself is held back for it ([held]), at most [ANSWER_WAIT_MS]. Every
 *    call that reads or changes the page, or the pen, lets a held lift through first
 *    ([settle]) — the stroke is never late from a host's point of view.
 * 2. **The standing ink is lifted only when the page changes under it** — an erase, an undo, a
 *    page turn, chrome opening over it — and then only after the frame that shows the change
 *    ([liftSoon]), never under a stroke in progress.
 *
 * The service is used for [StrokeStyle.PEN] at the widths it is known to take. Any other pen is
 * drawn live in the window by the base, which is slower and exact. Black ink is the mark that
 * bakes. A **grey** is not: the service only has dot patterns ([LiveInk]), so its ink is lifted
 * to show the window's true grey — when the hand pauses, never stroke by stroke, which flickers.
 *
 * **A raster page is painted by us** (walked 2026-12-31), every pen of it, into the panel's ink
 * layer that the service draws in: our own marks as black dots, over a window that shows the
 * page as the same dots ([RasterInk], [InkPanel]). It is Ink under again, but exact, so there
 * is no answer to wait for and no grey to swap in. The service's area stays claimed and off.
 *
 * The lassoes' loop is the service's too: it has a dashed line of its own, which the vendor's
 * note app uses for the same two tools. It is nobody's ink, so it is lifted at every pen-up.
 *
 * The side button and the eraser end need nothing here: the service inks for neither, and the
 * base erases with both.
 */
internal class PenstarPaperView(context: Context) : CanvasPaperView(context) {

    private companion object {
        const val TAG = "GPaperPenstar"

        /** The longest a lift waits for the service's stroke; measured, it takes 2–22 ms. */
        const val ANSWER_WAIT_MS = 60L

        /** The hand has paused: long enough not to fall between two strokes of a word. */
        const val GREY_PAUSE_MS = 700L
    }

    override val engineId: String get() = PenstarEngine.ENGINE_ID

    /** The window draws the live stroke only where the service is not. */
    override val rendersLiveStrokes: Boolean get() = !contactLive && !painting

    /** Likewise a lasso's loop. */
    override val rendersLiveTrail: Boolean get() = !contactLive

    // ── The claimed area ─────────────────────────────────────────────────────

    /** One claim on the service, with what it was last told, so nothing is said twice. */
    private inner class Claim(var screen: Box, var plan: AreaPlan, val screenHeight: Int) {
        val listener: HvPen.Listener = HvPen.Listener { raw -> post { if (claim === this) heard(raw) } }

        /** The service's answer to the claim, which comes on [HvPen.io]; 0 until then, and if refused. */
        @Volatile
        var handle: Long = 0L
            private set
        var width = 0
        var inking: Boolean? = null
        var loop: Boolean? = null
        var ink: LiveInk? = null

        fun open() {
            val panel = PanelMap.toPanel(screen, screenHeight)
            HvPen.io {
                val h = claim(panel, listener)
                if (h == 0L) Log.w(TAG, "the pen service gave no area; ink is drawn in the window")
                else armPen(h)
                handle = h
            }
        }

        /** A call about this area, once it has its handle; nothing if the service refused it. */
        fun tell(call: HvPen.(Long) -> Unit) = HvPen.io { if (handle != 0L) call(handle) }
    }

    private var claim: Claim? = null

    /** The area has to be claimed afresh, but a stroke is in it. */
    private var claimStale = false

    private val location = IntArray(2)

    private fun Rect.toBox() = Box(left, top, right, bottom)

    /** Claim the area as the view, the host's chrome and the screen now are. Idempotent. */
    private fun claimArea() {
        if (gone || width == 0 || height == 0 || !isAttachedToWindow) return
        if (inkingNow) { claimStale = true; return }
        claimStale = false
        val screen = display ?: return
        // The mapping onto the panel is proven upright only; any other way the window draws.
        if (screen.rotation != Surface.ROTATION_0) { releaseArea(); return }
        @Suppress("DEPRECATION")
        val metrics = DisplayMetrics().also { screen.getRealMetrics(it) }
        getLocationOnScreen(location)
        val (x, y) = location
        val visible = Box(0, 0, width, height)
            .intersect(Box(0, 0, metrics.widthPixels, metrics.heightPixels).offset(-x, -y))
        val plan = AreaPlan.of(visible ?: Box(0, 0, 0, 0), exclusionRects.map { it.toBox() })
        val now = claim
        // The host may block the whole page, a menu open over it. The area is claimed and kept
        // all the same, switched off ([sync]): claiming it as the menu closes would cost the
        // first strokes, and a page that wakes up blocked would never have it at all.
        val wanted = plan.area?.offset(x, y) ?: visible?.let { now?.screen ?: it.offset(x, y) }
        if (now != null && now.screen == wanted && now.plan == plan) { sync(); return }
        if (wanted == null) { releaseArea(); return }
        if (now != null && now.screenHeight == metrics.heightPixels) {
            // Moved, not claimed afresh: letting go of an area costs the service half a second.
            now.plan = plan
            if (now.screen != wanted) {
                now.screen = wanted
                val panel = PanelMap.toPanel(wanted, now.screenHeight)
                now.tell { setArea(it, panel) }
            }
            Log.i(TAG, "moved to $wanted, hole ${plan.hole}")
        } else {
            releaseArea()
            claim = Claim(wanted, plan, metrics.heightPixels).also { it.open() }
            Log.i(TAG, "claimed $wanted, hole ${plan.hole}")
        }
        val hole = plan.hole?.let { PanelMap.toPanel(it.offset(x, y), metrics.heightPixels) }
        claim?.tell { setHole(it, hole) }
        sync()
    }

    /** Give the area up, taking the service's ink with it: what it shows is in the window too. */
    private fun releaseArea() {
        val old = claim ?: return
        claim = null
        dropStandingInk()
        closePanel()
        old.tell { setInking(it, false); release(it, old.listener) }
    }

    /** Whether the service has a mark for the pen in hand. */
    private fun serviceCanDraw(): Boolean =
        !paintsRaster && penStyle == StrokeStyle.PEN && penWidth.roundToInt() in HvPen.WIDTHS && LiveInk.of(penColor) != null

    /**
     * Tell the service about the pen, where that has changed.
     *
     * It must be right **before** the pen lands: the service starts drawing with the contact,
     * and this device reports no hover to warn of one. So while a selection is up the service
     * is off altogether — the next contact may be a drag of it — and a new loop drawn then is
     * the window's.
     */
    private fun sync() {
        val c = claim ?: return
        if (paintsRaster) openPanel(c)
        val loop = tool == Tool.LASSO || tool == Tool.LASSO_ERASER
        val inking = c.plan.area != null &&
            if (loop) !hasActiveSelection else tool == Tool.PEN && serviceCanDraw()
        // Never on under a pen already down: it would join in part way. The lift asks again.
        if (inking && c.inking != true && isPenDown) return
        if (inking && c.loop != loop) { c.loop = loop; c.tell { setLoop(it, loop) } }
        val ink = if (loop) LiveInk.BLACK else LiveInk.of(penColor)
        if (inking && ink != null && c.ink != ink) { c.ink = ink; c.tell { setInk(it, ink) } }
        if (inking && !loop) {
            val w = penWidth.roundToInt()
            if (c.width != w) { c.width = w; c.tell { setWidth(it, w) } }
        }
        if (c.inking != inking) { c.inking = inking; c.tell { setInking(it, inking) } }
    }

    // ── The standing ink ─────────────────────────────────────────────────────

    /** Ink of the service's is, or may be, on the glass. */
    private var standing = false

    /** The page changed while a stroke was in progress; lift when it ends. */
    private var liftWanted = false
    private var liftPosted = false

    /** Set around the redraw that only adds the stroke just written. */
    private var adding = false

    /** Some of the standing ink is a preview, not the mark that baked. */
    private var greyStanding = false
    private val greyRunnable = Runnable { liftSoon() }

    private val liftRunnable = Runnable {
        liftPosted = false
        if (inkingNow) liftWanted = true else dropStandingInk()
    }

    /** Lift the service's ink once the window has shown what is under it. */
    private fun liftSoon() {
        if (!standing) return
        if (inkingNow) { liftWanted = true; return }
        liftWanted = false
        if (liftPosted) return
        liftPosted = true
        // The frame is drawn between these two.
        postOnAnimation { post(liftRunnable) }
    }

    private fun dropStandingInk() {
        liftWanted = false
        if (!standing) return
        standing = false
        greyStanding = false
        removeCallbacks(greyRunnable)
        HvPen.io { panel?.wipe(); reset(); setOverlay(false) }
    }

    override fun redrawCommitted() {
        // A page arrives in several calls, and its dots are worth making once.
        if (paintsRaster && raster.stale && width > 0 && height > 0) {
            if (!rebuildPosted) { rebuildPosted = true; post(rebuildRunnable) }
            return
        }
        super.redrawCommitted()
        if (!adding) liftSoon()
    }

    override fun bakeAfterCommit() {
        contactCommitted = true
        adding = true
        try { super.bakeAfterCommit() } finally { adding = false }
    }

    override fun onGestureStrokeConsumed() {
        super.onGestureStrokeConsumed()
        liftSoon()
    }

    /** Host chrome is about to show over the page, and the service's ink would lie on it. */
    override fun releaseRender() = liftSoon()

    // ── A raster page, painted by us ─────────────────────────────────────────

    /** The panel would not open, so the window draws a raster page's live ink, and in grey. */
    private var panelRefused = false
    private val paintsRaster: Boolean get() = pageMode == PageMode.RASTER && !panelRefused

    /** Touched on [HvPen.io] only. */
    private var panel: InkPanel? = null

    /** The main thread's side of it: which claim it was opened for, and whether it is open. */
    private var panelFor: Claim? = null
    private var panelOpen = false

    private fun openPanel(c: Claim) {
        if (panelFor === c) return
        panelFor = c
        val screenWidth = resources.displayMetrics.widthPixels
        HvPen.io {
            val opened = InkPanel.open(screenWidth, c.screenHeight)
            panel = opened
            post {
                if (panelFor !== c) return@post
                panelOpen = opened != null
                if (!panelOpen) { panelRefused = true; sync(); redrawCommitted() }
            }
        }
    }

    private fun closePanel() {
        if (panelFor == null) return
        panelFor = null
        panelOpen = false
        HvPen.io { panel?.close(); panel = null }
    }

    private val raster = RasterInk(object : RasterInk.Page {
        override val width get() = rasterPageWidth
        override val height get() = rasterPageHeight
        override fun image(layer: RasterLayer) = rasterFor(layer)
        override fun imageToWrite(layer: RasterLayer) = rasterForWrite(layer)
        override fun sheet() = sheetFor()
        override fun drawPencil(canvas: Canvas, grain: GraphiteGrain.Grain, ink: PencilInk, width: Float) =
            drawPencilGrain(canvas, grain, 0, ink, width)
        override fun drawPen(canvas: Canvas, points: List<StrokePoint>, color: Int, width: Float) =
            drawPenInk(canvas, points, color, width)
        override fun drawMarker(canvas: Canvas, points: List<StrokePoint>, color: Int, width: Float) =
            drawMarkerInk(canvas, points, color, width)
    })

    private var rebuildPosted = false
    private val rebuildRunnable = Runnable {
        rebuildPosted = false
        if (paintsRaster && raster.stale) {
            val t = System.nanoTime()
            raster.rebuild()
            Log.i(TAG, "page as dots in ${(System.nanoTime() - t) / 1_000_000} ms")
        }
        redrawCommitted()
    }

    override fun onRasterPixelsChanged(rect: Rect?) { if (paintsRaster) raster.changed(rect) }

    override fun drawRasterLayers(canvas: Canvas, forDisplay: Boolean) {
        if (forDisplay && paintsRaster) raster.draw(canvas) else super.drawRasterLayers(canvas, forDisplay)
    }

    /** We are painting this contact. */
    private var painting = false

    /** Blocks on their way to the panel; the last of a queue shows them all. */
    private val blocks = AtomicInteger()

    /** How this contact went, for the log: calls, time in them, how far behind the pen. */
    private var paints = 0
    private var paintNs = 0L
    private var paintMaxNs = 0L
    private var behindMs = 0L

    private fun startsPainting(event: MotionEvent): Boolean =
        panelOpen && paintsRaster && tool == Tool.PEN && claim?.inking == false &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS &&
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) == 0 &&
            exclusionRects.none { it.contains(event.x.toInt(), event.y.toInt()) }

    /** [r] of the page, as it is with the mark under the pen, into the ink layer. */
    private fun paint(r: Rect) {
        if (!r.intersect(0, 0, minOf(width, rasterPageWidth), minOf(height, rasterPageHeight))) return
        val block = raster.flatten(r)
        val w = r.width()
        // The layer lies over the host's chrome as well as over the page.
        for (e in exclusionRects) {
            val o = Rect(e)
            if (!o.intersect(r)) continue
            for (y in o.top until o.bottom) {
                val at = (y - r.top) * w - r.left
                block.fill(InkPanel.NOTHING, at + o.left, at + o.right)
            }
        }
        val at = r.toBox().offset(location[0], location[1])
        blocks.incrementAndGet()
        HvPen.io {
            panel?.put(at, block)
            if (blocks.decrementAndGet() == 0) panel?.show()
        }
    }

    override fun onLiveStrokeExtended(points: List<StrokePoint>) {
        if (!painting) return
        val t = System.nanoTime()
        val r = raster.extend(points, if (points.isEmpty()) 0 else pendingStrokeSeed())
        if (!r.isEmpty) paint(r)
        val ns = System.nanoTime() - t
        paints++; paintNs += ns; paintMaxNs = maxOf(paintMaxNs, ns)
        points.lastOrNull()?.let { behindMs += SystemClock.uptimeMillis() - it.timeMillis }
    }

    override fun bakeCapturedStroke(stroke: Stroke, dirty: List<Rect>): Boolean =
        painting && raster.bake(stroke, dirty) { paint(it) }

    private fun startPainting(event: MotionEvent) {
        painting = true
        standing = true
        paints = 0; paintNs = 0; paintMaxNs = 0; behindMs = 0
        getLocationOnScreen(location)
        raster.begin(RasterLayer.of(penStyle), penWidth, penColor, pencilInk(penColor))
        // Every sample as it comes, not once a frame.
        requestUnbufferedDispatch(event)
        HvPen.io { setOverlay(true) }
    }

    private fun endPainting() {
        painting = false
        raster.drop()
        val n = maxOf(1, paints)
        Log.i(TAG, "painted $paints times, ${paintNs / n / 1000} µs each, ${paintMaxNs / 1000} at most, ${behindMs / n} ms behind the pen")
    }

    // ── The contact ──────────────────────────────────────────────────────────

    /** Ink is going onto the glass over the window, whoever puts it there. */
    private val inkingNow: Boolean get() = contactLive || painting

    /** The service is painting this contact. Stays true while its lift is [held]. */
    private var contactLive = false

    /** What it is painting is a lasso's loop, not a stroke. */
    private var contactLoop = false
    private var contactCommitted = false

    /** The window is drawing this contact, but the service may have drawn in it as well. */
    private var contactStray = false

    /** The lift, waiting for the service to say what it drew. */
    private var held: MotionEvent? = null

    /** What it said, as it came: panel coordinates. */
    private var answer: FloatArray? = null

    private val settleRunnable = Runnable {
        Log.i(TAG, "no stroke from the pen service in $ANSWER_WAIT_MS ms; kept as captured")
        settle()
    }

    private fun heard(raw: FloatArray) {
        if (!contactLive) return
        answer = raw
        settle()
    }

    /** Let a held lift through, committing its stroke. */
    private fun settle() {
        val lift = held ?: return
        held = null
        removeCallbacks(settleRunnable)
        try { super.onTouchEvent(lift) } finally { lift.recycle() }
        endContact()
    }

    private fun endContact() {
        if (painting) {
            endPainting()
            if (liftWanted || !contactCommitted) liftSoon()
            if (claimStale) claimArea() else sync()
            return
        }
        if (!contactLive) {
            if (contactStray) { contactStray = false; standing = true; liftSoon() }
            else if (greyStanding) postDelayed(greyRunnable, GREY_PAUSE_MS)
            if (claimStale) claimArea() else sync()
            return
        }
        contactLive = false
        answer = null
        // Ink on the glass that belongs to no stroke: a loop, a cancelled contact, a gesture.
        if (liftWanted || !contactCommitted) liftSoon()
        else if (greyStanding) postDelayed(greyRunnable, GREY_PAUSE_MS)
        if (claimStale) claimArea() else sync()
    }

    override fun committedPoints(captured: List<StrokePoint>): List<StrokePoint> {
        val c = claim ?: return captured
        val raw = answer?.takeIf { contactLive } ?: return captured
        getLocationOnScreen(location)
        val (dx, dy) = location
        return ServiceStroke.merge(raw, captured) { px, py ->
            PanelMap.screenX(py) - dx to PanelMap.screenY(px, c.screenHeight) - dy
        } ?: captured
    }

    private fun startsLive(event: MotionEvent): Boolean {
        val c = claim ?: return false
        val x = event.x.toInt()
        val y = event.y.toInt()
        return serviceAwake(event) && c.plan.inks(x, y) && exclusionRects.none { it.contains(x, y) }
    }

    /** The service answers to this contact: on, and the nib with no button held. */
    private fun serviceAwake(event: MotionEvent): Boolean =
        claim?.let { it.handle != 0L && it.inking == true } == true &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS &&
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) == 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        stylusOnly(event)?.let { only -> try { return onTouchEvent(only) } finally { only.recycle() } }
        val type = event.getToolType(0)
        if (type != MotionEvent.TOOL_TYPE_STYLUS && type != MotionEvent.TOOL_TYPE_ERASER) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settle()
                removeCallbacks(greyRunnable)
                // A contact whose lift never came: its mark first, under its own state.
                if (inkingNow) { endLostContact(); endContact() }
                answer = null
                contactCommitted = false
                contactLive = startsLive(event)
                contactLoop = contactLive && tool != Tool.PEN
                contactStray = !contactLive && serviceAwake(event)
                if (!contactLive && startsPainting(event)) startPainting(event)
                if (contactLive) {
                    standing = true
                    // An ink that is not exactly black bakes paler than it was previewed.
                    if (!contactLoop && penColor and 0xFFFFFF != 0) greyStanding = true
                    HvPen.io { setOverlay(true) }
                }
            }
            MotionEvent.ACTION_UP -> if (contactLive && !contactLoop && answer == null) {
                held = MotionEvent.obtain(event)
                postDelayed(settleRunnable, ANSWER_WAIT_MS)
                return true
            }
        }
        val handled = super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) endContact()
        return handled
    }

    // ── The pen and the chrome ───────────────────────────────────────────────

    override var tool: Tool
        get() = super.tool
        set(value) { settle(); super.tool = value; sync() }

    override var penColor: Int
        get() = super.penColor
        set(value) { settle(); super.penColor = value; sync() }

    override var penWidth: Float
        get() = super.penWidth
        set(value) { settle(); super.penWidth = value; sync() }

    override var penStyle: StrokeStyle
        get() = super.penStyle
        set(value) { settle(); super.penStyle = value; sync() }

    override var pageMode: PageMode
        get() = super.pageMode
        set(value) { settle(); super.pageMode = value; sync() }

    override fun setExclusionRects(rects: List<Rect>) {
        if (rects == exclusionRects) return
        settle()
        super.setExclusionRects(rects)
        liftSoon()
        if (claim != null) claimArea()
    }

    // A selection coming or going turns the lasso's loop off or on (see [sync]).

    override fun clearSelection() { super.clearSelection(); sync() }
    override fun setSelection(strokeIds: Set<String>, contentIds: Set<String>, bounds: Bounds) {
        super.setSelection(strokeIds, contentIds, bounds)
        sync()
    }
    override fun beginTransform(contentId: String, box: OrientedBox, aspectLocked: Boolean, minSizePx: Float) {
        super.beginTransform(contentId, box, aspectLocked, minSizePx)
        sync()
    }
    override fun endTransform() { super.endTransform(); sync() }

    // ── The page: a held lift goes first ─────────────────────────────────────

    override fun loadStrokes(strokes: List<Stroke>) { settle(); super.loadStrokes(strokes) }
    override fun addStrokes(strokes: List<Stroke>) { settle(); super.addStrokes(strokes) }
    override fun removeStrokes(ids: Collection<String>) { settle(); super.removeStrokes(ids) }
    override fun clear() { settle(); super.clear() }
    override fun clearForContentSwap() { settle(); super.clearForContentSwap() }
    override fun renderToBitmap(): Bitmap? { settle(); return super.renderToBitmap() }

    /** Callable from any thread; only the main one can let the lift through. */
    override fun getStrokes(): List<Stroke> {
        if (Looper.myLooper() == Looper.getMainLooper()) settle()
        return super.getStrokes()
    }

    override fun loadPageRaster(layer: RasterLayer, bitmap: Bitmap?) { settle(); super.loadPageRaster(layer, bitmap) }
    override fun getPageRaster(layer: RasterLayer): Bitmap? { settle(); return super.getPageRaster(layer) }
    override fun copyPageRaster(layer: RasterLayer, rect: Rect): Bitmap? { settle(); return super.copyPageRaster(layer, rect) }
    override fun readPageRaster(layer: RasterLayer, rect: Rect): RasterPatch? { settle(); return super.readPageRaster(layer, rect) }
    override fun swapPageRaster(layer: RasterLayer, patches: List<RasterPatch>) { settle(); super.swapPageRaster(layer, patches) }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    /** [release] was called: a claim still posted must not take the pen back. */
    private var gone = false

    /** End any contact and let the service go. The page in the window has everything. */
    private fun letGo() {
        settle()
        if (inkingNow) { endLostContact(); endContact() }
        releaseArea()
    }

    /** The view can be moved without being resized, and nothing else says so. */
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { if (claim != null) claimArea() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Posted: the window's place on the screen is not settled inside a layout pass.
        post { if (hasWindowFocus()) claimArea() }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // The system drops the area under its own popups, so a gain always claims afresh.
        if (hasWindowFocus) post { if (hasWindowFocus()) claimArea() } else letGo()
    }

    override fun resumeDrawing() {
        super.resumeDrawing()
        claimArea()
    }

    override fun releaseForHandoff() {
        letGo()
        super.releaseForHandoff()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        letGo()
        super.onDetachedFromWindow()
    }

    override fun release() {
        gone = true
        letGo()
        super.release()
    }
}
