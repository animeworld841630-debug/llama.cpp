package com.example.llama

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class HappyControlService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private fun swipe(fromY: Float, toY: Float) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = Path()
        path.moveTo(x, dm.heightPixels * fromY)
        path.lineTo(x, dm.heightPixels * toY)
        val stroke = GestureDescription.StrokeDescription(path, 0, 250)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun swipeUp() = swipe(0.75f, 0.25f)

    fun swipeDown() = swipe(0.25f, 0.75f)

    fun goBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun openRecents() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    companion object {
        var instance: HappyControlService? = null
    }
}
