package com.symmetricalpalmtree.gpaper.probepenstar

import android.annotation.SuppressLint
import android.graphics.Rect
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log

const val TAG = "PenstarProbe"

@SuppressLint("PrivateApi")
private fun service(name: String): IBinder? = runCatching {
    Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as? IBinder
}.onFailure { Log.w(TAG, "getService($name) failed", it) }.getOrNull()

/** One call: token, arguments, exception check, result. Null means the call failed (logged). */
private fun <T> IBinder.call(token: String, code: Int, args: Parcel.() -> Unit, result: Parcel.() -> T): T? {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        data.writeInterfaceToken(token)
        data.args()
        if (!transact(code, data, reply, 0)) { Log.w(TAG, "$token #$code: refused"); return null }
        reply.readException()
        reply.result()
    } catch (e: Exception) {
        Log.w(TAG, "$token #$code failed", e); null
    } finally {
        data.recycle(); reply.recycle()
    }
}

/**
 * The firmware's live-ink service, by raw transaction (codes read out of the device's own
 * framework). An area is claimed with [claim] and named by the handle it returns. Areas and the
 * points the service hands back are in PANEL coordinates — see [toPanel].
 */
object HvPen {
    private const val TOKEN = "android.os.IHvPenDrawService"
    private const val LISTENER = "android.os.IHvPenDrawListener"
    private val binder by lazy { service("hvpen") }
    val available get() = binder != null

    /** The callback the service holds for one area; its death is how the service cleans up after us. */
    class Listener(private val onStroke: (FloatArray) -> Unit) : Binder() {
        init { attachInterface(null, LISTENER) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(LISTENER)
            data.readInt()                     // isPenUp — only ever true
            onStroke(data.createFloatArray() ?: FloatArray(0))
            reply?.writeNoException()
            return true
        }
    }

    private fun send(code: Int, args: Parcel.() -> Unit) { binder?.call(TOKEN, code, args) {} }
    private fun Parcel.rect(r: Rect) { writeInt(r.left); writeInt(r.top); writeInt(r.right); writeInt(r.bottom) }

    fun claim(panel: Rect, l: Listener): Long =
        binder?.call(TOKEN, 1, { rect(panel); writeStrongBinder(l) }) { readLong() } ?: 0L
    fun release(h: Long, l: Listener) = send(2) { writeLong(h); writeStrongBinder(l) }
    fun drawArea(h: Long, panel: Rect) = send(3) { writeLong(h); rect(panel) }
    /** One hole per area; all zeros lifts it. */
    fun hole(h: Long, panel: Rect) = send(4) { writeLong(h); rect(panel) }
    fun status(h: Long, v: Int) = send(5) { writeLong(h); writeInt(v) }
    /**
     * The pens the vendor's own note app sends, and the only ones ever sent from here. The service
     * runs inside system_server and does not check the number: pen 4 has no brush behind it, and
     * asking for it crashed the whole Android system (eNote Mini, 2026-12-29). Never sweep these.
     */
    val PENS = listOf(1, 2, 6, 15, 20, 22)
    fun pen(h: Long, v: Int) { require(v in PENS) { "pen $v is not known to be safe" }; send(6) { writeLong(h); writeInt(v) } }
    /** Nothing past what the vendor's note app sends any pen: 1404 went out once by mistake (a View's own width). */
    fun width(h: Long, v: Int) { require(v in 3..80) { "width $v is not known to be safe" }; send(7) { writeLong(h); writeInt(v) } }
    fun color(h: Long, v: Int) = send(8) { writeLong(h); writeInt(v) }
    fun enable(h: Long, on: Boolean) = send(9) { writeLong(h); writeInt(if (on) 1 else 0) }
    fun active(h: Long, on: Boolean) = send(10) { writeLong(h); writeInt(if (on) 1 else 0) }
    fun orientation(v: Int) = send(11) { writeInt(v) }
    fun reset() = send(12) {}
    fun overlay(on: Boolean) = send(13) { writeInt(if (on) 1 else 0) }

    /** Portrait screen rect → panel rect, as the vendor's note app maps it: x' = H − y, y' = x. */
    fun toPanel(r: Rect, screenH: Int) = Rect(screenH - r.bottom, r.left, screenH - r.top, r.right)
}

/** The refresh-mode service. Only `sys.eink.mode` is ever written, and the caller puts it back. */
object Eink {
    private const val TOKEN = "android.os.IEinkManager"
    private const val MODE = "sys.eink.mode"
    private val binder by lazy { service("eink") }
    val available get() = binder != null
    val names = mapOf("7" to "part GC16", "8" to "part GL16", "9" to "part GLR16", "12" to "A2", "13" to "A2 dither", "14" to "DU", "15" to "DU4")

    fun mode(): String? = binder?.call(TOKEN, 6, { writeString(MODE) }) { readString() }
    fun setMode(v: String) { binder?.call(TOKEN, 5, { writeString(MODE); writeString(v) }) {} }
}
