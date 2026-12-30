package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import dev.miniapp.core.Refusal
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.Space
import dev.miniapp.design.rememberHaptics
import dev.miniapp.platform.install.InstallSheet
import dev.miniapp.platform.playground.IDEAS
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
import dev.miniapp.platform.ui.question.Asking
import dev.miniapp.platform.ui.question.GuardedFromOverlays
import dev.miniapp.platform.ui.studio.AppToChange
import dev.miniapp.platform.ui.studio.openStudio
import dev.miniapp.platform.ui.you.MomentumPlace
import dev.miniapp.platform.ui.you.SettingsPlace
import dev.miniapp.platform.ui.you.YouPlace
import dev.miniapp.screens.BottomPanel
import dev.miniapp.screens.DesignArt
import dev.miniapp.screens.Frame
import dev.miniapp.screens.IdeaSheet
import dev.miniapp.screens.Licenses
import dev.miniapp.screens.LicensesScreen
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar
import dev.miniapp.screens.SETTINGS
import dev.miniapp.screens.barHeight
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object FirstRoute
@Serializable data object LibraryRoute
@Serializable data object PlaygroundRoute
@Serializable data class TryRoute(val packageId: String)
@Serializable data object YouRoute
@Serializable data object SettingsRoute
@Serializable data class MomentumRoute(val appId: String)
@Serializable data object CommandRoute
@Serializable data object ActivityRoute
@Serializable data object LicensesRoute
@Serializable data class AppRoute(val appId: String)
@Serializable data class AccessRoute(val appId: String)

/** What the online part may ask for: one of the platform's main places, or Settings. */
internal fun routeOf(place: String?): Any? = when (place) {
    Place.HOME.name -> LibraryRoute
    Place.DISCOVER.name -> PlaygroundRoute
    Place.YOU.name -> YouRoute
    SETTINGS -> SettingsRoute
    else -> null
}

/**
 * @param requestedRoute a screen to open once, from a shortcut, a notice or the online part.
 * @param onReady called once it is known which screen comes first. Until then there is nothing to draw.
 * @param onRequestShown called once a screen that was asked for later is the one to draw.
 */
@Composable
fun PlatformUi(
    requestedRoute: MutableStateFlow<Any?>, onReady: () -> Unit = {}, onRequestShown: () -> Unit = {},
    first: FirstViewModel = hiltViewModel(), add: AddViewModel = hiltViewModel(),
) = PlatformTheme {
    MainLook {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val isFirst by first.isFirst.collectAsStateWithLifecycle()
            // Saved, because the screens that Android restores belong to the same start.
            var start by rememberSaveable { mutableStateOf<Boolean?>(null) }
            // True when another app asked for the first screen. Read before that request is used up.
            var asked by remember { mutableStateOf(false) }
            LaunchedEffect(isFirst) {
                if (start == null && isFirst != null) {
                    asked = requestedRoute.value != null
                    start = isFirst == true && !asked
                }
            }
            start?.let {
                // The first screen fades in on the board, which Android's own opening screen has the color of. One that
                // another app asked for takes that app's place at once, so the two read as one.
                val there = remember { Animatable(if (asked) 1f else 0f) }
                LaunchedEffect(there) { onReady(); there.animateTo(1f, Motion.move()) }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = there.value }) { Screens(requestedRoute, it, first, add, onRequestShown) }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Screens(requestedRoute: MutableStateFlow<Any?>, startsFirst: Boolean, first: FirstViewModel, add: AddViewModel, onRequestShown: () -> Unit) {
    val navigation = rememberNavController()
    val context = LocalContext.current
    // The screen that a request has just opened, by the ID of its place in the back stack. It replaces what was
    // there at once, with nothing moving or fading between the two: the person comes from another app and never saw
    // the screen before it.
    var direct by remember { mutableStateOf<String?>(null) }
    val shown by rememberUpdatedState(onRequestShown)
    var arranging by rememberSaveable { mutableStateOf(false) }
    // What just happened, in a few words. It is told above the bar, whichever screen is left to tell it.
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    val still = motionOff()
    // A place that is on its way in while another screen is still the current one: a back gesture uncovers it before
    // it is let go. Its bar belongs to it from then on, and leaves again if the gesture is given up.
    var coming by remember { mutableStateOf<Place?>(null) }
    // An idea from the Playground that was tapped, by its ID. It is asked about before anything is made.
    var idea by rememberSaveable { mutableStateOf<String?>(null) }
    fun leaveFirst() {
        first.finish()
        if (navigation.isInFirstLaunch()) {
            navigation.navigate(LibraryRoute) { popUpTo(FirstRoute) { inclusive = true } }
        }
    }
    // True from the tap that opens the making chat until that chat covers this screen. It runs in another process, and a
    // cold one takes a second or two. Until then the button that was tapped stays pressed, and the first launch stays in
    // place: Home in between would look as if the words were lost.
    var opening by remember { mutableStateOf(false) }
    fun openChat(words: String? = null, change: AppToChange? = null, goOn: String? = null) {
        if (opening) return
        // The first launch is over once the making chat has opened.
        context.openStudio(words, change, goOn)
        opening = true
    }
    fun make(words: String?) = openChat(words)
    fun change(appId: String, name: String) = openChat(change = AppToChange(appId, name))
    fun goOn(draft: String) = openChat(goOn = draft)
    if (opening) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            val wasFirst = navigation.isInFirstLaunch()
            leaveFirst()
            // Home is there at once when the person comes back, as a screen that was asked for.
            if (wasFirst) direct = navigation.currentBackStackEntry?.id
            opening = false
        }
        // Whatever goes wrong there, nothing here stays held.
        LaunchedEffect(Unit) {
            delay(OPENING_MILLIS)
            leaveFirst()
            opening = false
        }
    }
    /** A panel is up on You. The bar lies over every screen, so it makes room. */
    var covered by remember { mutableStateOf(false) }
    fun go(place: Place) {
        when (place) {
            Place.MAKE -> make(null)
            Place.HOME -> navigation.popBackStack(LibraryRoute, inclusive = false)
            else -> navigation.navigate(if (place == Place.YOU) YouRoute else PlaygroundRoute) {
                popUpTo(LibraryRoute) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    CompositionLocalProvider(LocalTell provides { notice = it }) { Box(Modifier.fillMaxSize()) {
        // A tile and its app share their bounds, so one grows into the other.
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            val shared = this
            val store = checkNotNull(LocalViewModelStoreOwner.current).viewModelStore
            val graph = remember(navigation) {
                navigation.createGraph(startDestination = if (startsFirst) FirstRoute else LibraryRoute) {
                    composable<FirstRoute> { FirstLaunch(first, opening, onTry = { navigation.open(TryRoute(it)) }, onMake = ::make, onLeave = ::leaveFirst) }
                    composable<LibraryRoute> {
                        val visible = this
                        if (it.id == direct) Asked(shown) { direct = null }
                        Coming(Place.HOME) { coming = it }
                        LibraryScreen(
                            navigation, add, arranging, { arranging = it }, { make(null) }, { go(Place.DISCOVER) }, ::change, ::goOn,
                            // No tile grows into a screen that a request opens.
                            tileMotion = { if (still || direct != null && navigation.currentBackStackEntry?.id == direct) Modifier else shared.appBounds(it, visible) },
                        )
                    }
                    composable<PlaygroundRoute> {
                        if (it.id == direct) Asked(shown) { direct = null }
                        Coming(Place.DISCOVER) { coming = it }
                        PlaygroundScreen(onOpen = { navigation.open(TryRoute(it)) }, onMake = ::make, onIdea = { idea = it })
                    }
                    composable<TryRoute> { entry -> TryAppScreen(entry.toRoute<TryRoute>().packageId, navigation, add) }
                    composable<YouRoute> {
                        if (it.id == direct) Asked(shown) { direct = null }
                        Coming(Place.YOU) { coming = it }
                        YouPlace(navigation, onMake = { make(null) }, onPanel = { covered = it })
                    }
                    composable<MomentumRoute> { entry ->
                        val you = remember(entry) { navigation.getBackStackEntry<YouRoute>() }
                        MomentumPlace(entry.toRoute<MomentumRoute>().appId, navigation, hiltViewModel(you))
                    }
                    composable<SettingsRoute> {
                        if (it.id == direct) Asked(shown) { direct = null }
                        SettingsPlace(navigation, add)
                    }
                    composable<CommandRoute> { CommandScreen(navigation) }
                    composable<ActivityRoute> {
                        if (it.id == direct) Asked(shown) { direct = null }
                        ActivityScreen(navigation)
                    }
                    composable<LicensesRoute> { LicensesScreen(remember { Licenses.of(context.assets) }, onBack = navigation::back) }
                    composable<AppRoute> {
                        val asked = it.id == direct
                        if (asked) Asked(shown) { direct = null }
                        val appId = it.toRoute<AppRoute>().appId
                        val model: AppViewModel = hiltViewModel()
                        // It grows out of its tile the first time only. Coming back from a screen further in, it is
                        // just there. Kept with the screen, which is drawn anew each time it comes back.
                        var seen by rememberSaveable { mutableStateOf(false) }
                        val first = remember { !seen }
                        LaunchedEffect(Unit) { seen = true }
                        val home = remember { navigation.previousBackStackEntry?.destination?.hasRoute<LibraryRoute>() == true }
                        // Whether it starts as the picture that its tile shows.
                        val picture = remember { model.faces.exact(appId) != null }
                        val grows = !asked && !still
                        AppScreen(
                            appId, navigation, if (grows) shared.appBounds(appId, this, above = true, cut = picture) else Modifier,
                            AppArrival(this, fromTile = grows && first && home, toTile = grows && home), model,
                        )
                    }
                    composable<AccessRoute> {
                        if (it.id == direct) Asked(shown) { direct = null }
                        AccessScreen(it.toRoute<AccessRoute>().appId, navigation)
                    }
                }.also { graph ->
                    // On a start from outside, the screen that was asked for is there in the first frame, with Home
                    // behind it for Back. Home itself is never drawn on the way.
                    val route = requestedRoute.value ?: return@also
                    requestedRoute.value = null
                    first.finish()
                    // As the host below does it, which then finds both in place.
                    navigation.setViewModelStore(store)
                    navigation.graph = graph
                    if (route != LibraryRoute && navigation.currentDestination?.hasRoute<LibraryRoute>() == true) {
                        navigation.navigate(route) { popUpTo(LibraryRoute); launchSingleTop = true }
                    }
                }
            }
            NavHost(
                navigation, graph,
                // With animations turned off in Android, a screen is there at once: these would run their time all the
                // same. The two for going back also follow the back gesture, which can turn around at any point.
                enterTransition = { if (still || targetState.id == direct) EnterTransition.None else arriving(back = false) },
                exitTransition = { if (still || targetState.id == direct) ExitTransition.None else leaving(back = false) },
                popEnterTransition = { if (still) EnterTransition.None else arriving(back = true) },
                popExitTransition = { if (still) ExitTransition.None else leaving(back = true) },
            )
        }
        val here = navigation.currentBackStackEntryAsState().value?.destination
        val place = when {
            here == null || arranging || covered -> null
            here.hasRoute<LibraryRoute>() -> Place.HOME
            here.hasRoute<PlaygroundRoute>() -> Place.DISCOVER
            here.hasRoute<YouRoute>() -> Place.YOU
            else -> coming
        }
        // The place it shows while it leaves.
        var last by remember { mutableStateOf(Place.HOME) }
        LaunchedEffect(place) { if (place != null) last = place }
        // With animations turned off it is there or gone in the same frame as its place. Even with nothing to play,
        // the visibility below would take a frame longer.
        if (still) {
            if (place != null) PlacesBar(place, ::go, Modifier.align(Alignment.BottomCenter), opening = opening)
        } else AnimatedVisibility(
            place != null, Modifier.align(Alignment.BottomCenter),
            // With a screen that was asked for it is in its place at once.
            enter = if (direct != null) EnterTransition.None else slideInVertically(Motion.settle(IntOffset.VisibilityThreshold)) { it },
            // Under a screen that was asked for it is gone at once, like the place it belonged to.
            exit = if (direct != null) ExitTransition.None else slideOutVertically(Motion.settle(IntOffset.VisibilityThreshold)) { it },
        ) { PlacesBar(place ?: last, ::go, opening = opening) }
        val picked = IDEAS.find { it.idea.id == idea }
        // The one it shows while it leaves.
        var lastIdea by remember { mutableStateOf(picked) }
        if (picked != null) lastIdea = picked
        AnimatedVisibility(picked != null, enter = fadeIn(Motion.move()), exit = fadeOut(Motion.move())) {
            lastIdea?.let { shown ->
                IdeaSheet(shown.idea, onMake = { idea = null; make(shown.idea.words) }, onClose = { idea = null }) { DesignArt(shown.design) }
            }
        }
        Notice(
            notice,
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = if (place != null) barHeight() + Space.S.dp else Space.L.dp),
        ) { notice = null }
    } }
    Question(add)
    // An app that could not be added is felt once, wherever the reason is shown.
    val notAdded by add.problem.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()
    LaunchedEffect(notAdded) { if (notAdded != null) haptics.reject() }
    // Over any screen: an app asks from its own screen, and the access screen asks before some of its switches.
    Asking()

    val added by add.added.collectAsStateWithLifecycle()
    LaunchedEffect(added) {
        if (added == null) return@LaunchedEffect
        // In the first launch the gallery goes on, and otherwise the new app is shown in its place.
        if (navigation.popBackStack(FirstRoute, inclusive = false)) {
            first.added()
            add.shown()
            // One thing at a time. You leads to the access and to the set-up too.
            add.introducedAll()
        } else navigation.popBackStack(LibraryRoute, inclusive = false)
    }
    // Not tied to this screen being shown. What is asked for while another app is in front is answered before this one
    // is drawn again, so the screen that was left here isn't seen on the way.
    LaunchedEffect(navigation) {
        requestedRoute.collect { route ->
            if (route == null) return@collect
            requestedRoute.value = null
            arranging = false
            leaveFirst()
            when (route) {
                LibraryRoute, PlaygroundRoute, YouRoute -> {
                    go(if (route == LibraryRoute) Place.HOME else if (route == YouRoute) Place.YOU else Place.DISCOVER)
                    // The place stands there at once, like any screen that is asked for: the person comes from another
                    // app, and the place that was left here is not seen on the way.
                    direct = navigation.currentBackStackEntry?.id
                }
                else -> {
                    navigation.navigate(route) { popUpTo(LibraryRoute) }
                    direct = navigation.currentBackStackEntry?.id
                }
            }
        }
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

/** For a screen that was asked for from outside: tells [shown] as soon as it is the one to draw, and [settled] once it stands. */
@Composable
private fun AnimatedVisibilityScope.Asked(shown: () -> Unit, settled: () -> Unit) {
    SideEffect(shown)
    Settled(settled)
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

/** The platform's own question. Nothing is installed without it, wherever the package comes from. */
@Composable
private fun Question(add: AddViewModel) {
    val asked by add.asked.collectAsStateWithLifecycle()
    val now = asked ?: return
    val plan by now.question.plan.collectAsStateWithLifecycle()
    // Nothing may be drawn over the question or its buttons by another app.
    GuardedFromOverlays()
    plan?.let { InstallSheet(it, now.from, add.catalog, onInstall = { now.question.install(it) }, onClose = { now.question.leave() }) }
}

private enum class Depth { PLACE, APP, INNER }

/** The three places and the first launch stand beside each other. An app is opened from them, and the rest is further in. */
private fun NavBackStackEntry.depth() = destination.run {
    when {
        hasRoute<AppRoute>() -> Depth.APP
        hasRoute<LibraryRoute>() || hasRoute<PlaygroundRoute>() || hasRoute<YouRoute>() || hasRoute<FirstRoute>() -> Depth.PLACE
        else -> Depth.INNER
    }
}

/** How long a button that opens the making chat stays pressed at most, if that chat never covers this screen. */
private const val OPENING_MILLIS = 3000L

/** How far a screen further in travels, as a part of the width. */
private const val SHORT_WAY = 10

/** A screen further in comes a short way from the end side. Everything else only fades in. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.arriving(back: Boolean): EnterTransition =
    if (!back && targetState.depth() == Depth.INNER) {
        slideIntoContainer(SlideDirection.Start, Motion.settle(IntOffset.VisibilityThreshold)) { it / SHORT_WAY } + fadeIn(Motion.move())
    } else fadeIn(Motion.move())

private fun AnimatedContentTransitionScope<NavBackStackEntry>.leaving(back: Boolean): ExitTransition = when {
    // It goes back the way it came.
    back && initialState.depth() == Depth.INNER ->
        slideOutOfContainer(SlideDirection.End, Motion.settle(IntOffset.VisibilityThreshold)) { it / SHORT_WAY } + fadeOut(Motion.move())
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
private fun SharedTransitionScope.appBounds(appId: String, visible: AnimatedVisibilityScope, above: Boolean = false, cut: Boolean = false): Modifier =
    Modifier.sharedBounds(
        rememberSharedContentState("app:$appId"), visible,
        enter = if (above && cut) EnterTransition.None else fadeIn(Motion.tap()),
        // The tile goes once the app covers it.
        exit = fadeOut(Motion.tap(if (above) MotionMillis.MOVE + MotionMillis.TAP else MotionMillis.TAP)),
        boundsTransform = { _, _ -> Motion.settle(Rect.VisibilityThreshold) },
        resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
        zIndexInOverlay = if (above) 1f else 0f,
        clipInOverlayDuringTransition = OverlayClip(MaterialTheme.shapes.large),
    )

private fun NavController.isInFirstLaunch() = try {
    getBackStackEntry(FirstRoute)
    true
} catch (_: IllegalArgumentException) {
    false
}

/** Opens a screen once, however quickly it is tapped. */
fun NavController.open(route: Any) = navigate(route) { launchSingleTop = true }

/** Goes back once, however quickly it is tapped. The first screen always stays. */
fun NavController.back() {
    if (previousBackStackEntry != null) popBackStack()
}

/** A screen with a title and a Back button. */
@Composable
fun PlatformScaffold(
    title: String,
    navigation: NavController,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Frame(title, onBack = navigation::back, actions = actions) {
    Column(Modifier.weight(1f)) { content(PaddingValues(Space.L.dp)) }
}

/** Runs gateway work and turns every failure into a sentence for the person. */
abstract class PlatformViewModel : ViewModel() {
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    fun dismissProblem() {
        _problem.value = null
    }

    protected fun tell(problem: String) {
        _problem.value = problem
    }

    protected fun attempt(block: suspend () -> Unit) = viewModelScope.launch { tellingProblems(block) }

    /**
     * Like [attempt], for each value of [flow]. A newer value ends the work for the one before it, so an old answer
     * never comes last. Only for work that can stop half-way, such as reading.
     */
    protected fun <T> attemptLatest(flow: Flow<T>, block: suspend (T) -> Unit) = viewModelScope.launch {
        flow.collectLatest { tellingProblems { block(it) } }
    }

    protected suspend fun tellingProblems(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            _problem.value = e.message
        } catch (_: Exception) {
            _problem.value = "That didn't work. Try again."
        }
    }
}
