package com.symmetricalpalmtree.gpaper.penstar

import android.content.Context
import android.os.Build
import com.symmetricalpalmtree.gpaper.core.PaperView
import com.symmetricalpalmtree.gpaper.core.engine.GPaper
import com.symmetricalpalmtree.gpaper.core.engine.PaperEngineProvider

/**
 * The Penstar models this engine has been walked on, by `Build.MODEL`.
 *
 * A list and not a brand check, on purpose: the firmware's pen service runs inside
 * `system_server` and does not check what it is sent, and a pen number it has no brush for
 * takes the whole of Android down with it. What is safe on one model is not evidence about
 * the next, so another Penstar runs the generic engine until it has been probed.
 */
private val WALKED_MODELS = setOf("N10mini")

internal fun isPenstarDevice(): Boolean =
    Build.BRAND.equals("HANVON", ignoreCase = true) && Build.MODEL in WALKED_MODELS

/**
 * Host entry point for the Penstar engine. One call before the first [GPaper.create]:
 *
 * ```kotlin
 * PenstarEngine.register()
 * ```
 *
 * No SDK, no extra repo, no added dependency: live ink is the firmware's own pen service,
 * spoken to over Binder. Registering on any other device is harmless.
 */
object PenstarEngine {

    /** [PaperEngineProvider.id] of this engine — also usable as an explicit override. */
    const val ENGINE_ID = "penstar"

    /** Register the engine with [GPaper]. Safe on any device; safe to call repeatedly. */
    fun register() {
        GPaper.registerEngine(PenstarPaperEngineProvider())
    }
}

/** The Penstar engine's [PaperEngineProvider] — registered via [PenstarEngine.register]. */
internal class PenstarPaperEngineProvider : PaperEngineProvider {

    override val id: String = PenstarEngine.ENGINE_ID

    override val priority: Int = GPaper.PRIORITY_DEVICE

    override fun isAvailable(context: Context): Boolean = isPenstarDevice() && HvPen.isAvailable()

    override fun create(context: Context): PaperView = PenstarPaperView(context)
}
