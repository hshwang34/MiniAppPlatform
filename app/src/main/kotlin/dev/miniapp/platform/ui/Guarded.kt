package dev.miniapp.platform.ui

import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap

/**
 * Counts who needs something for as long as they are shown. A question can lie over a screen that needs the same
 * protection, and when the question goes, the screen must keep it.
 *
 * @param set called with true for the first that needs it, and with false when the last one is gone.
 */
internal class Held<K : Any>(private val set: (K, Boolean) -> Unit) {
    private val counts = WeakHashMap<K, Int>()

    @Synchronized
    fun take(key: K) {
        val now = (counts[key] ?: 0) + 1
        counts[key] = now
        if (now == 1) set(key, true)
    }

    @Synchronized
    fun release(key: K) {
        val now = (counts[key] ?: return) - 1
        if (now > 0) counts[key] = now else {
            counts.remove(key)
            set(key, false)
        }
    }
}

private val overlays = Held<Window> { window, hidden -> window.setHideOverlayWindows(hidden) }

/**
 * For everything where a tap agrees to something. While it is shown, no other app can draw over this one, and a
 * touch that came through another app's window is dropped. Otherwise an app could cover a question or a switch with
 * its own words and leave only the button to see.
 */
@Composable
internal fun GuardedFromOverlays() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.let(overlays::take)
        onDispose { window?.let(overlays::release) }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.filterTouchesWhenObscured
        view.filterTouchesWhenObscured = true
        // The view may belong to other screens too, which were as they were.
        onDispose { view.filterTouchesWhenObscured = before }
    }
}
