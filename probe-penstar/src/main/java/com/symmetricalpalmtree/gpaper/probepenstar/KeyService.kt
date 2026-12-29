package com.symmetricalpalmtree.gpaper.probepenstar

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Watches keys and swallows none: the question is only which buttons reach a key filter. */
class KeyService : AccessibilityService() {
    companion object {
        @Volatile var listener: ((KeyEvent) -> Unit)? = null
    }

    override fun onServiceConnected() { Log.i(TAG, "key service: connected") }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        Log.i(TAG, "key service: ${describe(event)}")
        listener?.invoke(event)
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
