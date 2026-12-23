package dev.miniapp.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.miniapp.design.MainButton
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.QuietButton
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Support
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable private data object HomeRoute
@Serializable private data object PairingRoute
@Serializable private data class ProjectRoute(val key: String)

/**
 * All of Studio, for the app that holds it to put on a screen.
 *
 * @param onExit leaves Studio.
 */
@Composable
fun StudioApp(studio: Studio, onExit: () -> Unit) = PlatformTheme {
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
    NavHost(navigation, startDestination = HomeRoute) {
        composable<HomeRoute> {
            StudioHome(studio, onExit, openPairing) { navigation.navigate(ProjectRoute(it)) { launchSingleTop = true } }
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

/** The apps that were started here, each with what it is waiting for. */
@Composable
private fun StudioHome(studio: Studio, onExit: () -> Unit, onPair: () -> Unit, onOpen: (projectKey: String) -> Unit) {
    val projects by studio.store.all.collectAsStateWithLifecycle(null)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            TopBar("Studio", demo = false, onExit)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (projects?.isEmpty() == true) item {
                    Text("Describe a small app that you would like to have. You can change it for as long as you use it.")
                }
                items(projects.orEmpty(), key = { it.key }) { project ->
                    Column(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(project.key) }
                            .heightIn(min = 48.dp).padding(vertical = 8.dp),
                    ) {
                        Text(project.title, style = MaterialTheme.typography.bodyLarge)
                        Support(if (project.scripted || ProjectStore.isDemo(project.key)) "Demo. ${project.status}" else project.status)
                    }
                }
            }
            Column(
                Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ).padding(16.dp),
                Arrangement.spacedBy(8.dp),
            ) { StartActions(studio, onPair, onOpen) }
        }
    }
}

/** What can be started now: a real app, or else pairing and the demo. */
@Composable
private fun StartActions(studio: Studio, onPair: () -> Unit, onOpen: (projectKey: String) -> Unit) {
    val pairing = studio.pairing
    if (pairing == null) {
        Support("This version can't connect to a computer, so it can't make real apps.")
    } else {
        // Nothing for the moment that it takes to read the token.
        val state = pairing.state.collectAsStateWithLifecycle().value ?: return
        if (state.isUsable) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Support(state.step.summary, Modifier.weight(1f))
                SmallButton("Computer", onPair, "Your computer and pairing")
            }
            MainButton("Make an app", onClick = { onOpen(ProjectStore.newKey()) })
            return
        }
        if (state.hasToken) Support("Your computer has to be paired again. Nothing you made or sent is lost.")
        MainButton(if (state.hasToken) "Pair again" else "Connect your computer", onPair)
    }
    if (studio.demo != null) {
        QuietButton("Try the demo", onClick = { onOpen(ProjectStore.newKey(demo = true)) })
        Support("The demo shows how making an app works. Its answers are prepared, and no AI is used.")
    }
}

private val PairingStep.summary
    get() = when (this) {
        PairingStep.CHECKING -> "Checking your computer"
        PairingStep.NOT_FOUND -> "Can't find your computer. What you send waits on this phone."
        PairingStep.SOMETHING_ELSE -> "Something else answers in place of your computer. Nothing is sent to it."
        else -> "Paired with your computer"
    }
