package dev.miniapp.platform.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AppAccess(val app: InstalledApp, val manifest: Manifest, val assistant: AssistantAccess)

@HiltViewModel
class AccessViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProblemCard(problem, model::dismissProblem)
            val current = access ?: return@Column
            Text("What ${current.app.name} can use", style = MaterialTheme.typography.titleMedium)
            if (current.manifest.access.isEmpty()) Text("Nothing on this phone.")
            for (request in current.manifest.access) Text("Its own saved data. The developer says: ${request.reason}")
            Text("It can't use the internet, your files or other mini-apps.")

            Text("What the assistant can do", style = MaterialTheme.typography.titleMedium)
            Choice("Read ${current.app.name}", "Lets commands see what is saved in it.", current.assistant.read) { on ->
                model.set(appId) { it.copy(read = on) }
            }
            Choice(
                "Propose changes",
                "You still confirm every change before it is saved.",
                current.assistant.change,
            ) { on -> model.set(appId) { it.copy(change = on) } }
        }
    }
}

@Composable
private fun Choice(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}
