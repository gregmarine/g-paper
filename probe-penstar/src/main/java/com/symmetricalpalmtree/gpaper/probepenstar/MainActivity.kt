package com.symmetricalpalmtree.gpaper.probepenstar

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

fun describe(e: KeyEvent): String {
    val action = when (e.action) { KeyEvent.ACTION_DOWN -> "down"; KeyEvent.ACTION_UP -> "up"; else -> "${e.action}" }
    return "$action ${KeyEvent.keyCodeToString(e.keyCode)} scan=${e.scanCode} repeat=${e.repeatCount} dev=${e.device?.name}"
}

/**
 * The whole probe on one page: a strip of controls and a read-out above, the writing area below.
 * Everything is worked with the pen — these tablets have no finger touch.
 *
 * The live-ink service is claimed for the writing area only, so the controls never take ink. The
 * page keeps its own copy of every stroke from the MotionEvents and draws it at pen-up; "Keep"
 * says whether the service's ink is then lifted, which is what an engine would do.
 */
class MainActivity : Activity() {
    private lateinit var page: Page
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var modeBefore: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        page = Page(this)
        setContentView(page)
        page.say("hvpen ${if (HvPen.available) "found" else "MISSING"} · eink ${if (Eink.available) "found" else "MISSING"} · mode ${Eink.mode()}")
    }

    override fun onResume() {
        super.onResume()
        KeyService.listener = { e -> main.post { page.say("filter: ${describe(e)}") } }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) page.post { page.claim() } else page.release()
    }

    override fun onPause() {
        page.release()
        KeyService.listener = null
        modeBefore?.let { Eink.setMode(it) }
        modeBefore = null
        super.onPause()
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        page.say("key: ${describe(event)}")
        if (event.action == KeyEvent.ACTION_DOWN) page.pressed(event.keyCode)
        // Kept, as an app of ours would: no volume panel, and Back does not leave. The way out is Exit.
        return true
    }

    private fun setMode(v: String) {
        if (modeBefore == null) modeBefore = Eink.mode()
        Eink.setMode(v)
    }

    /** Runs a panel test off the main thread with the live ink out of the way. */
    private fun panelTest(test: Panel.((String) -> Unit) -> Unit) {
        // Logged, never shown: any redraw of the window sends the system's own frame over ours. The
        // wait lets the tap's redraw reach the panel first.
        val say = { s: String -> Log.i(TAG, s); Unit }
        io.execute {
            Thread.sleep(2000)
            val p = Panel.open(say) ?: return@execute
            try { p.test(say) } finally { p.close() }
        }
    }

    /** Who owns the ink at pen-up: ours replaces the service's, the service's alone, or ours beneath it. */
    private val LIFTED = 0; private val UNDER = 2

    private class Sample(val x: Float, val y: Float, val p: Float)

    private inner class Page(c: Context) : View(c) {
        private val pens = HvPen.PENS
        private val statuses = listOf(0, 1, 4)   // the vendor's own: pen, area eraser, side button
        private val widths = listOf(3, 6, 12, 24, 40)
        private val modes = listOf("7", "8", "9", "12", "13", "14", "15")
        private var pen = 3; private var width = 1; private var color = 1; private var status = 0
        private var live = true; private var over = UNDER; private var areas = 0

        /** Tap the left half of a control to step back, the right half to step on. */
        private inner class Control(val label: () -> String, val act: (Int) -> Unit)
        private val controls = listOf(
            Control({ "Pen ${pens[pen]}" }) { pen = step(pen, it, pens.size); applyPen() },
            Control({ "Width ${widths[width]}" }) { width = step(width, it, widths.size); applyPen() },
            Control({ "Colour $color" }) { color = 1 + step(color - 1, it, 5); applyPen() },
            Control({ "Status ${statuses[status]}" }) { status = step(status, it, statuses.size); applyPen() },
            Control({ "Live ${if (live) "on" else "off"}" }) { live = !live; applyPen() },
            Control({ "Ink ${listOf("lifted", "kept", "under")[over]}" }) { over = step(over, it, 3) },
            Control({ listOf("One area", "One + hole", "Two areas")[areas] }) { release(); areas = step(areas, it, 3); claim() },
            Control({ "Mode ${Eink.mode()}" }) { d -> val i = modes.indexOf(Eink.mode()); setMode(modes[step(if (i < 0) 0 else i, d, modes.size)]); say("mode ${Eink.mode()} ${Eink.names[Eink.mode()]}") },
            Control({ "Panel info" }) { panelTest { readBack(it) } },
            Control({ "Ink square" }) { panelTest { inkSquare(it) } },
            // Sent again every two seconds, since the system puts its own frame back when left alone.
            Control({ "Grey bands" }) { panelTest { repeat(10) { _ -> greyBands(it); Thread.sleep(2000) } } },
            Control({ "Chart ${if (chart) "on" else "off"}" }) { chart = !chart },
            Control({ "Clear" }) { HvPen.reset(); image?.eraseColor(Color.WHITE); seen.clear(); log.clear(); pressure = "" },
            Control({ "Exit" }) { finish() },
        )
        private fun step(i: Int, d: Int, n: Int) = (i + d + n) % n

        private val cols = 5; private val rowH = 92f
        private val writeTop get() = (rowH * ((controls.size + cols - 1) / cols) + LOG_LINES * 30f + 90f).roundToInt()
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeCap = Paint.Cap.ROUND }
        private val line = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 26f }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 21f }
        private var image: Bitmap? = null
        private val log = ArrayDeque<String>()
        private var pressure = ""
        private var chart = false

        /** The log's lines look alike from one press to the next; the count cannot be missed. */
        private var presses = 0; private var lastKey = 0
        fun pressed(code: Int) { presses++; lastKey = code; invalidate(0, 0, getWidth(), writeTop) }

        fun say(s: String) {
            Log.i(TAG, s)
            log.addLast(s); while (log.size > LOG_LINES) log.removeFirst()
            invalidate(0, 0, getWidth(), writeTop)
        }

        // ---- live ink -------------------------------------------------------------------------

        private inner class Area(val screen: Rect) {
            val listener = HvPen.Listener { pts -> post { heard(pts) } }
            val handle = HvPen.claim(HvPen.toPanel(screen, this@Page.height), listener)
        }
        private val claimed = mutableListOf<Area>()

        private fun writing() = Rect(0, writeTop, getWidth(), height)
        private fun hole() = writing().let { Rect(it.centerX() - 200, it.centerY() - 150, it.centerX() + 200, it.centerY() + 150) }
        private fun halves() = writing().let { listOf(Rect(it.left, it.top, it.right, it.centerY() - 60), Rect(it.left, it.centerY() + 60, it.right, it.bottom)) }

        fun claim() {
            if (claimed.isNotEmpty() || getWidth() == 0 || !HvPen.available) return
            (if (areas == 2) halves() else listOf(writing())).mapTo(claimed) { Area(it) }
            if (areas == 1) claimed.forEach { HvPen.hole(it.handle, HvPen.toPanel(hole(), height)) }
            Log.i(TAG, "claimed ${claimed.map { it.handle }} for ${claimed.map { it.screen }}")
            applyPen()
        }

        fun release() {
            if (claimed.isEmpty()) return
            HvPen.reset()
            claimed.forEach { HvPen.enable(it.handle, false); HvPen.release(it.handle, it.listener) }
            claimed.clear()
        }

        private fun applyPen() {
            for (a in claimed) {
                HvPen.pen(a.handle, pens[pen]); HvPen.width(a.handle, widths[width])
                HvPen.color(a.handle, color); HvPen.status(a.handle, statuses[status])
                HvPen.active(a.handle, live); HvPen.enable(a.handle, live)
            }
            Log.i(TAG, "pen=${pens[pen]} width=${widths[width]} colour=$color status=${statuses[status]} live=$live")
        }

        /** The service's own account of the stroke, against ours: same place, how many points, what widths. */
        private fun heard(p: FloatArray) {
            val n = p.firstOrNull()?.toInt() ?: 0
            if (n <= 0 || p.size < n * 3 + 1) { say("service stroke: ${p.size} floats, n=$n"); return }
            val w = (0 until n).map { p[it * 3 + 3] }
            if (over == UNDER) under(p, n)
            say("service: $n pts, width ${w.min()}–${w.max()}, first (${p[1]}, ${p[2]}), ours ${firstPoint} ($lastCount pts)")
        }

        /**
         * The service's own points and widths drawn into the page while its ink still stands over them:
         * nothing to lift at pen-up, so nothing to flash, and the page has the stroke when a refresh comes.
         */
        private fun under(p: FloatArray, n: Int) {
            val c = Canvas(image ?: return); val box = Rect()
            fun x(i: Int) = p[i * 3 + 2]
            fun y(i: Int) = height - p[i * 3 + 1]
            ink.color = Color.BLACK
            for (i in 0 until n) {
                val j = maxOf(0, i - 1); ink.strokeWidth = maxOf(1f, p[i * 3 + 3])
                c.drawLine(x(j), y(j), x(i), y(i), ink)
                val m = ink.strokeWidth.toInt() + 2
                val at = Rect(x(i).toInt() - m, y(i).toInt() - m, x(i).toInt() + m, y(i).toInt() + m)
                if (i == 0) box.set(at) else box.union(at)
            }
            invalidate(box)
        }

        // ---- the pen --------------------------------------------------------------------------

        private val stroke = mutableListOf<Sample>()
        private val seen = sortedSetOf<Float>()
        private var firstPoint = ""; private var lastCount = 0
        private var pressed: Pair<Int, Int>? = null
        private var tools = sortedSetOf<String>(); private var tilt = 0f; private var maxTilt = 0f
        private var t0 = 0L; private var hoverSaid = 0L

        private fun tool(e: MotionEvent) = when (val t = e.getToolType(0)) {
            MotionEvent.TOOL_TYPE_STYLUS -> "stylus"; MotionEvent.TOOL_TYPE_ERASER -> "eraser"
            MotionEvent.TOOL_TYPE_FINGER -> "finger"; else -> "tool $t"
        } + if (e.buttonState != 0) "+button ${e.buttonState}" else ""

        private fun controlAt(x: Float, y: Float): Pair<Int, Int>? {
            val i = (y / rowH).toInt() * cols + (x / (getWidth() / cols.toFloat())).toInt()
            if (y < 0 || i !in controls.indices) return null
            val cw = getWidth() / cols.toFloat()
            return i to if (x % cw < cw / 2) -1 else 1
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                pressed = controlAt(e.x, e.y)
                if (pressed == null) {
                    stroke.clear(); tools.clear(); maxTilt = 0f; t0 = e.eventTime
                    HvPen.overlay(true)
                }
            }
            pressed?.let { (i, _) ->
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    controlAt(e.x, e.y)?.let { (j, d) -> if (j == i) { controls[i].act(d); invalidate() } }
                    pressed = null
                }
                return true
            }
            for (h in 0 until e.historySize) add(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalPressure(h), e.getHistoricalAxisValue(MotionEvent.AXIS_TILT, h))
            add(e.x, e.y, e.pressure, e.getAxisValue(MotionEvent.AXIS_TILT))
            tools.add(tool(e))
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) finishStroke(e)
            return true
        }

        private fun add(x: Float, y: Float, p: Float, t: Float) {
            stroke.add(Sample(x, y, p)); if (p > 0f) seen.add(p)
            tilt = t; maxTilt = maxOf(maxTilt, abs(t))
        }

        private fun finishStroke(e: MotionEvent) {
            val erasing = tools.any { it.startsWith("eraser") }
            // Kept: the service's ink stands alone, so what the eye sees at pen-up is only its doing.
            if (over == LIFTED) image?.let { b ->
                val c = Canvas(b)
                ink.color = if (erasing) Color.WHITE else Color.BLACK
                for (i in 1 until stroke.size) {
                    val a = stroke[i - 1]; val z = stroke[i]
                    ink.strokeWidth = if (erasing) 40f else maxOf(1.5f, widths[width] * z.p)
                    c.drawLine(a.x, a.y, z.x, z.y, ink)
                }
            }
            val ms = maxOf(1, e.eventTime - t0)
            firstPoint = stroke.first().let { "(${it.x}, ${it.y})" }; lastCount = stroke.size
            // The finest gap between two pressures ever seen, as a count of levels over the full range.
            val gap = seen.zipWithNext { a, b -> b - a }.filter { it > 1e-6f }.minOrNull()
            pressure = "pressure: ${seen.size} different values, ${seen.firstOrNull()} to ${seen.lastOrNull()}; finest step = 1/${gap?.let { (1 / it).roundToInt() }}"
            say("stroke: ${stroke.size} pts in $ms ms (${stroke.size * 1000 / ms}/s) $tools tilt max $maxTilt")
            Log.i(TAG, pressure)
            // Lift the service's ink only once ours is on the window.
            if (over == LIFTED) invalidate()
            if (over == LIFTED) postOnAnimation { post { HvPen.reset(); HvPen.overlay(false) } }
        }

        override fun onHoverEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_HOVER_MOVE || e.eventTime - hoverSaid > 2000) {
                hoverSaid = e.eventTime
                say("hover ${MotionEvent.actionToString(e.action)} ${tool(e)} distance ${e.getAxisValue(MotionEvent.AXIS_DISTANCE)}")
            }
            return true
        }

        override fun onGenericMotionEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS || e.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE)
                say("pen ${MotionEvent.actionToString(e.action)} button ${e.actionButton} state ${e.buttonState}")
            return super.onGenericMotionEvent(e)
        }

        // ---- drawing --------------------------------------------------------------------------

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.WHITE)
            if (presses > 0) {
                c.drawText("Press $presses", getWidth() - 262f, rowH * 2 + 40f, text)
                c.drawText("code $lastKey", getWidth() - 262f, rowH * 2 + 76f, text)
            }
            image?.let { b ->
                c.save(); c.clipRect(writing()); c.drawBitmap(b, 0f, 0f, null); c.restore()
            }
            // Android's own sixteen greys, black at the top, over the left half: what the panel's bytes are read against.
            if (chart) for (i in 0..15) {
                val h = (height - writeTop) / 16f; val v = i * 17
                val g = Paint().apply { color = Color.rgb(v, v, v) }
                c.drawRect(0f, writeTop + i * h, getWidth() / 2f, writeTop + (i + 1) * h, g)
            }
            val cw = getWidth() / cols.toFloat()
            controls.forEachIndexed { i, k ->
                val x = i % cols * cw; val y = i / cols * rowH
                c.drawRect(x + 4, y + 4, x + cw - 4, y + rowH - 4, line)
                c.drawText(k.label(), x + 18, y + 56, text)
            }
            var y = rowH * ((controls.size + cols - 1) / cols) + 30
            c.drawText(pressure, 12f, y, small)
            for (s in log) { y += 30; c.drawText(s, 12f, y, small) }
            c.drawLine(0f, writeTop.toFloat(), getWidth().toFloat(), writeTop.toFloat(), line)
            when (areas) {
                1 -> c.drawRect(hole(), line)
                2 -> halves().forEach { c.drawRect(it, line) }
            }
        }
    }

    private companion object { const val LOG_LINES = 8 }
}
