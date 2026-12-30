package dev.miniapp.platform.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView

/**
 * Tells [history] when the person uses the page. It is seen here and not in the page, because a page can make up its
 * own events. Everything is passed on unchanged.
 */
@SuppressLint("ViewConstructor") // Never made from a layout file.
internal class PersonsWebView(context: Context, private val history: PageHistory) : WebView(context) {
    private var seen: AccessibilityNodeProvider? = null
    private var watched: AccessibilityNodeProvider? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        history.touch(event.actionMasked)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        history.key(event.action, event.keyCode, event.isSystem)
        return super.dispatchKeyEvent(event)
    }

    /** A tap with a screen reader never arrives as a touch. */
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
        val real = super.getAccessibilityNodeProvider()
        if (real !== seen) {
            seen = real
            watched = real?.let(::Watched)
        }
        return watched
    }

    private inner class Watched(private val real: AccessibilityNodeProvider) : AccessibilityNodeProvider() {
        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            history.assisted(action)
            return real.performAction(virtualViewId, action, arguments)
        }

        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
            real.createAccessibilityNodeInfo(virtualViewId)

        override fun addExtraDataToAccessibilityNodeInfo(
            virtualViewId: Int,
            info: AccessibilityNodeInfo,
            extraDataKey: String,
            arguments: Bundle?,
        ) = real.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

        override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): List<AccessibilityNodeInfo>? =
            real.findAccessibilityNodeInfosByText(text, virtualViewId)

        override fun findFocus(focus: Int): AccessibilityNodeInfo? = real.findFocus(focus)
    }
}
