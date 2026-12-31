package com.symmetricalpalmtree.gpaper.penstar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import com.symmetricalpalmtree.gpaper.core.RasterLayer
import com.symmetricalpalmtree.gpaper.core.canvas.PencilInk
import com.symmetricalpalmtree.gpaper.core.geometry.DitherFlatten
import com.symmetricalpalmtree.gpaper.core.geometry.GraphiteGrain
import com.symmetricalpalmtree.gpaper.core.geometry.MarkerTrim
import com.symmetricalpalmtree.gpaper.core.model.Stroke
import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import kotlin.math.ceil
import kotlin.math.floor

/**
 * A raster page as black dots, and the mark under the pen as the same dots.
 *
 * The panel's ink layer holds black or nothing, so what is drawn live is a dither. The window
 * shows the page through the very same dither ([DitherFlatten]), so when a mark lands beneath
 * its own live ink not one pixel differs. Only what is **shown** is dots: the page images, and
 * so covers and exports, keep their greys.
 *
 * The mark is built once, in [mask], and that is also what is laid into the page ([bake]). The
 * method is the Supernote engine's; what differs is everything about how it reaches the glass.
 */
internal class RasterInk(private val page: Page) {

    /** What this needs of the view, whose own members are protected. */
    interface Page {
        val width: Int
        val height: Int
        fun image(layer: RasterLayer): Bitmap?
        fun imageToWrite(layer: RasterLayer): Bitmap?
        fun sheet(): Bitmap?
        fun drawPencil(canvas: Canvas, grain: GraphiteGrain.Grain, ink: PencilInk, width: Float)
        fun drawPen(canvas: Canvas, points: List<StrokePoint>, color: Int, width: Float)
        fun drawMarker(canvas: Canvas, points: List<StrokePoint>, color: Int, width: Float)
    }

    // ── The page as dots ─────────────────────────────────────────────────────

    private var dots: Bitmap? = null
    private var outOfDate = true
    private val black = Paint().apply { color = Color.BLACK; isFilterBitmap = false }

    /** The dots are not the page's, and only [rebuild] will do. */
    val stale: Boolean
        get() = outOfDate || dots?.let { it.width != page.width || it.height != page.height } ?: true

    /** The page changed over [rect], or altogether. */
    fun changed(rect: Rect?) {
        if (rect == null) outOfDate = true
        else if (!stale) dots?.let { redo(it, rect) }
    }

    /** A new bitmap each time: the window may still be showing the old page from the last one. */
    fun rebuild() {
        if (page.width <= 0 || page.height <= 0) return
        val b = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ALPHA_8)
        redo(b, Rect(0, 0, b.width, b.height))
        dots = b
        outOfDate = false
    }

    fun draw(canvas: Canvas) {
        if (stale) rebuild()
        dots?.let { canvas.drawBitmap(it, 0f, 0f, black) }
    }

    private fun redo(b: Bitmap, rect: Rect) {
        val r = Rect(rect)
        if (!r.intersect(0, 0, b.width, b.height)) return
        val w = r.width()
        val rows = (BAND_PX / w).coerceAtLeast(1)
        val band = Rect(r)
        while (band.top < r.bottom) {
            band.bottom = minOf(band.top + rows, r.bottom)
            val shown = flatten(band)
            val px = pixels(0, shown.size)
            for (i in shown.indices) px[i] = if (shown[i] == InkPanel.BLACK) Color.BLACK else 0
            b.setPixels(px, 0, w, band.left, band.top, w, band.height())
            band.top = band.bottom
        }
    }

    /** [r] as the panel's ink layer holds it, the mark under the pen included. [r] is on the page. */
    fun flatten(r: Rect): ByteArray {
        val w = r.width()
        val h = r.height()
        val out = ByteArray(w * h)
        val has = BooleanArray(RasterLayer.entries.size)
        for (layer in RasterLayer.entries) {
            val live = layer == this.layer && Rect.intersects(r, laid)
            has[layer.ordinal] = read(page.image(layer), r, 1 + layer.ordinal, zero = live) || live
            if (live) overlay(r, scratch[1 + layer.ordinal])
        }
        val hasSheet = read(page.sheet(), r, 0, zero = false)
        fun px(layer: RasterLayer) = scratch[1 + layer.ordinal]
        DitherFlatten.band(
            px(RasterLayer.GRAPHITE), has[RasterLayer.GRAPHITE.ordinal], px(RasterLayer.INK), has[RasterLayer.INK.ordinal],
            r.left, r.top, w, h, out, 0, w, InkPanel.BLACK, InkPanel.NOTHING, false,
            scratch[0], hasSheet, px(RasterLayer.MARKER), has[RasterLayer.MARKER.ordinal],
            screenMarker = true,
        )
        return out
    }

    /** The mark under the pen over [into], a page image's pixels for [r]: what [bake] will leave there. */
    private fun overlay(r: Rect, into: IntArray) {
        val w = r.width()
        for (y in 0 until r.height()) {
            val m = (r.top + y) * maskW + r.left
            for (x in 0 until w) {
                val a = mask[m + x].toInt() and 0xFF
                if (a != 0) into[y * w + x] = DitherFlatten.srcOver(into[y * w + x], color, a)
            }
        }
    }

    // ── Scratch ──────────────────────────────────────────────────────────────

    /** The sheet, then the three page images; [0] doubles as the place for a result. */
    private val scratch = Array(1 + RasterLayer.entries.size) { IntArray(0) }

    private fun pixels(i: Int, n: Int): IntArray {
        if (scratch[i].size < n) scratch[i] = IntArray(n)
        return scratch[i]
    }

    /** [from]'s pixels for [r]; false, and nothing written unless [zero], where there is no image. */
    private fun read(from: Bitmap?, r: Rect, i: Int, zero: Boolean): Boolean {
        val n = r.width() * r.height()
        val into = pixels(i, n)
        val part = Rect(r)
        val any = from != null && part.intersect(0, 0, from.width, from.height)
        if (if (any) part != r else zero) into.fill(0, 0, n)
        if (any) from!!.getPixels(into, (part.top - r.top) * r.width() + part.left - r.left, r.width(),
            part.left, part.top, part.width(), part.height())
        return any
    }

    private var stamp: Bitmap? = null

    // ── The mark under the pen ───────────────────────────────────────────────

    /** The mark's own alpha, page-sized; zero everywhere outside [laid]. */
    private var mask = ByteArray(0)
    private var maskW = 0
    private var maskH = 0
    private val laid = Rect()

    private var layer: RasterLayer? = null
    private var width = 0f
    private var color = 0
    private var pencil: PencilInk? = null
    private var sweep: GraphiteGrain.Sweep? = null

    /** Samples already in [mask]. */
    private var seen = 0

    /** What is laid is a first guess, the sweep being too young to decide; it is taken back whole. */
    private var guess = false
    private var markerStable = 0

    /** A contact begins. [pencil] is the ink a pencil lays, and is unused by the other two. */
    fun begin(layer: RasterLayer, width: Float, color: Int, pencil: PencilInk) {
        if (maskW != page.width || maskH != page.height) {
            maskW = page.width; maskH = page.height
            mask = ByteArray(maskW * maskH)
            laid.setEmpty()
        }
        drop()
        this.layer = layer
        this.width = width
        this.color = if (layer == RasterLayer.GRAPHITE) pencil.color else color
        this.pencil = pencil
    }

    /** Forget the mark; answers where it had been laid. */
    fun drop(): Rect {
        val was = Rect(laid)
        for (y in was.top until was.bottom) mask.fill(0, y * maskW + was.left, y * maskW + was.right)
        laid.setEmpty()
        sweep = null
        seen = 0
        guess = false
        markerStable = 0
        return was
    }

    /** The mark is [points] now, the last call's and more. Answers where it changed, if anywhere. */
    fun extend(points: List<StrokePoint>, seed: Int): Rect {
        // Fewer than before: the last ones were let go of, and this is another mark.
        val changed = if (points.size < seen) drop() else Rect()
        if (points.size > seen) changed.include(when (layer) {
            RasterLayer.GRAPHITE -> extendPencil(points, seed)
            RasterLayer.INK -> layPen(points)
            RasterLayer.MARKER -> layMarker(points)
            null -> Rect()
        })
        seen = points.size
        return changed
    }

    private fun begun(seed: Int) = sweep
        ?: GraphiteGrain.begin(width, seed, pencil!!.density).also { sweep = it }

    private fun extendPencil(points: List<StrokePoint>, seed: Int): Rect {
        val s = begun(seed)
        val grain = s.extend(points)
        if (grain.count == 0 && s.count > 0) return Rect()
        val changed = if (guess) drop().also { sweep = s } else Rect()
        if (grain.count > 0) return changed.include(layGrain(grain))
        // The whole of it each time, while it is this short: something has to be under the nib.
        guess = true
        return changed.include(layGrain(GraphiteGrain.of(points, width, seed, density = pencil!!.density)))
    }

    /**
     * Lay the finished mark into its page image; false when there is none of it here to lay.
     * [show] hears where it still differs from what [extend] showed, once it is in the page.
     */
    fun bake(stroke: Stroke, dirty: List<Rect>, show: (Rect) -> Unit): Boolean {
        val layer = layer ?: return false
        if (layer != RasterLayer.of(stroke.style)) return false
        // A dab of the marker is not the beginning of any path, and was never laid.
        if (layer == RasterLayer.MARKER && stroke.points.size < 2) return false
        val target = page.imageToWrite(layer) ?: return false
        val changed = Rect()
        if (layer == RasterLayer.GRAPHITE) {
            val s = begun(stroke.id.hashCode())
            if (guess) changed.include(drop())
            changed.include(layGrain(s.finish(stroke.points)))
        } else {
            changed.include(extend(stroke.points, 0))
        }
        for (r in dirty) blend(target, r)
        drop()
        if (!changed.isEmpty) show(changed)
        return true
    }

    /** A mark's runs overlap, so each pixel leaves the mask as it lands. */
    private fun blend(target: Bitmap, dirty: Rect) {
        val r = Rect(dirty)
        if (!r.intersect(laid) || !r.intersect(0, 0, target.width, target.height)) return
        val w = r.width()
        val px = pixels(0, w * r.height())
        target.getPixels(px, 0, w, r.left, r.top, w, r.height())
        overlay(r, px)
        target.setPixels(px, 0, w, r.left, r.top, w, r.height())
        for (y in r.top until r.bottom) mask.fill(0, y * maskW + r.left, y * maskW + r.right)
    }

    private fun layGrain(grain: GraphiteGrain.Grain): Rect {
        val r = bounds(grain.count, GraphiteGrain.fleckPx(GraphiteGrain.LEVELS - 1, width), { grain.xy[it * 2] }, { grain.xy[it * 2 + 1] })
        return lay(r, replace = false) { page.drawPencil(it, grain, pencil!!, width) }
    }

    private fun bounds(points: List<StrokePoint>) = bounds(points.size, width, { points[it].x }, { points[it].y })

    /** Only what is new: the caps are round, so the pieces join as one path would. */
    private fun layPen(points: List<StrokePoint>): Rect {
        val new = points.subList((seen - 1).coerceAtLeast(0), points.size)
        return lay(bounds(new), replace = false) { page.drawPen(it, new, color, width) }
    }

    /** All of it, over the part that can have changed: two translucent pieces would show their join. */
    private fun layMarker(points: List<StrokePoint>): Rect {
        if (points.size < 2) return Rect()
        val open = MarkerTrim.startUnsettled(points, width / 2)
        val stable = MarkerTrim.stableIndex(points, width / 2)
        val from = if (open) 0 else minOf((seen - 1).coerceAtLeast(0), markerStable, stable)
        markerStable = if (open) 0 else stable
        return lay(bounds(points.subList(from.coerceIn(0, points.size - 1), points.size)), replace = true) {
            page.drawMarker(it, points, color, width)
        }
    }

    private inline fun bounds(n: Int, across: Float, x: (Int) -> Float, y: (Int) -> Float): Rect {
        if (n == 0) return Rect()
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0 until n) {
            l = minOf(l, x(i)); r = maxOf(r, x(i)); t = minOf(t, y(i)); b = maxOf(b, y(i))
        }
        val pad = ceil(across / 2).toInt() + 2
        return Rect(floor(l).toInt() - pad, floor(t).toInt() - pad, ceil(r).toInt() + pad, ceil(b).toInt() + pad)
    }

    /** Draw into [mask] over [at], in place of what is there or on top of it. */
    private inline fun lay(at: Rect, replace: Boolean, draw: (Canvas) -> Unit): Rect {
        if (at.isEmpty || !at.intersect(0, 0, maskW, maskH)) return Rect()
        val w = at.width()
        val h = at.height()
        val s = stamp?.takeIf { it.width >= w && it.height >= h }
            ?: Bitmap.createBitmap(maxOf(w, stamp?.width ?: 0), maxOf(h, stamp?.height ?: 0), Bitmap.Config.ARGB_8888).also { stamp = it }
        val c = Canvas(s)
        c.clipRect(0, 0, w, h)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.translate(-at.left.toFloat(), -at.top.toFloat())
        draw(c)
        val px = pixels(0, w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val m = (at.top + y) * maskW + at.left
            for (x in 0 until w) {
                val a = px[y * w + x] ushr 24
                if (replace) mask[m + x] = a.toByte()
                else if (a != 0) mask[m + x] = (a + (mask[m + x].toInt() and 0xFF) * (255 - a) / 255).toByte()
            }
        }
        laid.include(at)
        return at
    }

    private fun Rect.include(r: Rect): Rect { if (!r.isEmpty) union(r); return this }

    private companion object {
        /** Pixels flattened at a time, to bound the scratch. */
        const val BAND_PX = 1 shl 18
    }
}
