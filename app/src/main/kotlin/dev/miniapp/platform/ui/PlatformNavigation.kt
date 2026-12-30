package dev.miniapp.platform.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.miniapp.platform.ui.first.FirstViewModel
import dev.miniapp.platform.ui.studio.AppToChange
import dev.miniapp.platform.ui.studio.openStudio
import dev.miniapp.screens.Place
import kotlinx.coroutines.delay

/**
 * Which screen is in front and what is on its way, and every way to one of the main places, to a screen that was asked
 * for from outside, and to the making chat.
 *
 * @param saved whether tiles are arranged. It outlives the process, as the back stack of [controller] does.
 */
@Stable
internal class PlatformNavigation(
    val controller: NavHostController,
    private val context: Context,
    private val first: FirstViewModel,
    saved: MutableState<Boolean>,
) {
    var arranging by saved

    /**
     * The screen that a request has just opened, by the ID of its place in the back stack. It replaces what was there
     * at once, with nothing moving or fading between the two: the person comes from another app and never saw the
     * screen before it.
     */
    var direct by mutableStateOf<String?>(null)
        private set

    /**
     * A place that is on its way in while another screen is still the current one: a back gesture uncovers it before it
     * is let go. Its bar belongs to it from then on, and leaves again if the gesture is given up.
     */
    var coming by mutableStateOf<Place?>(null)

    /** A panel is up on You. The bar lies over every screen, so it makes room. */
    var covered by mutableStateOf(false)

    /**
     * True from the tap that opens the making chat until that chat covers this screen. It runs in another process, and
     * a cold one takes a second or two. Until then the button that was tapped stays pressed, and the first launch stays
     * in place: Home in between would look as if the words were lost.
     */
    var opening by mutableStateOf(false)
        private set

    fun isDirect(entry: NavBackStackEntry) = entry.id == direct

    /** The screen that was asked for stands. From here on, screens change places as they always do. */
    fun settled() {
        direct = null
    }

    fun leaveFirst() {
        first.finish()
        if (isInFirstLaunch()) controller.navigate(LibraryRoute) { popUpTo(FirstRoute) { inclusive = true } }
    }

    fun make(words: String?) = openChat(words)

    fun change(packageId: String, name: String) = openChat(change = AppToChange(packageId, name))

    fun goOn(draft: String) = openChat(goOn = draft)

    private fun openChat(words: String? = null, change: AppToChange? = null, goOn: String? = null) {
        if (opening) return
        // The first launch is over once the making chat has opened.
        context.openStudio(words, change, goOn)
        opening = true
    }

    /** The making chat covers this screen. */
    fun chatOpened() {
        val wasFirst = isInFirstLaunch()
        leaveFirst()
        // Home is there at once when the person comes back, as a screen that was asked for.
        if (wasFirst) direct = controller.currentBackStackEntry?.id
        opening = false
    }

    /** The making chat never came. */
    fun giveUpOnChat() {
        leaveFirst()
        opening = false
    }

    fun go(place: Place) {
        when (place) {
            Place.MAKE -> make(null)
            Place.HOME -> controller.popBackStack(LibraryRoute, inclusive = false)
            else -> controller.navigate(if (place == Place.YOU) YouRoute else PlaygroundRoute) {
                popUpTo(LibraryRoute) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    /**
     * Shows a screen that was asked for from outside while the platform is open. It stands there at once: the person
     * comes from another app, and what was left here is not seen on the way.
     */
    fun show(route: Any) {
        arranging = false
        leaveFirst()
        when (route) {
            LibraryRoute -> go(Place.HOME)
            PlaygroundRoute -> go(Place.DISCOVER)
            YouRoute -> go(Place.YOU)
            else -> controller.navigate(route) { popUpTo(LibraryRoute) }
        }
        direct = controller.currentBackStackEntry?.id
    }

    /** The place whose bar is shown now. Null where there is no bar. */
    @Composable
    fun place(): Place? {
        val here = controller.currentBackStackEntryAsState().value?.destination
        return when {
            here == null || arranging || covered -> null
            here.hasRoute<LibraryRoute>() -> Place.HOME
            here.hasRoute<PlaygroundRoute>() -> Place.DISCOVER
            here.hasRoute<YouRoute>() -> Place.YOU
            else -> coming
        }
    }

    private fun isInFirstLaunch() = try {
        controller.getBackStackEntry(FirstRoute)
        true
    } catch (_: IllegalArgumentException) {
        false
    }
}

@Composable
internal fun rememberPlatformNavigation(first: FirstViewModel): PlatformNavigation {
    val controller = rememberNavController()
    val context = LocalContext.current
    val arranging = rememberSaveable { mutableStateOf(false) }
    val navigation = remember(controller, context, first) { PlatformNavigation(controller, context, first, arranging) }
    if (navigation.opening) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { navigation.chatOpened() }
        // Whatever goes wrong there, nothing here stays held.
        LaunchedEffect(Unit) {
            delay(OPENING_MILLIS)
            navigation.giveUpOnChat()
        }
    }
    return navigation
}

/** How long a button that opens the making chat stays pressed at most, if that chat never covers this screen. */
private const val OPENING_MILLIS = 3000L
