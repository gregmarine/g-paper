package com.symmetricalpalmtree.gpaper.core.geometry

/**
 * The marker's black and white on a panel that refreshes every white pixel with black on three
 * or four of its four sides (Penstar, 0.1.72): a stroke in blue noise is full of those, and
 * changed as it was refreshed at the lift. Here every white pixel of a flat tone has white on
 * two sides or more, and the dots are still single pixels wherever the tone allows.
 *
 * - **Up to two thirds black** (one coat of any shade): cells of 3 × 3, a 2 × 2 white block with a
 *   one-pixel line on two of its sides. The line's five pixels go black one after another,
 *   and only then the blocks. One coat of black is 45 %; four pixels in nine are 44 %.
 * - **Darker** (coats over each other): the same white blocks further apart, one to every 13
 *   pixels, which is 69 % black. Two coats of black are 70 %.
 *
 * What lies between those steps is mixed by [BlueNoise64], a cell or a block at a time.
 */
object MarkerScreen {

    /** Up to this grey the blocks stand 13 pixels apart, above it in cells of 3 × 3. */
    private const val DARK = 87

    /** In a cell, by `y % 3 * 3 + x % 3`: when each pixel goes black; [BLOCK] is the white block. */
    private const val BLOCK = 5
    private val ORDER = intArrayOf(0, 1, 3, 4, BLOCK, BLOCK, 2, BLOCK, BLOCK)

    /** Whether a pixel of [grey] (0 black … 255 white) under the marker is black at page ([x], [y]). */
    fun black(grey: Int, x: Int, y: Int): Boolean {
        if (grey >= 255) return false
        return if (grey > DARK) cell(255 - grey, x, y) else apart(255 - grey, x, y)
    }

    private fun cell(dark: Int, x: Int, y: Int): Boolean {
        val cx = Math.floorDiv(x, 3)
        val cy = Math.floorDiv(y, 3)
        val mx = x - cx * 3
        val my = y - cy * 3
        // Every other cell lies on its side, so that the lines do not read as ruling.
        val order = ORDER[if ((cx + cy) and 1 == 0) my * 3 + mx else mx * 3 + my]
        val step = 255 - BlueNoise64.threshold(cx, cy)
        // Black once dark / 255 passes (order + step / 256) / 9, a block's four pixels as one.
        val from = if (order == BLOCK) BLOCK * 256 + 4 * step else order * 256 + step
        return dark * 9 * 256 > from * 255
    }

    private fun apart(dark: Int, x: Int, y: Int): Boolean {
        // The blocks' corners are where 8x + y is a multiple of 13: steps of (3, 2) and (-2, 3).
        var ox = x
        var oy = y
        when (Math.floorMod(8 * x + y, 13)) {
            0 -> Unit
            1 -> oy--
            8 -> ox--
            9 -> { ox--; oy-- }
            else -> return true
        }
        val step = 255 - BlueNoise64.threshold((3 * ox + 2 * oy) / 13, (3 * oy - 2 * ox) / 13)
        return dark * 13 * 256 > (9 * 256 + 4 * step) * 255
    }
}
