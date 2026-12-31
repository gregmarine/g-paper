package com.symmetricalpalmtree.gpaper.probepenstar

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * `/dev/ebc` on a Penstar: Rockchip's ebc driver, not Ratta's. The argument is Rockchip's
 * `ebc_buf_info`, seventeen int32s:
 * offset · epd_mode · height · width · panel_color · win x1 y1 x2 y2 · width_mm · height_mm · …
 * 0x7002, 0x7006, 0x7007 and 0x7010 are the calls the live-ink service itself makes; 0x7000 and
 * 0x7001 are Rockchip's published frame calls and are unproven here until [greyBands] has run.
 */
class Panel private constructor(private val fd: Int, private val map: ByteBuffer, val width: Int, val height: Int, private val format: Int) {
    companion object {
        private const val GET_BUFFER = 0x7000L
        private const val SEND_BUFFER = 0x7001L
        private const val GET_INFO = 0x7002L
        private const val GET_OSD = 0x7006L
        private const val SEND_OSD = 0x7007L
        private const val GET_FORMAT = 0x7010L
        private const val MAP_LEN = 0x1900000L   // what the live-ink service maps
        private const val WORDS = 17
        private const val SLOT = 5 shl 20
        private const val INK_SLOT = 4
        private const val MODE_OVERLAY = 1
        private const val MODE_PART_GC16 = 7

        private fun info(): ByteBuffer = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN)
        private fun words(b: ByteBuffer) = (0 until WORDS).joinToString(" ") { b.getInt(it * 4).toString() }

        /** Opens and maps; every step's outcome goes to [say]. */
        fun open(say: (String) -> Unit): Panel? {
            val fd = Native.open("/dev/ebc", Native.O_RDWR or Native.O_CLOEXEC)
            if (fd < 0) { say("open /dev/ebc: ${Native.strerror(-fd)}"); return null }
            val b = info()
            val r = Native.ioctl(fd, GET_INFO, b)
            val f = info()
            val rf = Native.ioctl(fd, GET_FORMAT, f)
            say("panel info ret=$r [${words(b)}] format ret=$rf ${f.getInt(0)}")
            val h = b.getInt(8); val w = b.getInt(12)
            val map = if (r >= 0 && w in 1..8192 && h in 1..8192) Native.mmap(fd, MAP_LEN, 0) else null
            if (map == null) { say("mmap: ${Native.strerror(Native.lastErrno())}"); Native.close(fd); return null }
            return Panel(fd, map.order(ByteOrder.LITTLE_ENDIAN), w, h, f.getInt(0))
        }
    }

    /** Format 0 is two pixels a byte; anything else is one. */
    private val stride get() = if (format == 0) width / 2 else width
    private val frameBytes get() = stride * height

    private fun fits(offset: Int) = offset >= 0 && offset.toLong() + frameBytes <= MAP_LEN

    private fun window(b: ByteBuffer, mode: Int, x1: Int, y1: Int, x2: Int, y2: Int) {
        b.putInt(4, mode); b.putInt(20, x1); b.putInt(24, y1); b.putInt(28, x2); b.putInt(32, y2)
    }

    /**
     * Sixteen grey bands through the frame calls, over the whole panel. Blocks until the driver
     * has a free frame, so never on the main thread. A frame taken is always handed back.
     */
    fun greyBands(say: (String) -> Unit) {
        val b = info()
        val r = Native.ioctl(fd, GET_BUFFER, b)
        say("get frame ret=$r [${words(b)}]")
        if (r < 0) return
        val at = b.getInt(0)
        if (!fits(at)) { say("frame offset $at is outside the mapping; nothing written"); return }
        val row = ByteArray(stride)
        for (y in 0 until height) {
            for (i in row.indices) {
                val x = if (format == 0) i * 2 else i
                val level = (x * 16 / width).coerceIn(0, 15)
                row[i] = (level shl 4).toByte()   // the grey is the high half; the low half is the driver's own
            }
            map.position(at + y * stride); map.put(row)
        }
        window(b, MODE_PART_GC16, 0, 0, width, height)
        val t0 = System.nanoTime()
        val s = Native.ioctl(fd, SEND_BUFFER, b)
        say("send frame ret=$s in ${(System.nanoTime() - t0) / 1000} µs, 16 bands, 0 = black")
    }

    /** Reads only: the bytes the system itself left in each 5 MiB slot, along the panel's long side. */
    fun readBack(say: (String) -> Unit) {
        for (slot in 0 until MAP_LEN.toInt() / SLOT) for (y in listOf(height / 4, height * 3 / 4)) {
            val at = slot * SLOT + y * stride
            val runs = StringBuilder(); var from = 0; var last = -1
            for (x in 0..stride) {
                val v = if (x < stride) map.get(at + x).toInt() and 0xff else -2
                if (v == last) continue
                if (last >= 0 && x - from >= 12) runs.append(" %d-%d:%02x".format(from, x - 1, last))
                from = x; last = v
            }
            say("slot $slot row $y$runs".take(900))
            // What greys each of the chart's bands is made of, away from its edges.
            if (slot < 4 && y == height * 3 / 4) say("slot $slot bands " + (0..15).joinToString(" ") { i ->
                val h = (width - 606) / 16; val n = sortedMapOf<Int, Int>()
                for (r in y until y + 40) for (x in 606 + i * h + 10 until 606 + (i + 1) * h - 10)
                    n.merge(map.get(slot * SLOT + r * stride + x).toInt() and 0xff, 1, Int::plus)
                n.entries.joinToString("/") { "%02x:%d".format(it.key, it.value) }
            })
        }
    }

    // ---- the ink layer, written stroke by stroke ------------------------------------------------
    // It lies as the frames do: a layer position is (screen y, height - 1 - screen x), found by looking
    // for the service's own strokes in it. One byte a pixel: 0x00 black, 0xff nothing.

    /** Put [black] (row by row, [w] across) at screen ([left], [top]); true is ink, false is nothing. */
    fun putInk(left: Int, top: Int, w: Int, h: Int, black: BooleanArray) {
        val base = INK_SLOT * SLOT
        for (y in 0 until h) for (x in 0 until w) {
            val lx = top + y; val ly = height - 1 - (left + x)
            if (lx in 0 until width && ly in 0 until height) map.put(base + ly * stride + lx, if (black[y * w + x]) 0 else -1)
        }
    }

    /** Nothing in the ink layer. Not sent: the caller has the service drop it. */
    fun wipeInk() {
        val row = ByteArray(stride) { -1 }
        val b = map.duplicate()
        for (y in 0 until height) { b.position(INK_SLOT * SLOT + y * stride); b.put(row) }
    }

    /** Show a screen rect of the ink layer. Blocks while the driver is busy, so never on the main thread. */
    fun sendInk(left: Int, top: Int, right: Int, bottom: Int): Int {
        val b = info()
        val r = Native.ioctl(fd, GET_OSD, b)
        if (r < 0) return r
        if (b.getInt(0) != INK_SLOT * SLOT) { Log.w(TAG, "ink layer moved to ${b.getInt(0)}; nothing sent"); return -1 }
        val x1 = (top.coerceIn(0, width)) and 7.inv(); val x2 = ((bottom + 7) and 7.inv()).coerceIn(0, width)
        window(b, MODE_OVERLAY, x1, (height - right).coerceIn(0, height), x2, (height - left).coerceIn(0, height))
        return Native.ioctl(fd, SEND_OSD, b)
    }

    /** Whether the ink layer holds ink at, or one pixel round, a panel position. Reads only. */
    fun inked(x: Int, y: Int): Boolean {
        for (dy in -1..1) for (dx in -1..1) {
            val px = x + dx; val py = y + dy
            if (px !in 0 until width || py !in 0 until height) continue
            if (map.get(INK_SLOT * SLOT + py * stride + px).toInt() and 0xff == 0) return true
        }
        return false
    }

    /** A black square through the ink layer the live-ink service uses. */
    fun inkSquare(say: (String) -> Unit) {
        val b = info()
        val r = Native.ioctl(fd, GET_OSD, b)
        say("get ink layer ret=$r [${words(b)}]")
        if (r < 0) return
        val at = b.getInt(0)
        if (!fits(at)) { say("ink layer offset $at is outside the mapping; nothing written"); return }
        val x1 = width / 2 - 100; val y1 = height / 2 - 100
        val row = ByteArray(if (format == 0) 100 else 200)     // zeros: black
        for (y in y1 until y1 + 200) { map.position(at + y * stride + if (format == 0) x1 / 2 else x1); map.put(row) }
        window(b, MODE_OVERLAY, x1, y1, x1 + 200, y1 + 200)
        val t0 = System.nanoTime()
        val s = Native.ioctl(fd, SEND_OSD, b)
        say("send ink layer ret=$s in ${(System.nanoTime() - t0) / 1000} µs")
    }

    fun close() {
        Native.munmap(map, MAP_LEN); Native.close(fd)
        Log.i(TAG, "panel closed")
    }
}
