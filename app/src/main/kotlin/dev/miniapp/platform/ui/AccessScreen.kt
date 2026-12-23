package dev.miniapp.platform.ui

import android.content.Context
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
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
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.Shortcuts
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AppAccess(val app: InstalledApp, val manifest: Manifest, val assistant: AssistantAccess)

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
        val app = gateway.app(appId)
        access.value = AppAccess(app, Manifest.parse(app.manifestText), gateway.assistantAccess(appId))
    }
}

@Composable
fun AccessScreen(appId: String, navigation: NavController, model: AccessViewModel = hiltViewModel()) {
    val access by model.access.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.load(appId) }

    PlatformScaffold("Access", navigation) { padding ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(Space.L.dp),
        ) {
            ProblemCard(problem, model::dismissProblem)
            val current = access ?: return@Column
            val name = current.app.name
            Panel {
                Heading("What the assistant can do")
                Choice("Can read $name", "It can see what is saved in it.", current.assistant.read) { on ->
                    model.set(appId) { it.copy(read = on) }
                }
                HorizontalDivider()
                Choice(
                    "Can suggest changes",
                    "You approve each one before it is saved. The basic change and delete tools also need " +
                        "the switch above.",
                    current.assistant.change,
                ) { on -> model.set(appId) { it.copy(change = on) } }
            }
            Panel {
                Heading("What $name can use")
                if (current.manifest.access.isEmpty()) Text("Nothing on this phone.")
                for (request in current.manifest.access) {
                    Text("Its own saved data. The developer says: ${request.reason}")
                }
                Support("It can't use the internet, your files or other mini-apps.")
            }
            QuietButton("Add to home screen", onClick = { model.addShortcut(current.app) })
            Support("Version ${current.app.version}")
        }
    }
}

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
