package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import dev.miniapp.design.Motion
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.Space
import dev.miniapp.design.lastShown
import dev.miniapp.design.rememberHaptics
import dev.miniapp.platform.install.InstallSheet
import dev.miniapp.platform.playground.IDEAS
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.first.FirstViewModel
import dev.miniapp.platform.ui.question.Asking
import dev.miniapp.platform.ui.question.GuardedFromOverlays
import dev.miniapp.screens.DesignArt
import dev.miniapp.screens.IdeaSheet
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.barHeight
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * @param requestedRoute a screen to open once, from a shortcut, a notice or the online part.
 * @param onReady called once it is known which screen comes first. Until then there is nothing to draw.
 * @param onRequestShown called once a screen that was asked for later is the one to draw.
 */
@Composable
fun PlatformUi(
    requestedRoute: MutableStateFlow<Any?>,
    onReady: () -> Unit = {},
    onRequestShown: () -> Unit = {},
    first: FirstViewModel = hiltViewModel(),
    add: AddViewModel = hiltViewModel(),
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
                LaunchedEffect(there) {
                    onReady()
                    there.animateTo(1f, Motion.move())
                }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = there.value }) {
                    Screens(requestedRoute, it, first, add, onRequestShown)
                }
            }
        }
    }
}

/** The screens, and over all of them the bar, a picked idea, a notice and the questions. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Screens(
    requestedRoute: MutableStateFlow<Any?>,
    startsFirst: Boolean,
    first: FirstViewModel,
    add: AddViewModel,
    onRequestShown: () -> Unit,
) {
    val navigation = rememberPlatformNavigation(first)
    val still = motionOff()
    // What just happened, in a few words. It is told above the bar, whichever screen is left to tell it.
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    // An idea from the Playground that was tapped, by its ID. It is asked about before anything is made.
    var idea by rememberSaveable { mutableStateOf<String?>(null) }
    val requestShown by rememberUpdatedState(onRequestShown)

    CompositionLocalProvider(LocalTell provides { notice = it }) {
        Box(Modifier.fillMaxSize()) {
            // A tile and its app share their bounds, so one grows into the other.
            SharedTransitionLayout(Modifier.fillMaxSize()) {
                val store = checkNotNull(LocalViewModelStoreOwner.current).viewModelStore
                val graph = remember(navigation) {
                    PlatformGraph(navigation, this, first, add, still, { requestShown() }, { idea = it })
                        .build(startsFirst)
                        .also { navigation.controller.startOn(requestedRoute, it, store, first) }
                }
                PlatformHost(navigation, graph, still)
            }
            val place = navigation.place()
            PlatformBar(
                place,
                still,
                direct = navigation.direct != null,
                navigation.opening,
                navigation::go,
                Modifier.align(Alignment.BottomCenter),
            )
            PickedIdea(idea, onMake = {
                idea = null
                navigation.make(it)
            }, onClose = { idea = null })
            Notice(
                notice,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = if (place != null) barHeight() + Space.S.dp else Space.L.dp),
            ) { notice = null }
        }
    }
    Question(add)
    // Over any screen: an app asks from its own screen, and the access screen asks before some of its switches.
    Asking()
    AfterAdding(add, first, navigation.controller)
    // Not tied to this screen being shown. What is asked for while another app is in front is answered before this one
    // is drawn again, so the screen that was left here isn't seen on the way.
    LaunchedEffect(navigation) {
        requestedRoute.collect { route ->
            if (route == null) return@collect
            requestedRoute.value = null
            navigation.show(route)
        }
    }
}

/**
 * On a start from outside, the screen that was asked for is there in the first frame, with Home behind it for Back.
 * Home itself is never drawn on the way. That is why this can't wait for an effect, which runs only after Home has been
 * put together.
 */
private fun NavHostController.startOn(
    requestedRoute: MutableStateFlow<Any?>,
    graph: NavGraph,
    store: ViewModelStore,
    first: FirstViewModel,
) {
    val route = requestedRoute.value ?: return
    requestedRoute.value = null
    first.finish()
    // As the host does it, which then finds both in place.
    setViewModelStore(store)
    this.graph = graph
    if (route != LibraryRoute && currentDestination?.hasRoute<LibraryRoute>() == true) {
        navigate(route) {
            popUpTo(LibraryRoute)
            launchSingleTop = true
        }
    }
}

@Composable
private fun PlatformHost(navigation: PlatformNavigation, graph: NavGraph, still: Boolean) = NavHost(
    navigation.controller,
    graph,
    // With animations turned off in Android, a screen is there at once: these would run their time all the same. The
    // two for going back also follow the back gesture, which can turn around at any point.
    enterTransition = {
        if (still || navigation.isDirect(targetState)) EnterTransition.None else arriving(back = false)
    },
    exitTransition = { if (still || navigation.isDirect(targetState)) ExitTransition.None else leaving(back = false) },
    popEnterTransition = { if (still) EnterTransition.None else arriving(back = true) },
    popExitTransition = { if (still) ExitTransition.None else leaving(back = true) },
)

/** @param id of the idea that was tapped, or null while there is none. */
@Composable
private fun PickedIdea(id: String?, onMake: (words: String) -> Unit, onClose: () -> Unit) {
    val picked = IDEAS.find { it.idea.id == id }
    val shown = lastShown(picked)
    AnimatedVisibility(picked != null, enter = fadeIn(Motion.move()), exit = fadeOut(Motion.move())) {
        if (shown != null) IdeaSheet(shown.idea, onMake = { onMake(shown.idea.words) }, onClose) {
            DesignArt(shown.design)
        }
    }
}

/** What follows once an app was added, from wherever it came, or could not be. */
@Composable
private fun AfterAdding(add: AddViewModel, first: FirstViewModel, controller: NavController) {
    // An app that could not be added is felt once, wherever the reason is shown.
    val notAdded by add.problem.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()
    LaunchedEffect(notAdded) { if (notAdded != null) haptics.reject() }

    val added by add.added.collectAsStateWithLifecycle()
    LaunchedEffect(added) {
        if (added == null) return@LaunchedEffect
        // In the first launch the gallery goes on, and otherwise the new app is shown in its place.
        if (controller.popBackStack(FirstRoute, inclusive = false)) {
            first.added()
            add.shown()
            // One thing at a time. You leads to the access and to the set-up too.
            add.introducedAll()
        } else controller.popBackStack(LibraryRoute, inclusive = false)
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
    plan?.let {
        InstallSheet(
            it,
            now.from,
            add.catalog,
            onInstall = { now.question.install(it) },
            onClose = { now.question.leave() },
        )
    }
}
