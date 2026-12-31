package com.symmetricalpalmtree.gpaper.probepenstar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import com.symmetricalpalmtree.gpaper.core.geometry.Dither
import com.symmetricalpalmtree.gpaper.core.geometry.GraphiteGrain
import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import java.util.concurrent.Executors
import kotlin.math.ceil

/**
 * The live line for g-paper's PENCIL, tried two ways on one page. What is kept is always the real
 * thing, [GraphiteGrain]'s own flecks; what differs is who shows the line under the nib.
 *
 * **B** — the pen service previews with its own pencil (pen 1), and the page takes its place once
 * the hand has paused, as the engine's greys do.
 *
 * **C** — we paint the panel's ink layer ourselves (`/dev/ebc`, 0x7006 and 0x7007), with the very
 * flecks that are kept, dithered to black dots. The window then draws the same dots beneath
 * (`page dots`), so nothing has to change at the lift; `page grey` shows the true greys once the
 * hand pauses instead, to compare. The service's area stays claimed and switched off.
 *
 * Set up from adb, so the person only draws:
 *
 *     am start -n com.symmetricalpalmtree.gpaper.probepenstar/.PencilActivity --ei width 4 --ei ink 1 --ei lead 1
 *     … --es way C --es page dots --ei lead 1
 *
 * `width` and `ink` are the service's (its pen 1 has been seen at 6; 4 and 3 are Greg's yes of
 * 2026-12-31), `lead` the pencil's own width in px.
 */
class PencilActivity : Activity() {
    private lateinit var page: Page
    private val io = Executors.newSingleThreadExecutor()
    private var modeBefore: String? = null

    private var liveWidth = 6; private var ink = 1; private var lead = 1f
    private var paint = false; private var dots = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        page = Page(this)
        setContentView(page)
        take(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent); page.setUp() }

    private fun take(i: Intent) {
        liveWidth = i.getIntExtra("width", liveWidth).also { require(it in WIDTHS) { "width $it is not agreed for this pen" } }
        ink = i.getIntExtra("ink", ink).also { require(it in INKS) { "ink $it is not one the vendor sends" } }
        lead = i.getIntExtra("lead", lead.toInt()).coerceIn(1, 4).toFloat()
        i.getStringExtra("way")?.let { paint = it == "C" }
        i.getStringExtra("page")?.let { dots = it != "grey" }
        Log.i(TAG, "pencil page: ${if (paint) "C dots=$dots" else "B"} width=$liveWidth ink=$ink lead=$lead")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            page.post { page.setUp() }
            // The system moves an unknown app to mode 13 shortly after it opens; greys need 7.
            page.postDelayed({ if (hasWindowFocus()) { if (modeBefore == null) modeBefore = Eink.mode(); Eink.setMode("7"); Log.i(TAG, "mode $modeBefore -> ${Eink.mode()}") } }, 2000)
        } else page.letGo()
    }

    override fun onPause() {
        page.letGo()
        modeBefore?.let { Eink.setMode(it) }
        modeBefore = null
        super.onPause()
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }

    private inner class Page(c: Context) : View(c) {
        private var image: Bitmap? = null
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 34f }
        private val line = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f }
        private val flecks = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        private val listener = HvPen.Listener { raw -> post { heard(raw) } }
        private var handle = 0L

        private fun writing() = Rect(0, STRIP, getWidth(), height)
        private fun clearBox() = Rect(getWidth() - 420, 10, getWidth() - 220, STRIP - 10)
        private fun exitBox() = Rect(getWidth() - 210, 10, getWidth() - 10, STRIP - 10)

        fun setUp() {
            if (getWidth() == 0 || !hasWindowFocus()) return
            invalidate()
            val area = HvPen.toPanel(writing(), height)
            io.execute {
                if (handle == 0L) handle = HvPen.claim(area, listener)
                val h = handle
                if (h == 0L) { Log.w(TAG, "no area"); return@execute }
                HvPen.pen(h, PENCIL); HvPen.width(h, liveWidth); HvPen.color(h, ink); HvPen.status(h, 0)
                HvPen.active(h, !paint); HvPen.enable(h, !paint)
                if (paint && panel == null) panel = Panel.open { s -> Log.i(TAG, s) }
                Log.i(TAG, "claimed $h width=$liveWidth ink=$ink")
            }
        }

        fun letGo() {
            removeCallbacks(show)
            invalidate()
            io.execute {
                val h = handle; handle = 0L
                panel?.close(); panel = null
                if (h != 0L) { HvPen.reset(); HvPen.overlay(false); HvPen.enable(h, false); HvPen.release(h, listener) }
            }
        }

        // ---- a stroke ---------------------------------------------------------------------------

        private val points = ArrayList<StrokePoint>()
        /** A stroke lifted, waiting for the service's own points. */
        private var waiting: List<StrokePoint>? = null
        private val asCaptured = Runnable { waiting?.let { Log.i(TAG, "no answer from the service"); waiting = null; bake(it) } }
        private var down = false
        private var early: FloatArray? = null
        private var button: Rect? = null

        /** The page's pencil in, then the service's ink away. */
        private val show = Runnable {
            invalidate(writing())
            postOnAnimation { post { if (!down) io.execute { if (paint) panel?.wipeInk(); HvPen.reset(); HvPen.overlay(false) } } }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                button = listOf(clearBox(), exitBox()).firstOrNull { it.contains(e.x.toInt(), e.y.toInt()) }
                if (button == null && e.y < STRIP) return false
                if (button == null) {
                    waiting?.let { removeCallbacks(asCaptured); waiting = null; bake(it) }
                    removeCallbacks(show)
                    points.clear(); down = true; early = null
                    // Every sample as it comes, not once a frame.
                    requestUnbufferedDispatch(e)
                    if (paint) live = Live()
                    io.execute { HvPen.overlay(true) }
                }
            }
            button?.let { b ->
                if (e.actionMasked == MotionEvent.ACTION_UP && b.contains(e.x.toInt(), e.y.toInt())) {
                    if (b == exitBox()) finish() else { image?.eraseColor(Color.WHITE); dotted?.eraseColor(Color.WHITE); show.run() }
                }
                return true
            }
            for (i in 0 until e.historySize) add(e.getHistoricalX(i), e.getHistoricalY(i), e.getHistoricalPressure(i), e.getHistoricalEventTime(i))
            add(e.x, e.y, e.pressure, e.eventTime)
            live?.let { l ->
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    down = false; live = null; l.finish()
                } else l.extend()
                return true
            }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                down = false
                val own = points.toList()
                // How softly this pen lands, sample by sample: what the pencil makes of it is the question.
                val from = own.first().timeMillis
                Log.i(TAG, "pressure ${own.size} pts, max %.3f: ".format(own.maxOf { it.pressure }) +
                    own.take(16).joinToString(" ") { "%d:%.3f".format(it.timeMillis - from, it.pressure) })
                waiting = own
                early?.let { early = null; heard(it) } ?: postDelayed(asCaptured, 60)
            }
            return true
        }

        private fun add(x: Float, y: Float, p: Float, t: Long) { points.add(StrokePoint(x = x, y = y, pressure = p, timeMillis = t)) }

        private fun heard(raw: FloatArray) {
            // The answer can beat the lift: kept for it.
            val own = waiting ?: run { if (down) early = raw; return }
            removeCallbacks(asCaptured); waiting = null
            val n = raw.firstOrNull()?.toInt() ?: 0
            if (n < 2 || raw.size < n * 3 + 1) { bake(own); return }
            // The service's path, so nothing moves when the page takes over; the pressure is ours.
            bake(List(n) { i ->
                val s = own[(i.toLong() * (own.size - 1) / (n - 1)).toInt()]
                s.copy(x = raw[i * 3 + 2], y = height - raw[i * 3 + 1])
            })
            io.execute { layout(raw, n) }
        }

        /** The kept mark: the same flecks, sizes and alphas as g-paper's own renderer lays. */
        private fun bake(pts: List<StrokePoint>) {
            val c = Canvas(image ?: return)
            c.clipRect(writing())
            lay(c, GraphiteGrain.of(pts, lead, pts.hashCode()))
            postDelayed(show, PAUSE_MS)
        }

        private fun lay(c: Canvas, grain: GraphiteGrain.Grain) {
            for (level in 0 until GraphiteGrain.LEVELS) {
                flecks.strokeWidth = GraphiteGrain.fleckPx(level, lead)
                flecks.color = Color.argb(ceil(255 * GraphiteGrain.levelAlpha(level)).toInt().coerceAtMost(255), SHADE, SHADE, SHADE)
                for (i in 0 until grain.count) if (grain.level[i] == level) c.drawPoint(grain.xy[i * 2], grain.xy[i * 2 + 1], flecks)
            }
        }

        // ---- way C ------------------------------------------------------------------------------

        @Volatile private var panel: Panel? = null
        private var live: Live? = null
        /** What the window shows under the ink: [image] as black dots, where C keeps dots. */
        private var dotted: Bitmap? = null
        private val pending = Rect()

        /** Show [r] of the ink layer; what piles up behind a busy driver goes as one. */
        private fun send(r: Rect, stats: Live) {
            synchronized(pending) {
                val idle = pending.isEmpty
                pending.union(r)
                if (!idle) return
            }
            io.execute {
                val now = synchronized(pending) { Rect(pending).also { pending.setEmpty() } }
                val t = System.nanoTime()
                val ret = panel?.sendInk(now.left, now.top, now.right, now.bottom) ?: -1
                val us = (System.nanoTime() - t) / 1000
                stats.sends++; stats.sendUs += us; stats.sendMax = maxOf(stats.sendMax, us)
                if (ret < 0) Log.w(TAG, "ink layer send $ret")
            }
        }

        /** One stroke under the pen, swept as g-paper's Supernote engine sweeps it. */
        private inner class Live {
            private val seed = System.nanoTime().toInt()
            private val sweep = GraphiteGrain.begin(lead, seed)
            private val all = Rect()
            private var provisional = Rect()
            /** The page under the provisional lay, as it was. */
            private var under: IntArray? = null
            private var events = 0; private var mainNs = 0L; private var mainMax = 0L
            private var lagMs = 0L; private var lagMax = 0L
            @Volatile var sends = 0; @Volatile var sendUs = 0L; @Volatile var sendMax = 0L

            init { io.execute { HvPen.overlay(true) } }

            fun extend() {
                val t = System.nanoTime()
                val grain = sweep.extend(points)
                if (grain.count > 0) add(grain, back())
                // Too young to decide: shown whole each time, and taken back when it is decided.
                else if (sweep.count == 0) GraphiteGrain.of(points, lead, seed).let { if (it.count > 0) provisional = add(it, back(), keep = true) }
                val ns = System.nanoTime() - t
                events++; mainNs += ns; mainMax = maxOf(mainMax, ns)
                val lag = android.os.SystemClock.uptimeMillis() - points.last().timeMillis
                lagMs += lag; lagMax = maxOf(lagMax, lag)
            }

            /** Take the provisional lay back, from the page as it was before the stroke. Answers where, for the next push. */
            private fun back(): Rect {
                if (provisional.isEmpty) return Rect()
                val old = provisional; provisional = Rect()
                under?.let { image?.setPixels(it, 0, old.width(), old.left, old.top, old.width(), old.height()) }
                return old
            }

            /** Lay [g] and show it, together with [also]; answers where it lies. */
            private fun add(g: GraphiteGrain.Grain, also: Rect, keep: Boolean = false): Rect {
                val r = Rect()
                for (i in 0 until g.count) {
                    val x = g.xy[i * 2].toInt(); val y = g.xy[i * 2 + 1].toInt()
                    if (i == 0) r.set(x - 4, y - 4, x + 5, y + 5) else r.union(Rect(x - 4, y - 4, x + 5, y + 5))
                }
                if (!r.intersect(writing())) r.setEmpty()
                if (keep && !r.isEmpty) under = IntArray(r.width() * r.height()).also { image?.getPixels(it, 0, r.width(), r.left, r.top, r.width(), r.height()) }
                val c = Canvas(image ?: return Rect()); c.clipRect(writing()); lay(c, g)
                val shown = Rect(r).apply { union(also) }
                if (!shown.isEmpty) { push(shown); all.union(shown) }
                return r
            }

            /** [r] of the page as dots, into the ink layer and the bitmap the window will show. */
            private fun push(r: Rect) {
                val w = r.width(); val h = r.height()
                val pix = IntArray(w * h); val black = BooleanArray(w * h)
                image?.getPixels(pix, 0, w, r.left, r.top, w, h)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * w + x
                    black[i] = Dither.black(pix[i] and 0xff, r.left + x, r.top + y)
                    pix[i] = if (black[i]) Color.BLACK else Color.WHITE
                }
                dotted?.setPixels(pix, 0, w, r.left, r.top, w, h)
                panel?.putInk(r.left, r.top, w, h, black)
                send(r, this)
            }

            fun finish() {
                val old = back()
                add(sweep.finish(points), old)
                if (dots) invalidate(all) else postDelayed(show, PAUSE_MS)
                val n = maxOf(1, events)
                postDelayed({ Log.i(TAG, "C stroke: ${points.size} pts, $events events, main ${mainNs / n / 1000} µs avg ${mainMax / 1000} max, " +
                    "behind the pen $lagMs/$n ms, $lagMax max, $sends sends ${sendUs / maxOf(1, sends)} µs avg $sendMax max") }, 300)
            }
        }

        // ---- the ink layer, read only -----------------------------------------------------------

        /** Which way round the ink layer lies: the service's own stroke, looked for under each of the four turns. */
        private fun layout(raw: FloatArray, n: Int) {
            val say = { s: String -> Log.i(TAG, s); Unit }
            val p = Panel.open(say) ?: return
            try {
                val hits = IntArray(4)
                for (i in 0 until n) {
                    val px = raw[i * 3 + 1].toInt(); val py = raw[i * 3 + 2].toInt()
                    val turns = listOf(px to py, p.width - 1 - px to py, px to p.height - 1 - py, p.width - 1 - px to p.height - 1 - py)
                    turns.forEachIndexed { k, (x, y) -> if (p.inked(x, y)) hits[k]++ }
                }
                say("ink layer: of $n points, as the areas ${hits[0]}, x turned ${hits[1]}, y turned ${hits[2]}, both ${hits[3]}")
            } finally { p.close() }
        }

        // ---- drawing ----------------------------------------------------------------------------

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            dotted = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.WHITE)
            (if (paint && dots) dotted else image)?.let { c.drawBitmap(it, 0f, 0f, null) }
            c.drawRect(0f, 0f, getWidth().toFloat(), STRIP.toFloat(), Paint().apply { color = Color.WHITE })
            c.drawLine(0f, STRIP.toFloat(), getWidth().toFloat(), STRIP.toFloat(), line)
            c.drawText(if (paint) "Pencil C · ${if (dots) "dots" else "grey"} · lead ${lead.toInt()}" else "Pencil B · width $liveWidth · ink $ink · lead ${lead.toInt()}", 24f, STRIP / 2f + 12, text)
            for ((b, label) in listOf(clearBox() to "Clear", exitBox() to "Exit")) {
                c.drawRect(b, line); c.drawText(label, b.left + 52f, b.exactCenterY() + 12, text)
            }
        }
    }

    private companion object {
        const val PENCIL = 1
        val WIDTHS = setOf(3, 4, 6)
        val INKS = setOf(1, 3)
        const val STRIP = 120
        /** Sketch's default pencil shade. */
        const val SHADE = 0x50
        /** As long as the engine waits to show its greys. */
        const val PAUSE_MS = 700L
    }
}
