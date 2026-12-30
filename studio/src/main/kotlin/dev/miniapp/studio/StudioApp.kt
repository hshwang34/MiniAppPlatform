package dev.miniapp.studio

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.miniapp.design.Motion
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable private data object HomeRoute
@Serializable private data object PairingRoute
@Serializable private data class ProjectRoute(val key: String)

/**
 * All of Studio, for the app that holds it to put on a screen.
 *
 * @param onPlace leaves for one of the platform's places. Studio itself is [Place.MAKE].
 * @param onShown called once the first screen is there to be drawn. Until then only the ground and the bar are.
 */
@Composable
fun StudioApp(studio: Studio, onPlace: (Place) -> Unit, onShown: () -> Unit = {}) =
    PlatformTheme { MainLook { Studio(studio, onPlace, onShown) } }

@Composable
private fun Studio(studio: Studio, onPlace: (Place) -> Unit, onShown: () -> Unit) {
    LaunchedEffect(studio) { studio.telling }
    AskWhatIsInstalled(studio)
    val navigation = rememberNavController()
    // True while the person arrives from the platform. The screen that answers then takes the place of the one before
    // at once and only fades in. Two full screens of words never cross.
    val arrival = remember { Arrival() }
    AnswerThePlatform(studio, navigation, arrival)
    // Whether the chat in front is one that gives way. Known at any moment, for whoever has to decide at once.
    val front by navigation.currentBackStackEntryAsState()
    val open = front?.takeIf { it.destination.hasRoute<ProjectRoute>() }?.toRoute<ProjectRoute>()?.key
    LaunchedEffect(studio, open) {
        studio.chatIsOver = false
        if (open != null) studio.store.project(open).collect { studio.chatIsOver = !it.isUnderWay }
    }
    // The bar of the four places is the same in the platform and here, and the person arrives through it. So it is
    // drawn before anything that has to be read or decided first, and under everything: the start screen then fades in
    // over a bar that is already there, and every other screen covers it. It is only a picture. The bar that is used
    // and read aloud is the start screen's own.
    Box(Modifier.fillMaxSize()) {
        if (studio.deciding || front == null || front?.destination?.hasRoute<HomeRoute>() == true) Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clearAndSetSemantics { },
        ) { PlacesBar(Place.MAKE, { }, Modifier.align(Alignment.BottomCenter)) }
        Screens(studio, navigation, arrival, onPlace, onShown)
    }
}

/** Asks the platform what is installed whenever Studio comes to the screen. */
@Composable
private fun AskWhatIsInstalled(studio: Studio) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(studio, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            studio.pairing?.check()
            studio.installedKnown.value = false
            val asking = launch {
                try {
                    studio.refreshInstalled()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The platform can't be asked, or storage is full. The chat says so when it matters.
                }
            }
            // A platform that is slow to answer must not keep the list away.
            withTimeoutOrNull(ANSWERS_WITHIN) { asking.join() }
            studio.installedKnown.value = true
        }
    }
}

/** Opens what the person chose in the platform, whichever screen is in front here. */
@Composable
private fun AnswerThePlatform(studio: Studio, navigation: NavController, arrival: Arrival) {
    // Words from the platform belong on the start screen, whatever is open.
    LaunchedEffect(studio, navigation) {
        studio.toStart.collect {
            if (studio.deciding) arrival.cuts = true
            navigation.toStart()
        }
    }
    // Change was chosen for an app on Home. Its chat opens over the start, so Back leads to the start and then home.
    LaunchedEffect(studio, navigation) {
        for (app in studio.toChange) {
            arrival.answer(studio) {
                val chat = studio.store.all.first().filter { it.installed?.packageId == app.packageId }
                    .maxByOrNull { it.updatedAt }
                navigation.toStart()
                studio.noChat.value = if (chat == null) app.name else null
                if (chat != null) navigation.toChat(chat.key)
            }
        }
    }
    // The draft on Home was tapped. Its chat opens over the start, as for a change.
    LaunchedEffect(studio, navigation) {
        for (key in studio.toGoOn) {
            arrival.answer(studio) {
                val project = studio.store.read(key)
                navigation.toStart()
                // The start screen has the words that were never sent in its own box.
                val onStart = project.isEmpty || project.isUnsent && !ProjectStore.isDemo(key)
                if (!onStart) navigation.toChat(key)
            }
        }
    }
    // Make was asked for again. Only a chat with nothing left to do gives way to the start.
    LaunchedEffect(studio, navigation) {
        for (ask in studio.asked) {
            arrival.answer(studio) {
                val open = navigation.currentBackStackEntry?.takeIf { it.destination.hasRoute<ProjectRoute>() }
                if (open == null) return@answer
                if (!studio.store.read(open.toRoute<ProjectRoute>().key).isUnderWay) navigation.toStart()
            }
        }
    }
    // Studio left the screen with a chat in front that has nothing left to do. The start takes its place now, so that
    // it is what comes back. Nothing is drawn while Studio is away, so this is seen as little as the change itself.
    LaunchedEffect(studio, navigation) {
        for (left in studio.leftOver) {
            if (navigation.currentBackStackEntry?.destination?.hasRoute<ProjectRoute>() != true) continue
            arrival.cut { navigation.toStart() }
        }
    }
}

private fun NavController.toStart() = popBackStack(HomeRoute, false)

private fun NavController.toChat(key: String) = navigate(ProjectRoute(key)) { launchSingleTop = true }

@Composable
private fun Screens(
    studio: Studio,
    navigation: NavHostController,
    arrival: Arrival,
    onPlace: (Place) -> Unit,
    onShown: () -> Unit,
) {
    val shown by rememberUpdatedState(onShown)
    val openPairing = { navigation.navigate(PairingRoute) { launchSingleTop = true } }
    // A screen further in comes a short way from the end side, and Back sends it there again. The pop pair is also
    // what a back gesture moves by hand, before it is let go.
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val slide = Motion.settle(IntOffset.VisibilityThreshold)
    NavHost(
        navigation,
        startDestination = HomeRoute,
        modifier = Modifier.graphicsLayer { alpha = if (studio.deciding) 0f else 1f },
        enterTransition = { slideInHorizontally(slide) { forward * it / SLIDE } + fadeIn(Motion.move()) },
        exitTransition = { if (arrival.cuts) fadeOut(snap()) else fadeOut(Motion.move()) },
        popEnterTransition = { fadeIn(Motion.move()) },
        popExitTransition = {
            if (arrival.cuts) fadeOut(snap())
            else slideOutHorizontally(slide) { forward * it / SLIDE } + fadeOut(Motion.move())
        },
    ) {
        composable<HomeRoute> {
            SideEffect { shown() }
            StartScreen(studio, onPlace, openPairing) { navigation.toChat(it) }
        }
        composable<ProjectRoute> {
            SideEffect { shown() }
            StudioScreen(studio, it.toRoute<ProjectRoute>().key, { navigation.toStart() }, openPairing)
        }
        composable<PairingRoute> { entry ->
            SideEffect { shown() }
            // Leaving twice in a row must not leave the screen behind it too.
            studio.pairing?.let {
                PairingScreen(it) { navigation.popBackStack(entry.toRoute<PairingRoute>(), true) }
            }
        }
    }
}

/** Read when two screens change places, and never drawn itself. */
private class Arrival {
    var cuts = false

    /** Puts another screen in front with [change], and cuts to it until the two have changed places. */
    suspend fun cut(change: suspend () -> Unit) {
        cuts = true
        change()
        repeat(2) { withFrameNanos { } }
        cuts = false
    }

    /** The same for a request from the platform. Whatever happens on the way, it is then known which screen answers. */
    suspend fun answer(studio: Studio, change: suspend () -> Unit) = cut {
        try {
            change()
        } finally {
            studio.deciding = false
        }
    }
}

/** How long the list of what was made waits for the platform, in milliseconds. */
private const val ANSWERS_WITHIN = 600L

/** A screen further in travels this part of the width. */
private const val SLIDE = 8
