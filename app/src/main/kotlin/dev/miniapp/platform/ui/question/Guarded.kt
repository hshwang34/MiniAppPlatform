package dev.miniapp.platform.ui.question

import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import android.view.View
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

private val obscured = Held<View> { view, filtered -> view.filterTouchesWhenObscured = filtered }

/**
 * For everything where a tap agrees to something. While it is shown, no other app can draw over this one, and a
 * touch that came through another app's window is dropped. Otherwise an app could cover a question or a switch with
 * its own words and leave only the button to see.
 *
 * A sheet has a window of its own, so it also calls [DropObscuredTouches] inside itself.
 */
@Composable
internal fun GuardedFromOverlays() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.let(overlays::take)
        onDispose { window?.let(overlays::release) }
    }
    DropObscuredTouches()
}

/**
 * Makes Android drop every touch that came through another app's window, for the window this is shown in.
 *
 * The filter is set on everything above the view, up to the top of its window. Set on the view that holds a Compose
 * screen it does nothing, because that view handles its touches without asking the filter. The views above it do ask.
 */
@Composable
internal fun DropObscuredTouches() {
    val view = LocalView.current
    DisposableEffect(view) {
        val held = mutableListOf<View>()
        fun hold() {
            var next: View? = view
            while (next != null) {
                if (held.none { it === next }) {
                    obscured.take(next)
                    held += next
                }
                next = next.parent as? View
            }
        }
        // What is above the view is only known once it is in its window.
        val attached = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = hold()
            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        hold()
        view.addOnAttachStateChangeListener(attached)
        onDispose {
            view.removeOnAttachStateChangeListener(attached)
            // The views may hold other screens too, which were as they were.
            held.forEach(obscured::release)
        }
    }
}

/**
 * The small bar at the top of a sheet. The sheet's own one takes the keyboard's focus, and a key on it closes the
 * sheet. This one looks the same and takes nothing, so a sheet that uses it passes `dragHandle = null`.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun SheetHandle() = Box(Modifier.fillMaxWidth(), Alignment.Center) { BottomSheetDefaults.DragHandle() }
