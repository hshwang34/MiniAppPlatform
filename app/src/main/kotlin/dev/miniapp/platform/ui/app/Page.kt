package dev.miniapp.platform.ui.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.ui.motionOff
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The app's page, or what went wrong with it. Until the page has something to show, [waiting] stands in its place on a
 * calm sheet, and then fades away over the page. Nothing spins. Only an app that takes long says that it is opening.
 *
 * The page is in the picture from its first moment, under [waiting], also while the screen still grows out of its
 * tile. So it shows as soon as it has drawn itself, and nothing else is waited for.
 *
 * @param onGround tells the colors at the page's upper and lower edge once it shows something, for what lies around it.
 * @param moving true while the screen grows out of its tile or shrinks back into it. Then only [waiting] is seen, so
 * the page and a picture of it never show through each other, and the two change places once the screen stands.
 */
@Composable
internal fun Page(
    model: PageViewModel,
    id: String,
    onGround: (top: Color?, bottom: Color?) -> Unit = { _, _ -> },
    moving: Boolean = false,
    waiting: @Composable () -> Unit = {},
) {
    val open by model.open.collectAsStateWithLifecycle()
    val stopped by model.stopped.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val activity = LocalContext.current

    // The page belongs to the activity's context, so it lives only as long as this screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(id) {
        // No event comes for the state the screen is in already.
        model.shown(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        model.open(id, activity)
    }
    DisposableEffect(id) { onDispose(model::close) }
    // Covered by another screen or left: the app reads and sends nothing until the person is back. Stopped and not
    // paused, because the platform's own question and Android's lie over the app only while they are answered.
    // The model keeps it, so that it also holds for a page that is still opening.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.shown(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.shown(true) }

    val app = open
    val message = stopped ?: problem
    if (message != null) return Column(Modifier.padding(Space.L.dp)) { Failed(message) { model.open(id, activity) } }
    Box(Modifier.fillMaxSize()) {
        var ready by remember(app) { mutableStateOf(false) }
        val drawn = ready
        val dark = isSystemInDarkTheme()
        val ground by rememberUpdatedState(onGround)
        if (app != null) key(app) {
            val inner by app.page.canGoBack.collectAsStateWithLifecycle()
            BackHandler(inner, app.page::goBack)
            // Laid out and able to take a tap from the start, and only left out of the picture. Clipped, because a
            // page with nothing to show yet fills whatever it is allowed to paint on with its own color, and here
            // nothing else keeps it off the clock's place above and the strip below.
            AndroidView(factory = { app.page.view }, modifier = Modifier.fillMaxSize().clipToBounds())
            LaunchedEffect(Unit) {
                // A page that never says so is shown all the same.
                withTimeoutOrNull(SHOWN_ANYWAY_MILLIS) { app.page.drawn.first { it } }
                ready = true
            }
            // A page follows light and dark by itself, and its inner screens can have a color of their own, so its
            // colors are looked at again.
            LaunchedEffect(drawn, dark, inner) {
                if (!drawn) return@LaunchedEffect
                // At once, so the strips around the page change together with it. And once more, because a page
                // takes a moment to follow a change of light and dark.
                app.page.edgeColor(top = false)?.let { ground(app.page.edgeColor(top = true)?.let(::Color), Color(it)) }
                delay(MotionMillis.MOVE.toLong())
                ground(app.page.edgeColor(top = true)?.let(::Color), app.page.edgeColor(top = false)?.let(::Color))
            }
        }
        DisposableEffect(app) { onDispose { ground(null, null) } }
        // It lies over the page and fades away. The page itself is never faded, so it draws from its first moment.
        // It is back at once when the screen starts to go. With animations turned off in Android nothing fades.
        val still = motionOff()
        val seen = drawn && !moving
        val fade = remember(app) { Animatable(1f) }
        LaunchedEffect(seen, still) {
            if (seen && !still) fade.animateTo(0f, Motion.move()) else fade.snapTo(if (seen) 0f else 1f)
        }
        val cover = if (seen) fade.value else 1f
        if (cover > 0f) Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = cover }.background(LocalPlatformColors.current.sheetInset)
                .semantics { if (!drawn) contentDescription = "Opening" },
        ) {
            waiting()
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(SLOW_MILLIS)
                slow = true
            }
            if (slow && !drawn) Support("Opening…", Modifier.align(Alignment.BottomCenter).padding(Space.XL.dp))
        }
    }
}

/** From here on, a wait is said in words. */
private const val SLOW_MILLIS = 1000L

private const val SHOWN_ANYWAY_MILLIS = 3000L

/** What went wrong, where a screen would otherwise stay empty. */
@Composable
internal fun Failed(message: String, onAgain: () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(Space.L.dp)) {
        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        MainButton("Try again", onAgain)
    }
