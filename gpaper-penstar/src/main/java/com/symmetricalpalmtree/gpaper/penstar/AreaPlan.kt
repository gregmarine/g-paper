package com.symmetricalpalmtree.gpaper.penstar

/** A pixel rect without Android, so the planning below is tested on the JVM. */
internal data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val isEmpty: Boolean get() = left >= right || top >= bottom

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    fun intersect(o: Box): Box? =
        Box(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))
            .takeUnless { it.isEmpty }

    fun offset(dx: Int, dy: Int) = Box(left + dx, top + dy, right + dx, bottom + dy)

    /** Squared distance from a point to this rect; 0 inside. */
    fun distanceSq(x: Int, y: Int): Long {
        val dx = maxOf(left - x, 0, x - (right - 1)).toLong()
        val dy = maxOf(top - y, 0, y - (bottom - 1)).toLong()
        return dx * dx + dy * dy
    }
}

/**
 * Fitting the host's exclusion rects to a service that gives one area **one** hole.
 *
 * A bar along an edge is no hole at all — the area is simply made smaller — and that is what
 * most chrome is. Whatever is left floats over the page; of those the service can hold one,
 * so [holeNear] names the one the pen is nearest, and the view asks again as the pen hovers.
 */
internal class AreaPlan private constructor(
    /** Where the pen may ink, or null when nothing is left. View coordinates, as all here. */
    val area: Box?,
    /** The exclusions inside [area] that no trimming could take off. */
    val holes: List<Box>,
) {
    fun holeNear(x: Int, y: Int): Box? = holes.minByOrNull { it.distanceSq(x, y) }

    companion object {
        fun of(view: Box, exclusions: List<Box>): AreaPlan {
            var area = view.takeUnless { it.isEmpty } ?: return AreaPlan(null, emptyList())
            var left = exclusions
            // Taking one bar off can bring another to the edge, so until nothing moves.
            while (true) {
                left = left.filter { it.intersect(area) != null }
                val next = left.firstNotNullOfOrNull { trim(area, it) } ?: break
                if (next.isEmpty) return AreaPlan(null, emptyList())
                area = next
            }
            return AreaPlan(area, left.mapNotNull { it.intersect(area) })
        }

        /** [area] without [bar] when the bar spans one whole side of it; null when it does not. */
        private fun trim(area: Box, bar: Box): Box? {
            val wide = bar.left <= area.left && bar.right >= area.right
            val tall = bar.top <= area.top && bar.bottom >= area.bottom
            return when {
                wide && bar.top <= area.top -> area.copy(top = bar.bottom)
                wide && bar.bottom >= area.bottom -> area.copy(bottom = bar.top)
                tall && bar.left <= area.left -> area.copy(left = bar.right)
                tall && bar.right >= area.right -> area.copy(right = bar.left)
                else -> null
            }
        }
    }
}

/**
 * The portrait screen against the pen service's panel: `x' = H − y`, `y' = x`. Proven at
 * rotation 0 only; the view keeps the service off at any other.
 */
internal object PanelMap {
    fun toPanel(screen: Box, screenHeight: Int) =
        Box(screenHeight - screen.bottom, screen.left, screenHeight - screen.top, screen.right)

    fun screenX(panelY: Float): Float = panelY
    fun screenY(panelX: Float, screenHeight: Int): Float = screenHeight - panelX
}
