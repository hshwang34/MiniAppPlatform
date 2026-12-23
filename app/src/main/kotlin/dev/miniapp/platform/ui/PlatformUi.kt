package dev.miniapp.platform.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import dev.miniapp.core.Refusal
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

@Composable
fun PlatformUi(requestedApp: MutableStateFlow<String?>) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        val navigation = rememberNavController()
        val requested by requestedApp.collectAsStateWithLifecycle()
        NavHost(navigation, startDestination = LibraryRoute) {
            composable<LibraryRoute> { LibraryScreen(navigation) }
            composable<CommandRoute> { CommandScreen(navigation) }
            composable<ActivityRoute> { ActivityScreen(navigation) }
            composable<AppRoute> { AppScreen(it.toRoute<AppRoute>().appId, navigation) }
            composable<AccessRoute> { AccessScreen(it.toRoute<AccessRoute>().appId, navigation) }
        }
        LaunchedEffect(requested) {
            val appId = requested ?: return@LaunchedEffect
            requestedApp.value = null
            navigation.navigate(AppRoute(appId)) { popUpTo(LibraryRoute) }
        }
    }
}

/** A screen with a title. Main screens also get the bottom bar; others get a Back button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlatformScaffold(
    title: String,
    navigation: NavController,
    main: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (!main) TextButton(onClick = { navigation.popBackStack() }) { Text("Back") }
                },
                actions = actions,
            )
        },
        bottomBar = { if (main) MainBar(navigation) },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) { content(PaddingValues(16.dp)) }
    }
}

@Composable
private fun MainBar(navigation: NavController) {
    val entry by navigation.currentBackStackEntryAsState()
    val items = listOf(
        Triple("Library", "▦", LibraryRoute as Any),
        Triple("Command", "›_", CommandRoute),
        Triple("Activity", "↺", ActivityRoute),
    )
    NavigationBar {
        for ((label, symbol, route) in items) {
            NavigationBarItem(
                selected = entry?.destination?.hasRoute(route::class) == true,
                onClick = {
                    navigation.navigate(route) {
                        popUpTo(LibraryRoute) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Text(symbol) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
fun ProblemCard(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Text(message, Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp))
        TextButton(onClick = onDismiss) { Text("Dismiss") }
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
