package dev.miniapp.platform.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.core.Refusal
import dev.miniapp.core.visibleText
import dev.miniapp.design.MainButton
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.Space
import dev.miniapp.platform.install.InstallSheet
import dev.miniapp.screens.BottomPanel
import dev.miniapp.screens.Frame
import dev.miniapp.screens.Licenses
import dev.miniapp.screens.LicensesScreen
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar
import dev.miniapp.screens.QuietButton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object FirstRoute
@Serializable data object LibraryRoute
@Serializable data object PlaygroundRoute
@Serializable data class TryRoute(val packageId: String)
@Serializable data object YouRoute
@Serializable data object CommandRoute
@Serializable data object ActivityRoute
@Serializable data object LicensesRoute
@Serializable data class AppRoute(val appId: String)
@Serializable data class AccessRoute(val appId: String)

/** What the companion may ask for: one of the platform's main places. */
internal fun routeOf(place: String?): Any? = when (place) {
    Place.HOME.name -> LibraryRoute
    Place.DISCOVER.name -> PlaygroundRoute
    Place.YOU.name -> YouRoute
    else -> null
}

/** @param requestedRoute a screen to open once, from a shortcut, a notice or the companion. */
@Composable
fun PlatformUi(requestedRoute: MutableStateFlow<Any?>, first: FirstViewModel = hiltViewModel(), add: AddViewModel = hiltViewModel()) = PlatformTheme {
    MainLook {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val isFirst by first.isFirst.collectAsStateWithLifecycle()
            // Saved, because the screens that Android restores belong to the same start.
            var start by rememberSaveable { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(isFirst) { if (start == null && isFirst != null) start = isFirst == true && requestedRoute.value == null }
            start?.let { Screens(requestedRoute, it, first, add) }
        }
    }
}

@Composable
private fun Screens(requestedRoute: MutableStateFlow<Any?>, startsFirst: Boolean, first: FirstViewModel, add: AddViewModel) {
    val navigation = rememberNavController()
    val requested by requestedRoute.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var arranging by rememberSaveable { mutableStateOf(false) }
    var studioMissing by rememberSaveable { mutableStateOf(false) }
    fun leaveFirst() {
        first.finish()
        if (navigation.isInFirstLaunch()) {
            navigation.navigate(LibraryRoute) { popUpTo(FirstRoute) { inclusive = true } }
        }
    }
    fun make(words: String?) {
        // The making chat is in the companion. The first launch is over once it opens.
        if (context.openStudio(words)) leaveFirst() else studioMissing = true
    }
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

    Box(Modifier.fillMaxSize()) {
        NavHost(
            navigation,
            startDestination = if (startsFirst) FirstRoute else LibraryRoute,
            // With animations turned off in Android, these end at once.
            enterTransition = { fadeIn(tween(MotionMillis.MOVE)) },
            exitTransition = { fadeOut(tween(MotionMillis.MOVE)) },
        ) {
            composable<FirstRoute> { FirstLaunch(first, onTry = { navigation.open(TryRoute(it)) }, onMake = ::make, onLeave = ::leaveFirst) }
            composable<LibraryRoute> { LibraryScreen(navigation, add, arranging, { arranging = it }, { make(null) }, { go(Place.DISCOVER) }) }
            composable<PlaygroundRoute> { PlaygroundScreen(onOpen = { navigation.open(TryRoute(it)) }, onMake = ::make) }
            composable<TryRoute> { entry -> TryAppScreen(entry.toRoute<TryRoute>().packageId, navigation, add) }
            composable<YouRoute> { YouPlace(navigation, add) }
            composable<CommandRoute> { CommandScreen(navigation) }
            composable<ActivityRoute> { ActivityScreen(navigation) }
            composable<LicensesRoute> { LicensesScreen(remember { Licenses.of(context.assets) }, onBack = navigation::back) }
            composable<AppRoute> { AppScreen(it.toRoute<AppRoute>().appId, navigation) }
            composable<AccessRoute> { AccessScreen(it.toRoute<AccessRoute>().appId, navigation) }
        }
        val here = navigation.currentBackStackEntryAsState().value?.destination
        val place = when {
            here == null || arranging -> null
            here.hasRoute<LibraryRoute>() -> Place.HOME
            here.hasRoute<PlaygroundRoute>() -> Place.DISCOVER
            here.hasRoute<YouRoute>() -> Place.YOU
            else -> null
        }
        // The place it shows while it leaves.
        var last by remember { mutableStateOf(Place.HOME) }
        LaunchedEffect(place) { if (place != null) last = place }
        AnimatedVisibility(
            place != null, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(MotionMillis.MOVE)) { it }, exit = slideOutVertically(tween(MotionMillis.MOVE)) { it },
        ) { PlacesBar(place ?: last, ::go) }
        AnimatedVisibility(studioMissing, enter = fadeIn(tween(MotionMillis.MOVE)), exit = fadeOut(tween(MotionMillis.MOVE))) {
            BottomPanel("Make an app", { studioMissing = false }) {
                Text(
                    "Apps are made in a second app, MiniApps Assistant, which isn't on this phone yet. Until then, you can try the ones that are ready.",
                    Modifier.padding(vertical = Space.S.dp),
                )
                MainButton("See apps to try", {
                    studioMissing = false
                    if (navigation.isInFirstLaunch()) first.look() else go(Place.DISCOVER)
                }, Modifier.padding(top = Space.S.dp))
            }
        }
        val new by add.new.collectAsStateWithLifecycle()
        // On the homepage, where the new app is.
        AnimatedVisibility(new != null && place == Place.HOME, enter = fadeIn(tween(MotionMillis.MOVE)), exit = fadeOut(tween(MotionMillis.MOVE))) {
            var app by remember { mutableStateOf(new) }
            LaunchedEffect(new) { if (new != null) app = new }
            app?.let {
                NewApp(
                    visibleText(it.name), onAccess = { add.introduced(); navigation.open(AccessRoute(it.appId)) },
                    onSetUp = if (context.companion() == OtherApp.TRUSTED) ({ add.introduced(); context.openAssistantSetUp() }) else null,
                    onClose = add::introduced,
                )
            }
        }
    }
    Question(add)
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
    LaunchedEffect(requested) {
        val route = requested ?: return@LaunchedEffect
        requestedRoute.value = null
        arranging = false
        leaveFirst()
        when (route) {
            LibraryRoute -> go(Place.HOME)
            PlaygroundRoute -> go(Place.DISCOVER)
            YouRoute -> go(Place.YOU)
            else -> navigation.navigate(route) { popUpTo(LibraryRoute) }
        }
    }
}

/** Without this, nobody would know that the assistant can use the app, and that it may not yet. */
@Composable
private fun NewApp(name: String, onAccess: () -> Unit, onSetUp: (() -> Unit)?, onClose: () -> Unit) = BottomPanel("Use $name with the assistant?", onClose) {
    Text("It can't read or change anything in $name unless you allow it. You can change that at any time.", Modifier.padding(vertical = Space.S.dp))
    MainButton("Choose access", onAccess, Modifier.padding(top = Space.S.dp))
    if (onSetUp != null) QuietButton("Set up the assistant", onSetUp, Modifier.padding(top = Space.S.dp))
}

/** The platform's own question. Nothing is installed without it, wherever the package comes from. */
@Composable
private fun Question(add: AddViewModel) {
    val asked by add.asked.collectAsStateWithLifecycle()
    val now = asked ?: return
    val plan by now.question.plan.collectAsStateWithLifecycle()
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        // Nothing may be drawn over the question or its buttons by another app.
        window?.setHideOverlayWindows(true)
        onDispose { window?.setHideOverlayWindows(false) }
    }
    plan?.let { InstallSheet(it, now.from, onInstall = { now.question.install(it) }, onClose = { now.question.leave() }) }
}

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

    protected fun attempt(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            _problem.value = e.message
        } catch (_: Exception) {
            _problem.value = "Something went wrong. Please try again."
        }
    }
}
