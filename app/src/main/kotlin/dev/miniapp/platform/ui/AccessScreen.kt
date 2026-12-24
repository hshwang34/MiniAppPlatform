package dev.miniapp.platform.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.design.Heading
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.screens.QuietButton
import dev.miniapp.screens.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.assistant.ChangeNotices
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** @property manifest null when it can't be read, for example since an update of the platform with stricter rules. */
data class AppAccess(val app: InstalledApp, val manifest: Manifest?, val assistant: AssistantAccess)

@HiltViewModel
class AccessViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
) : PlatformViewModel() {
    val access = MutableStateFlow<AppAccess?>(null)

    /** Fair, so taps are saved in the order they were made. */
    private val saving = Mutex()

    fun load(appId: String) = attempt { saving.withLock { refresh(appId) } }

    fun set(appId: String, change: (AssistantAccess) -> AssistantAccess) {
        // Shown at once, so a second quick tap starts from what the first one chose.
        access.update { it?.copy(assistant = change(it.assistant)) }
        attempt {
            saving.withLock {
                try {
                    gateway.updateAssistantAccess(appId, change)
                } catch (e: Exception) {
                    refresh(appId)
                    throw e
                }
            }
        }
    }

    fun addShortcut(app: InstalledApp) = attempt {
        if (!Shortcuts.requestPin(context, app)) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "Your home screen app doesn't support shortcuts.",
        )
    }

    private suspend fun refresh(appId: String) {
        access.value = gateway.accessOf(appId)
    }
}

internal suspend fun Gateway.accessOf(appId: String): AppAccess {
    val app = app(appId)
    val manifest = try {
        Manifest.parse(app.manifestText)
    } catch (_: Exception) {
        null
    }
    return AppAccess(app, manifest, assistantAccess(appId))
}

@Composable
fun AccessScreen(appId: String, navigation: NavController, model: AccessViewModel = hiltViewModel(), removal: RemoveViewModel = hiltViewModel()) {
    val access by model.access.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val notRemoved by removal.problem.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.load(appId) }
    Removing(removal) {
        navigation.back()
        // The app's own screen has nothing to show any more.
        if (navigation.currentDestination?.hasRoute<AppRoute>() == true) navigation.back()
    }

    PlatformScaffold("Access", navigation) { padding ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(Space.L.dp),
        ) {
            ProblemCard(problem, model::dismissProblem)
            ProblemCard(notRemoved, removal::dismissProblem)
            val current = access ?: return@Column
            val name = current.app.name
            val context = LocalContext.current
            var missing by remember { mutableStateOf(ChangeNotices.missingPermission(context)) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                missing = ChangeNotices.missingPermission(context)
            }
            // The person may come back from the settings.
            LifecycleResumeEffect(Unit) {
                missing = ChangeNotices.missingPermission(context)
                onPauseOrDispose {}
            }
            Panel {
                Heading("What the assistant can do")
                Choice("Can read $name", "It can see what is saved in it.", current.assistant.read) { on ->
                    model.set(appId) { it.copy(read = on) }
                }
                HorizontalDivider()
                Choice(
                    "Can make changes",
                    "They are saved at once, deletions too. You can undo them in Activity. " +
                        "To change or delete what is saved, it also has to read.",
                    current.assistant.change,
                ) { on ->
                    model.set(appId) { it.copy(change = on) }
                    if (on) missing?.let(ask::launch)
                }
                if (current.assistant.change && missing != null) {
                    Support("Notifications are off, so you won't get a notice with Undo after each change.")
                    SmallButton("Turn on notices", { notificationSettings(context) })
                }
            }
            Panel {
                Heading("What $name can use")
                val asked = current.manifest?.access
                if (asked == null) Text("Its description can't be read, so it can't be used now. An update of it may help.")
                else if (asked.isEmpty()) Text("Nothing on this phone.")
                for (request in asked.orEmpty()) {
                    Text("Its own saved data. The developer says: ${request.reason}")
                }
                Support("It can't use the internet, your files or other mini-apps.")
            }
            QuietButton("Add to home screen", onClick = { model.addShortcut(current.app) })
            QuietButton("Remove $name", onClick = { removal.ask(appId) })
            Support("Version ${current.app.version}")
        }
    }
}

/** Android stops showing its question after two refusals, so this always leads to the settings. */
private fun notificationSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

@Composable
private fun Choice(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(on, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Space.S.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Support(detail)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}
