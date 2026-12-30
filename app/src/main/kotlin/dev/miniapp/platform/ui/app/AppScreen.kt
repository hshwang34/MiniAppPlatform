package dev.miniapp.platform.ui.app

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.AppScreen as AppFrame
import kotlin.math.roundToInt

/** How the screen comes and goes. The default is a screen that is simply there. */
class AppArrival(
    /** The screen's own way in and out, or null if nothing moves. */
    val visible: AnimatedVisibilityScope? = null,
    /** True the first time it opens from its tile on Home. It then grows out of the tile. */
    val fromTile: Boolean = false,
    /** True while its tile on Home is what Back leads to. It then shrinks into the tile. */
    val toTile: Boolean = false,
)

/**
 * The tile and the screen share one picture, and only that is seen while one becomes the other. The tile has it at
 * its very top, so the screen starts there too and lets it come down below the clock while it grows. Once it
 * stands, the page takes the picture's place where it is. On the way back a new picture takes the page's place first.
 *
 * @param modifier where the screen takes the bounds that it shares with its tile on Home.
 */
@Composable
fun AppScreen(
    appId: String,
    navigation: NavController,
    modifier: Modifier = Modifier,
    arrival: AppArrival = AppArrival(),
    model: AppViewModel = hiltViewModel(),
) {
    val open by model.open.collectAsStateWithLifecycle()
    // What its tile said, before the first frame, so a screen reader can say it at once.
    val told = remember(appId) { model.faces.name(appId).orEmpty() }
    val name by model.name.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.known(appId) }
    // On the way to another screen and when the phone's own home screen comes.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.keepPicture() }
    // What the page starts and ends in goes on behind the clock and under the phone's gesture area. Until that is
    // known, it is the sheet it opens on.
    var top by remember { mutableStateOf<Color?>(null) }
    var ground by remember { mutableStateOf<Color?>(null) }
    val above by animateColorAsState(top ?: LocalPlatformColors.current.sheetInset, Motion.move(), label = "above")
    val below by animateColorAsState(ground ?: LocalPlatformColors.current.sheetInset, Motion.move(), label = "below")
    val transition = arrival.visible?.transition
    // A screen further in lies over this one. Nothing shrinks then.
    val further = navigation.currentBackStackEntryAsState().value?.destination?.hasRoute<AccessRoute>() == true
    val growing = arrival.fromTile && transition != null && transition.currentState == EnterExitState.PreEnter
    val shrinking = arrival.toTile && !further && transition?.targetState == EnterExitState.PostExit
    // The same spring as the bounds, so the page is in its place exactly when the screen is whole.
    val grown = transition?.animateFloat({ Motion.settle() }, "grown") {
        when (it) {
            EnterExitState.PreEnter -> if (arrival.fromTile) 0f else 1f
            EnterExitState.Visible -> 1f
            EnterExitState.PostExit -> if (arrival.toTile && !further) 0f else 1f
        }
    }
    // The clock can be read on the app's own color while the app has the whole screen.
    if (!shrinking && !further) top?.let { ClockOn(it) }
    // What the page shows when the screen starts to go, in the same frame, so the page is never seen shrinking.
    val left = remember(shrinking) { if (shrinking) model.keepPicture() else null }
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    // What its tile shows, from the first frame, so the tile seems to open. Only if the page will look just like it:
    // otherwise the screen grows as a plain sheet, and nothing has to change places that doesn't fit.
    val last by produceState(if (arrival.fromTile) model.faces.exact(appId) else null, appId, dark, textSize) {
        model.lastPicture(appId, dark, textSize)?.let { value = it }
    }
    Box(modifier.fillMaxSize()) {
        AppFrame(open?.session?.app?.name ?: name.ifEmpty { told }, above, below, grown = { grown?.value ?: 1f }) {
            Page(model, appId, { start, end ->
                top = start
                ground = end
            }, growing || shrinking) { (if (shrinking) left else last)?.let { AppPicture(it) } }
        }
    }
}

/** Dark signs in Android's status bar on a light color and light ones on a dark color. Afterwards they are as they were. */
@Composable
internal fun ClockOn(color: Color) {
    val window = LocalActivity.current?.window ?: return
    val light = color.luminance() > 0.4f
    DisposableEffect(window, light) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = light
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}
