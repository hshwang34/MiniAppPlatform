package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import dev.miniapp.design.Motion
import dev.miniapp.design.lastShown
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar

/**
 * The bar of the main places.
 *
 * @param place the one in front, or null where there is no bar.
 * @param still nothing moves, because animations are turned off in Android.
 * @param direct a screen that was asked for from outside takes the place of the one before.
 * @param opening the making chat was asked for and is on its way.
 */
@Composable
internal fun PlatformBar(
    place: Place?,
    still: Boolean,
    direct: Boolean,
    opening: Boolean,
    onGo: (Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    // With animations turned off it is there or gone in the same frame as its place. Even with nothing to play, the
    // visibility below would take a frame longer.
    if (still) {
        if (place != null) PlacesBar(place, onGo, modifier, opening = opening)
        return
    }
    val shown = lastShown(place)
    AnimatedVisibility(
        place != null,
        modifier,
        // With a screen that was asked for it is in its place at once.
        enter = if (direct) EnterTransition.None
        else slideInVertically(Motion.settle(IntOffset.VisibilityThreshold)) { it },
        // Under a screen that was asked for it is gone at once, like the place it belonged to.
        exit = if (direct) ExitTransition.None
        else slideOutVertically(Motion.settle(IntOffset.VisibilityThreshold)) { it },
    ) { if (shown != null) PlacesBar(shown, onGo, opening = opening) }
}
