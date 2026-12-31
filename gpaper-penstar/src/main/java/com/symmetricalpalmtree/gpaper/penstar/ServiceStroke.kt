package com.symmetricalpalmtree.gpaper.penstar

import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import kotlin.math.hypot

/**
 * The stroke as the pen service drew it, put in place of the one captured from the
 * MotionEvents.
 *
 * The service smooths the path its own way, so the captured points draw a slightly different
 * line from the ink already on the glass. Its ink is left standing at pen-up (lifting it is a
 * flicker), so what goes underneath must be the same line, or every mark thickens by the
 * difference and then changes at the next refresh. What the service does not report —
 * pressure and time — comes from the nearest captured sample.
 */
internal object ServiceStroke {

    /** How far the two strokes' ends may lie apart and still be the same stroke, in px. */
    const val MATCH_PX = 24f

    /**
     * [raw] is the service's answer: `n`, then `n` × (panel x, panel y, width). [toView] turns
     * a panel position into view coordinates. Answers null when [raw] is not this stroke — it
     * was empty, it is another contact's, or the service stopped inking part way (the side
     * button pressed) — and the captured points stand.
     */
    fun merge(
        raw: FloatArray,
        captured: List<StrokePoint>,
        toView: (panelX: Float, panelY: Float) -> Pair<Float, Float>,
    ): List<StrokePoint>? {
        val n = raw.firstOrNull()?.toInt() ?: 0
        if (n < 1 || raw.size < n * 3 + 1 || captured.isEmpty()) return null
        val xy = List(n) { toView(raw[it * 3 + 1], raw[it * 3 + 2]) }
        if (!near(xy.first(), captured.first()) || !near(xy.last(), captured.last())) return null

        val out = ArrayList<StrokePoint>(n)
        var at = 0
        for ((i, p) in xy.withIndex()) {
            // Forward only, so a stroke that crosses itself keeps its times in order; and
            // only as far as the nearest sample within reach, so it does not jump the loop.
            at = when (i) {
                0 -> 0
                n - 1 -> captured.lastIndex
                else -> nearestAhead(captured, at, p, reach = captured.size / n * 4 + 8)
            }
            val s = captured[at]
            out.add(s.copy(x = p.first, y = p.second))
        }
        return out
    }

    private fun nearestAhead(points: List<StrokePoint>, from: Int, p: Pair<Float, Float>, reach: Int): Int {
        var best = from
        var bestD = Float.MAX_VALUE
        for (i in from..minOf(points.lastIndex, from + reach)) {
            val d = hypot(points[i].x - p.first, points[i].y - p.second)
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    private fun near(a: Pair<Float, Float>, b: StrokePoint): Boolean =
        hypot(a.first - b.x, a.second - b.y) <= MATCH_PX
}
