package dev.miniapp.studio

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.miniapp.design.Motion
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Place
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable private data object HomeRoute
@Serializable private data object PairingRoute
@Serializable private data class ProjectRoute(val key: String)

/**
 * All of Studio, for the app that holds it to put on a screen.
 *
 * @param onPlace leaves for one of the platform's places. Studio itself is [Place.MAKE].
 */
@Composable
fun StudioApp(studio: Studio, onPlace: (Place) -> Unit) = PlatformTheme { MainLook { Studio(studio, onPlace) } }

@Composable
private fun Studio(studio: Studio, onPlace: (Place) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(studio, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            studio.pairing?.check()
            try {
                studio.refreshInstalled()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The platform can't be asked, or storage is full. The chat says so when it matters.
            }
        }
    }
    val navigation = rememberNavController()
    val openPairing = { navigation.navigate(PairingRoute) { launchSingleTop = true } }
    // Words from the platform belong on the start screen, whatever is open.
    LaunchedEffect(studio, navigation) { studio.toStart.collect { navigation.popBackStack(HomeRoute, false) } }
    // Make was asked for again. Only a chat with nothing left to do gives way to the start.
    LaunchedEffect(studio, navigation) {
        for (ask in studio.asked) {
            val open = navigation.currentBackStackEntry?.takeIf { it.destination.hasRoute<ProjectRoute>() } ?: continue
            if (!studio.store.read(open.toRoute<ProjectRoute>().key).isUnderWay) navigation.popBackStack(HomeRoute, false)
        }
    }
    // A screen further in comes a short way from the end side, and Back sends it there again. The pop pair is also
    // what a back gesture moves by hand, before it is let go.
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    NavHost(
        navigation, startDestination = HomeRoute,
        enterTransition = { slideInHorizontally(Motion.settle(IntOffset.VisibilityThreshold)) { forward * it / SLIDE } + fadeIn(Motion.move()) },
        exitTransition = { fadeOut(Motion.move()) },
        popEnterTransition = { fadeIn(Motion.move()) },
        popExitTransition = { slideOutHorizontally(Motion.settle(IntOffset.VisibilityThreshold)) { forward * it / SLIDE } + fadeOut(Motion.move()) },
    ) {
        composable<HomeRoute> {
            StartScreen(studio, onPlace, openPairing) { navigation.navigate(ProjectRoute(it)) { launchSingleTop = true } }
        }
        composable<ProjectRoute> {
            StudioScreen(studio, it.toRoute<ProjectRoute>().key, { navigation.popBackStack(HomeRoute, false) }, openPairing)
        }
        composable<PairingRoute> { entry ->
            // Leaving twice in a row must not leave the screen behind it too.
            studio.pairing?.let { PairingScreen(it) { navigation.popBackStack(entry.toRoute<PairingRoute>(), true) } }
        }
    }
}

/** A screen further in travels this part of the width. */
private const val SLIDE = 8
