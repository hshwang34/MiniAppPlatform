package dev.miniapp.platform.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.miniapp.core.Refusal
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.Space
import dev.miniapp.platform.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object LibraryRoute
@Serializable data object CommandRoute
@Serializable data object ActivityRoute
@Serializable data class AppRoute(val appId: String)
@Serializable data class AccessRoute(val appId: String)

/** @param requestedRoute a screen to open once, from a shortcut or a notice. */
@Composable
fun PlatformUi(requestedRoute: MutableStateFlow<Any?>) {
    PlatformTheme {
        val navigation = rememberNavController()
        val requested by requestedRoute.collectAsStateWithLifecycle()
        NavHost(
            navigation,
            startDestination = LibraryRoute,
            // With animations turned off in Android, these end at once.
            enterTransition = { fadeIn(tween(MotionMillis.MOVE)) },
            exitTransition = { fadeOut(tween(MotionMillis.MOVE)) },
        ) {
            composable<LibraryRoute> { LibraryScreen(navigation) }
            composable<CommandRoute> { CommandScreen(navigation) }
            composable<ActivityRoute> { ActivityScreen(navigation) }
            composable<AppRoute> { AppScreen(it.toRoute<AppRoute>().appId, navigation) }
            composable<AccessRoute> { AccessScreen(it.toRoute<AccessRoute>().appId, navigation) }
        }
        LaunchedEffect(requested) {
            val route = requested ?: return@LaunchedEffect
            requestedRoute.value = null
            navigation.navigate(route) { popUpTo(LibraryRoute) }
        }
    }
}

/** Opens a screen once, however quickly it is tapped. */
fun NavController.open(route: Any) = navigate(route) { launchSingleTop = true }

/**
 * A screen with a title and, except on [home], a Back button. The bar grows with the text, which
 * Material's own bar does not.
 *
 * @param bottom stays in view while the content scrolls.
 */
@Composable
fun PlatformScaffold(
    title: String,
    navigation: NavController,
    home: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                    .heightIn(min = 56.dp).padding(horizontal = Space.XS.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!home) IconAction(R.drawable.ic_back, "Back") { navigation.popBackStack() }
                Heading(
                    title,
                    Modifier.weight(1f).padding(start = if (home) Space.M.dp else Space.XS.dp),
                    if (home) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge,
                )
                actions()
            }
        },
        bottomBar = {
            if (bottom != null) Box(
                Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ).padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            ) { bottom() }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
            content(PaddingValues(Space.L.dp))
        }
    }
}

/** Runs gateway work and turns every failure into a sentence for the person. */
abstract class PlatformViewModel : ViewModel() {
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    fun dismissProblem() {
        _problem.value = null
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
