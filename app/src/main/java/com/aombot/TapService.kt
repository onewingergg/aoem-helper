package com.aombot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlin.random.Random

/** Accessibility service: performs the taps and tracks which app is in front. */
class TapService : AccessibilityService() {

    companion object {
        @Volatile var instance: TapService? = null
        @Volatile var currentPackage: String = ""
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BotLog.add("Tap service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = event.packageName?.toString() ?: return
        if (p == packageName || p == "com.android.systemui") return
        val cls = event.className?.toString() ?: ""
        if (cls.contains("InputMethod", ignoreCase = true) || cls.contains("Keyboard", ignoreCase = true)) return
        currentPackage = p
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(max0(x), max0(y)) }
        val stroke = GestureDescription.StrokeDescription(path, 0, Random.nextLong(45, 95))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    private fun max0(v: Float) = if (v < 0f) 0f else v
}
