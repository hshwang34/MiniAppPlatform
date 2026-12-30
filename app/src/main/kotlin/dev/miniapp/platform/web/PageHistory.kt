package dev.miniapp.platform.web

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether Android's Back stays inside a mini-app. An app says that it opened an inner screen in the usual way of the
 * web, with `history.pushState`, and hears `popstate` when the person goes back.
 *
 * The page decides what it adds, so it could try to keep the person in it. After a Back nothing that it adds counts
 * until the person has used the page again, however long it waits, and never more than a few steps count. So Back
 * leaves after at most [MAX_STEPS] presses.
 *
 * An app that says nothing, but shows a Back button of its own, has an inner screen open too. Then Back presses that
 * button. The same limit holds, and an app that has ever used the web's way is taken at its word instead.
 */
internal class PageHistory {
    private var place = 0
    private var steps = 0
    /** True from a Back until the person uses the page. */
    private var wentBack = false
    /** Where the page was when a finger came down, because a long press opens something before the finger is lifted. */
    private var placeAtTouch: Int? = null
    /** True once the page has added a screen in the web's way. */
    private var tells = false
    /** True while the page shows a Back button of its own that Back may press. */
    private var button = false
    /** How often Back pressed that button since the person last used the page. */
    private var presses = 0

    /** Called when the person has used the page, so what it shows may change. */
    var onUsed: () -> Unit = {}

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    /** @param now where the page is in its own history. The first screen is 0. */
    fun visited(now: Int) {
        val added = now - place
        place = now
        if (now > 0) {
            tells = true
            button = false
        }
        set(if (added > 0 && !wentBack) steps + added else minOf(steps, now))
    }

    /** @param shown whether the page shows a Back button of its own now. */
    fun buttonSeen(shown: Boolean) {
        button = shown && !tells && presses < MAX_STEPS
        set(steps)
    }

    /**
     * The person went back. It counts at once, because a page that hangs never says that it moved.
     *
     * @return true if the page's own Back button is what to press, because it has told of no inner screen.
     */
    fun back(): Boolean {
        val press = steps == 0 && button
        if (press) presses++
        button = false
        wentBack = true
        placeAtTouch = null
        set(steps - 1)
        return press
    }

    /** @param action of a [MotionEvent]. Android cancels a touch that turns out to be its own Back gesture. */
    fun touch(action: Int) {
        when (action) {
            MotionEvent.ACTION_DOWN -> placeAtTouch = place
            MotionEvent.ACTION_UP -> placeAtTouch?.let(::used)
            MotionEvent.ACTION_CANCEL -> placeAtTouch = null
        }
    }

    /** @param isSystem true for the phone's own keys, such as the volume. */
    fun key(action: Int, code: Int, isSystem: Boolean) {
        val leaves = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
        if (action == KeyEvent.ACTION_DOWN && !isSystem && !leaves) used(place)
    }

    /**
     * What a screen reader or a switch does for the person. It moves its focus by itself when a page changes, so only
     * what stands for a tap counts.
     */
    fun assisted(action: Int) {
        if (action in TAPS) used(place)
    }

    private fun used(since: Int) {
        placeAtTouch = null
        presses = 0
        onUsed()
        if (!wentBack) return
        wentBack = false
        set(steps + (place - since).coerceAtLeast(0))
    }

    private fun set(now: Int) {
        steps = now.coerceIn(0, MAX_STEPS)
        _canGoBack.value = steps > 0 || button
    }

    companion object {
        const val MAX_STEPS = 8
        private val TAPS = setOf(
            AccessibilityNodeInfo.ACTION_CLICK,
            AccessibilityNodeInfo.ACTION_LONG_CLICK,
            AccessibilityNodeInfo.ACTION_EXPAND,
            AccessibilityNodeInfo.ACTION_COLLAPSE,
        )
    }
}
