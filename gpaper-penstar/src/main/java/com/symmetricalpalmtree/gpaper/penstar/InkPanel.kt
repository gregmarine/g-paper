package com.symmetricalpalmtree.gpaper.penstar

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The syscalls [InkPanel] makes. Failures come back as `-errno`. */
internal object PanelNative {
    const val O_RDWR = 2
    const val O_CLOEXEC = 0x80000

    val available: Boolean = try {
        System.loadLibrary("gpaper_penstar")
        true
    } catch (t: Throwable) {
        Log.w("GPaperPenstar", "no panel library", t)
        false
    }

    @JvmStatic external fun open(path: String, flags: Int): Int
    @JvmStatic external fun close(fd: Int): Int
    @JvmStatic external fun ioctl(fd: Int, req: Long, buf: ByteBuffer?): Int
    @JvmStatic external fun mmap(fd: Int, len: Long, off: Long): ByteBuffer?
    @JvmStatic external fun munmap(buf: ByteBuffer, len: Long): Int
    @JvmStatic external fun lastErrno(): Int
    @JvmStatic external fun strerror(err: Int): String
}

/**
 * The upright screen against the panel's ink layer, which lies as its frames do and **not** as
 * the pen service's areas ([PanelMap]): layer x is screen y, layer y runs against screen x.
 */
internal object InkLayer {
    /** [screen] in the layer, on a layer [height] rows high. */
    fun of(screen: Box, height: Int) =
        Box(screen.top, height - screen.right, screen.bottom, height - screen.left)

    /** Layer row [row] of a block [w] across and [h] down, given row by row as the screen reads. */
    fun row(block: ByteArray, w: Int, h: Int, row: Int, into: ByteArray) {
        var i = w - 1 - row
        for (y in 0 until h) { into[y] = block[i]; i += w }
    }
}

/**
 * The panel's ink layer (`/dev/ebc`), which the pen service draws in and which shows over the
 * window at once. Rockchip's driver; the calls are the two the service itself makes for every
 * segment, and what they do is recorded in `probe-penstar/README.md`.
 *
 * A layer pixel is [BLACK] or [NOTHING]: it can darken what the window shows, never lighten it.
 *
 * **On [HvPen.io] only**, all of it: the layer is shared with the service, and one queue keeps
 * our writes, its resets and the closing of the mapping in the order they were asked for.
 */
internal class InkPanel private constructor(
    private val fd: Int, private val map: ByteBuffer, private val width: Int, private val height: Int,
) {
    companion object {
        private const val TAG = "GPaperPenstar"
        const val BLACK: Byte = 0
        const val NOTHING: Byte = -1

        private const val GET_INFO = 0x7002L
        private const val GET_INK = 0x7006L
        private const val SEND_INK = 0x7007L
        private const val GET_FORMAT = 0x7010L
        private const val MAP_LEN = 0x1900000L
        private const val INK_AT = 4 * (5 shl 20)
        private const val MODE_OVERLAY = 1

        private fun info(): ByteBuffer = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN)

        /** Null unless the driver is there and is exactly the one that was walked. */
        fun open(screenWidth: Int, screenHeight: Int): InkPanel? {
            if (!PanelNative.available) return null
            val fd = PanelNative.open("/dev/ebc", PanelNative.O_RDWR or PanelNative.O_CLOEXEC)
            if (fd < 0) { Log.w(TAG, "panel: ${PanelNative.strerror(-fd)}"); return null }
            val b = info()
            val f = info()
            val asWalked = PanelNative.ioctl(fd, GET_INFO, b) >= 0 && PanelNative.ioctl(fd, GET_FORMAT, f) >= 0 &&
                f.getInt(0) == 1 && b.getInt(8) == screenWidth && b.getInt(12) == screenHeight &&
                INK_AT + screenWidth.toLong() * screenHeight <= MAP_LEN
            val map = if (asWalked) PanelNative.mmap(fd, MAP_LEN, 0) else null
            if (map == null) {
                Log.w(TAG, "panel: not the one that was walked (${b.getInt(12)}x${b.getInt(8)}, format ${f.getInt(0)})")
                PanelNative.close(fd)
                return null
            }
            return InkPanel(fd, map, screenHeight, screenWidth)
        }
    }

    private var dirty: Box? = null
    private var row = ByteArray(0)
    private val arg = info()

    /** Put a block, [BLACK] or [NOTHING] row by row, at [at] on the screen. Shown by [show]. */
    fun put(at: Box, block: ByteArray) {
        val w = at.right - at.left
        val h = at.bottom - at.top
        val to = InkLayer.of(at, height)
        if (to.left < 0 || to.top < 0 || to.right > width || to.bottom > height) return
        if (row.size < h) row = ByteArray(h)
        for (y in 0 until w) {
            InkLayer.row(block, w, h, y, row)
            map.position(INK_AT + (to.top + y) * width + to.left)
            map.put(row, 0, h)
        }
        dirty = dirty?.union(to) ?: to
    }

    /** Put everything written since the last call on the glass. */
    fun show() {
        val d = dirty ?: return
        dirty = null
        var r = PanelNative.ioctl(fd, GET_INK, arg)
        if (r >= 0) {
            if (arg.getInt(0) != INK_AT) { Log.w(TAG, "panel: the ink layer moved to ${arg.getInt(0)}"); return }
            arg.putInt(4, MODE_OVERLAY)
            // The driver works in eights along a row.
            arg.putInt(20, d.left and 7.inv()); arg.putInt(24, d.top)
            arg.putInt(28, ((d.right + 7) and 7.inv()).coerceAtMost(width)); arg.putInt(32, d.bottom)
            r = PanelNative.ioctl(fd, SEND_INK, arg)
        }
        if (r < 0) Log.w(TAG, "panel: ${PanelNative.strerror(-r)}")
    }

    /** Empty the layer. The service's reset, sent after it, is what takes it off the glass. */
    fun wipe() {
        dirty = null
        val blank = ByteArray(width) { NOTHING }
        for (y in 0 until height) { map.position(INK_AT + y * width); map.put(blank) }
    }

    fun close() {
        PanelNative.munmap(map, MAP_LEN)
        PanelNative.close(fd)
    }
}
