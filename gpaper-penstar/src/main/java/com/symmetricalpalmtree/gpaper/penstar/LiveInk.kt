package com.symmetricalpalmtree.gpaper.penstar

/**
 * What the pen service can ink with, live. It has no greys, only two dot patterns over black
 * (read from its library, `gray256_to_gray2_fix`), so a grey pen is previewed with the nearest
 * and the window shows the true one once the hand pauses.
 *
 * [code] is the service's own colour number; the vendor's note app sends all three on the N10mini.
 */
internal enum class LiveInk(val code: Int) {
    BLACK(1),

    /** Every other pixel. */
    HALF(3),

    /** One pixel in four. */
    QUARTER(4);

    companion object {
        /** Midway between solid black and the look of [HALF]. */
        private const val BLACK_MAX = 0x44

        /** Midway between the looks of [HALF] and [QUARTER]. */
        private const val HALF_MAX = 0xA0

        /** Paler than this is as good as white, which no pattern of black can preview. */
        private const val QUARTER_MAX = 0xEE

        /** The nearest preview of an opaque [argb]; null where the window has to draw it. */
        fun of(argb: Int): LiveInk? {
            if (argb ushr 24 != 0xFF) return null
            val luma = (299 * (argb shr 16 and 0xFF) + 587 * (argb shr 8 and 0xFF) + 114 * (argb and 0xFF)) / 1000
            return when {
                luma <= BLACK_MAX -> BLACK
                luma <= HALF_MAX -> HALF
                luma <= QUARTER_MAX -> QUARTER
                else -> null
            }
        }
    }
}
