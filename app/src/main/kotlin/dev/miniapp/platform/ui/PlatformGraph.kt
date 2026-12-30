package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import dev.miniapp.platform.ui.access.AccessScreen
import dev.miniapp.platform.ui.activity.ActivityScreen
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.app.AppArrival
import dev.miniapp.platform.ui.app.AppScreen
import dev.miniapp.platform.ui.app.AppViewModel
import dev.miniapp.platform.ui.command.CommandScreen
import dev.miniapp.platform.ui.first.FirstLaunch
import dev.miniapp.platform.ui.first.FirstViewModel
import dev.miniapp.platform.ui.home.LibraryScreen
import dev.miniapp.platform.ui.playground.PlaygroundScreen
import dev.miniapp.platform.ui.playground.TryAppScreen
import dev.miniapp.platform.ui.you.MomentumPlace
import dev.miniapp.platform.ui.you.SettingsPlace
import dev.miniapp.platform.ui.you.YouPlace
import dev.miniapp.screens.Licenses
import dev.miniapp.screens.LicensesScreen
import dev.miniapp.screens.Place
import kotlinx.coroutines.flow.first

/**
 * All screens of the platform, and where each one leads.
 *
 * @property still nothing moves, because animations were turned off in Android when the screens were put together.
 * @property onRequestShown called once a screen that was asked for from outside is the one to draw.
 * @property onIdea an idea from the Playground was tapped, by its ID.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
internal class PlatformGraph(
    private val navigation: PlatformNavigation,
    private val shared: SharedTransitionScope,
    private val first: FirstViewModel,
    private val add: AddViewModel,
    private val still: Boolean,
    private val onRequestShown: () -> Unit,
    private val onIdea: (String) -> Unit,
) {
    private val controller = navigation.controller

    fun build(startsFirst: Boolean): NavGraph =
        controller.createGraph(startDestination = if (startsFirst) FirstRoute else LibraryRoute) {
            places()
            fromYou()
            composable<AppRoute> { App(it) }
            composable<AccessRoute> {
                AskedFor(it)
                AccessScreen(it.toRoute<AccessRoute>().appId, controller)
            }
        }

    /** The first launch, Home and the Playground, which stand beside each other. */
    private fun NavGraphBuilder.places() {
        composable<FirstRoute> {
            FirstLaunch(
                first,
                navigation.opening,
                onTry = { controller.open(TryRoute(it)) },
                onMake = navigation::make,
                onLeave = navigation::leaveFirst,
            )
        }
        composable<LibraryRoute> {
            val visible = this
            AskedFor(it)
            Coming(Place.HOME) { navigation.coming = it }
            LibraryScreen(
                controller, add, navigation.arranging, { navigation.arranging = it }, { navigation.make(null) },
                { navigation.go(Place.DISCOVER) }, navigation::change, navigation::goOn,
                // No tile grows into a screen that a request opens.
                tileMotion = {
                    val direct = navigation.direct
                    if (still || direct != null && controller.currentBackStackEntry?.id == direct) Modifier
                    else shared.appBounds(it, visible)
                },
            )
        }
        composable<PlaygroundRoute> {
            AskedFor(it)
            Coming(Place.DISCOVER) { navigation.coming = it }
            PlaygroundScreen(
                onOpen = { controller.open(TryRoute(it)) },
                onMake = navigation::make,
                onIdea = { onIdea(it) },
            )
        }
        composable<TryRoute> { entry -> TryAppScreen(entry.toRoute<TryRoute>().packageId, controller, add) }
    }

    /** You, and what is opened from there. */
    private fun NavGraphBuilder.fromYou() {
        composable<YouRoute> {
            AskedFor(it)
            Coming(Place.YOU) { navigation.coming = it }
            YouPlace(controller, onMake = { navigation.make(null) }, onPanel = { navigation.covered = it })
        }
        composable<MomentumRoute> { entry ->
            val you = remember(entry) { controller.getBackStackEntry<YouRoute>() }
            MomentumPlace(entry.toRoute<MomentumRoute>().appId, controller, hiltViewModel(you))
        }
        composable<SettingsRoute> {
            AskedFor(it)
            SettingsPlace(controller, add)
        }
        composable<CommandRoute> { CommandScreen(controller) }
        composable<ActivityRoute> {
            AskedFor(it)
            ActivityScreen(controller)
        }
        composable<LicensesRoute> {
            val assets = LocalContext.current.assets
            LicensesScreen(remember { Licenses.of(assets) }, onBack = controller::back)
        }
    }

    @Composable
    private fun AnimatedVisibilityScope.App(entry: NavBackStackEntry) {
        val asked = navigation.isDirect(entry)
        AskedFor(entry)
        val appId = entry.toRoute<AppRoute>().appId
        val model: AppViewModel = hiltViewModel()
        // It grows out of its tile the first time only. Coming back from a screen further in, it is just there. Kept
        // with the screen, which is drawn anew each time it comes back.
        var seen by rememberSaveable { mutableStateOf(false) }
        val firstTime = remember { !seen }
        LaunchedEffect(Unit) { seen = true }
        val home = remember { controller.previousBackStackEntry?.destination?.hasRoute<LibraryRoute>() == true }
        // Whether it starts as the picture that its tile shows.
        val picture = remember { model.faces.exact(appId) != null }
        val grows = !asked && !still
        AppScreen(
            appId,
            controller,
            if (grows) shared.appBounds(appId, this, above = true, cut = picture) else Modifier,
            AppArrival(this, fromTile = grows && firstTime && home, toTile = grows && home),
            model,
        )
    }

    /** For a screen that can be asked for from outside. If it was, this tells when it is drawn and when it stands. */
    @Composable
    private fun AnimatedVisibilityScope.AskedFor(entry: NavBackStackEntry) {
        if (!navigation.isDirect(entry)) return
        SideEffect(onRequestShown)
        Settled(navigation::settled)
    }
}

/**
 * Tells [to] this place while it arrives or stands, and null again once it leaves or is gone. During a back gesture
 * the place arrives before it is the current screen.
 */
@Composable
private fun AnimatedVisibilityScope.Coming(place: Place, to: (Place?) -> Unit) {
    val tell by rememberUpdatedState(to)
    val arriving = transition.targetState == EnterExitState.Visible
    DisposableEffect(arriving) {
        if (arriving) tell(place)
        onDispose { if (arriving) tell(null) }
    }
}

/** Tells once this screen has arrived and nothing moves any more. */
@Composable
private fun AnimatedVisibilityScope.Settled(then: () -> Unit) {
    val tell by rememberUpdatedState(then)
    LaunchedEffect(Unit) {
        snapshotFlow { transition.currentState == transition.targetState }.first { it }
        tell()
    }
}
