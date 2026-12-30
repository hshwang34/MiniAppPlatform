package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis

private enum class Depth { PLACE, APP, INNER }

/** The three places and the first launch stand beside each other. An app is opened from them, and the rest is further in. */
private fun NavBackStackEntry.depth() = destination.run {
    when {
        hasRoute<AppRoute>() -> Depth.APP
        hasRoute<LibraryRoute>() || hasRoute<PlaygroundRoute>() || hasRoute<YouRoute>() || hasRoute<FirstRoute>() ->
            Depth.PLACE
        else -> Depth.INNER
    }
}

/** How far a screen further in travels, as a part of the width. */
private const val SHORT_WAY = 10

/** A screen further in comes a short way from the end side. Everything else only fades in. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.arriving(back: Boolean): EnterTransition =
    if (!back && targetState.depth() == Depth.INNER) {
        slideIntoContainer(SlideDirection.Start, Motion.settle(IntOffset.VisibilityThreshold)) {
            it / SHORT_WAY
        } + fadeIn(Motion.move())
    } else fadeIn(Motion.move())

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.leaving(back: Boolean): ExitTransition = when {
    // It goes back the way it came.
    back && initialState.depth() == Depth.INNER ->
        slideOutOfContainer(SlideDirection.End, Motion.settle(IntOffset.VisibilityThreshold)) {
            it / SHORT_WAY
        } + fadeOut(Motion.move())
    // Between two places the old one is gone before the new one is all there, so the two never read as one screen.
    initialState.depth() == Depth.PLACE && targetState.depth() == Depth.PLACE -> fadeOut(Motion.tap())
    else -> fadeOut(Motion.move())
}

/**
 * Put on a tile and on its app's screen, it lets one grow into the other and shrink back, also under a back gesture.
 * What is inside is scaled and never measured again on the way, because a page can't be laid out for every frame.
 * Without a tile to come from, as from a shortcut, the app only fades in.
 *
 * The two never fade through each other while they differ in size, or every word would show twice. The screen lies
 * over its tile from the first frame, as the same picture in the same place. On the way back it stays whole until it
 * is as small as the tile, and only then gives way to it.
 *
 * @param above true for the app, which lies over its tile while both are there.
 * @param cut true if the app starts as the picture that its tile shows. Otherwise it starts as a plain sheet, which
 * fades in over the tile.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.appBounds(
    appId: String,
    visible: AnimatedVisibilityScope,
    above: Boolean = false,
    cut: Boolean = false,
): Modifier = Modifier.sharedBounds(
    rememberSharedContentState("app:$appId"),
    visible,
    enter = if (above && cut) EnterTransition.None else fadeIn(Motion.tap()),
    // The tile goes once the app covers it.
    exit = fadeOut(Motion.tap(if (above) MotionMillis.MOVE + MotionMillis.TAP else MotionMillis.TAP)),
    boundsTransform = { _, _ -> Motion.settle(Rect.VisibilityThreshold) },
    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
    zIndexInOverlay = if (above) 1f else 0f,
    clipInOverlayDuringTransition = OverlayClip(MaterialTheme.shapes.large),
)
