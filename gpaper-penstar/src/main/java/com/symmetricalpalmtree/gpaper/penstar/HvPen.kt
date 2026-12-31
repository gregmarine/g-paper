package com.symmetricalpalmtree.gpaper.penstar

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * The firmware's live-ink service (binder `hvpen`), by raw transaction. Codes and behaviour
 * are recorded in `probe-penstar/README.md`.
 *
 * An area is claimed with [claim] and named by the handle it answers; areas are in **panel**
 * coordinates ([PanelMap]). At every pen-up the service hands the area's [Listener] the
 * stroke it drew.
 *
 * **The service lives in `system_server` and validates nothing.** Pen 4 crashed Android
 * outright. So nothing here takes a pen number, a status or a colour number: only values the
 * walk or the vendor's own note app proved are ever sent, and [setWidth] refuses anything outside what the vendor's own
 * note app sends that pen.
 *
 * **Everything goes through [io], in order.** Giving an area up makes the service end its
 * drawing thread before it answers — half a second, measured — and the main thread has no
 * business waiting for that. One queue keeps every call in the order it was made.
 */
internal object HvPen {
    private const val TAG = "GPaperPenstar"
    private const val TOKEN = "android.os.IHvPenDrawService"
    private const val LISTENER = "android.os.IHvPenDrawListener"

    /** The solid, even-width pen. */
    private const val PEN_EVEN = 15
    private const val STATUS_PEN = 0

    /** The service's own dashed loop: the vendor's note app sends it for its lasso and its area eraser. */
    private const val STATUS_LOOP = 1

    /** What the vendor's note app sends pen 15 on the N10mini: 3–30 as its pencil, 30–80 as its marker. */
    val WIDTHS = 3..80

    @SuppressLint("PrivateApi")
    private fun find(): IBinder? = try {
        Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "hvpen") as? IBinder
    } catch (e: Exception) {
        Log.w(TAG, "pen service lookup failed", e)
        null
    }

    private var binder: IBinder? = null

    private fun service(): IBinder? {
        binder?.let { if (it.isBinderAlive) return it }
        return find().also { binder = it }
    }

    fun isAvailable(): Boolean = service() != null

    private val queue by lazy {
        Handler(HandlerThread("gpaper-hvpen").apply { start() }.looper)
    }

    /** Run [calls] after every call already made, off the caller's thread. */
    fun io(calls: HvPen.() -> Unit) { queue.post { calls() } }

    /**
     * What the service holds for one area; this object's death is how it cleans up after a
     * killed app. [onStroke] is called on a Binder thread, once per pen-up, with `n` then
     * `n` × (panel x, panel y, width) — `n` may be 0.
     */
    class Listener(private val onStroke: (FloatArray) -> Unit) : Binder() {
        init { attachInterface(null, LISTENER) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(LISTENER)
            data.readInt() // isPenUp — only ever true
            onStroke(data.createFloatArray() ?: FloatArray(0))
            reply?.writeNoException()
            return true
        }
    }

    private fun <T> call(code: Int, args: Parcel.() -> Unit, result: Parcel.() -> T): T? {
        val target = service() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(TOKEN)
            data.args()
            if (!target.transact(code, data, reply, 0)) {
                Log.w(TAG, "pen service refused call $code")
                return null
            }
            reply.readException()
            reply.result()
        } catch (e: Exception) {
            Log.w(TAG, "pen service call $code failed", e)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun send(code: Int, args: Parcel.() -> Unit) { call(code, args) {} }

    private fun Parcel.box(b: Box) {
        writeInt(b.left); writeInt(b.top); writeInt(b.right); writeInt(b.bottom)
    }

    /** Claim [panel] for live ink. 0 when the service would not. */
    fun claim(panel: Box, listener: Listener): Long =
        call(1, { box(panel); writeStrongBinder(listener) }) { readLong() } ?: 0L

    fun release(handle: Long, listener: Listener) =
        send(2) { writeLong(handle); writeStrongBinder(listener) }

    /** Move or resize a claimed area, as the vendor's note app does on a layout change. */
    fun setArea(handle: Long, panel: Box) = send(3) { writeLong(handle); box(panel) }

    /** The area's one hole, where no ink is drawn; null lifts it. */
    fun setHole(handle: Long, panel: Box?) =
        send(4) { writeLong(handle); box(panel ?: Box(0, 0, 0, 0)) }

    /** Arm the even pen: the only one this engine uses. */
    fun armPen(handle: Long) = send(6) { writeLong(handle); writeInt(PEN_EVEN) }

    fun setInk(handle: Long, ink: LiveInk) = send(8) { writeLong(handle); writeInt(ink.code) }

    /** Draw a dashed loop, or ink with the armed pen. */
    fun setLoop(handle: Long, on: Boolean) =
        send(5) { writeLong(handle); writeInt(if (on) STATUS_LOOP else STATUS_PEN) }

    fun setWidth(handle: Long, px: Int) {
        require(px in WIDTHS) { "width $px is outside what this pen is known to take" }
        send(7) { writeLong(handle); writeInt(px) }
    }

    /** Whether the pen inks in this area. */
    fun setInking(handle: Long, on: Boolean) {
        val v = if (on) 1 else 0
        send(10) { writeLong(handle); writeInt(v) }
        send(9) { writeLong(handle); writeInt(v) }
    }

    /** Drop all the service's ink. Also drops a stroke it has not handed back yet. */
    fun reset() = send(12) {}

    /** Whether the service's ink layer is shown. */
    fun setOverlay(on: Boolean) = send(13) { writeInt(if (on) 1 else 0) }
}
