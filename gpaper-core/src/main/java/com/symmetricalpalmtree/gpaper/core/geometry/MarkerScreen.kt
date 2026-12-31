package com.symmetricalpalmtree.gpaper.core.geometry

/**
 * The marker's black and white on a panel that refreshes every white pixel with black on three
 * or four of its four sides (Penstar, 0.1.72): a stroke in blue noise is full of those, and
 * changed as it was refreshed at the lift.
 *
 * Cells of 3 × 3 pixels: a 2 × 2 white block with a one-pixel line on two of its sides. The
 * line's five pixels go black one after another, then the block's four. Up to five pixels in
 * nine no white pixel of a flat tone is shut in, and one coat of any shade is within that
 * (black is 45 %). Coats over each other are darker and do shut some in: whole blocks would
 * not, and are far too coarse.
 *
 * It is one threshold a pixel, so a darker tone holds every black pixel of a lighter one. It
 * has to: a pixel that went back to white under a second coat would need a refresh to show.
 */
object MarkerScreen {

    /** In a cell, by `y % 3 * 3 + x % 3`: the order the pixels go black in. */
    private val ORDER = intArrayOf(0, 1, 3, 4, 5, 8, 2, 7, 6)

    /** Whether a pixel of [grey] (0 black … 255 white) under the marker is black at page ([x], [y]). */
    fun black(grey: Int, x: Int, y: Int): Boolean {
        val cx = Math.floorDiv(x, 3)
        val cy = Math.floorDiv(y, 3)
        val mx = x - cx * 3
        val my = y - cy * 3
        // Every other cell lies on its side, so that the lines do not read as ruling.
        val order = ORDER[if ((cx + cy) and 1 == 0) my * 3 + mx else mx * 3 + my]
        // Black once dark / 255 passes (order + step / 256) / 9; the cells in blue-noise order.
        val step = 255 - BlueNoise64.threshold(cx, cy)
        return (255 - grey) * 9 * 256 > (order * 256 + step) * 255
    }
}
