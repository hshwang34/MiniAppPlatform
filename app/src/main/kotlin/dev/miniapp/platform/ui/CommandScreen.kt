package dev.miniapp.platform.ui

import android.os.SystemClock
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.RecordChange
import dev.miniapp.core.Snapshot
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolInput
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.argumentsFrom
import dev.miniapp.core.inputs
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class AppTools(val app: InstalledApp, val tools: List<Tool>)

data class CommandState(
    val apps: List<AppTools>? = null,
    val appId: String? = null,
    val toolName: String? = null,
    val typed: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val result: String? = null,
    val waiting: PendingChange? = null,
) {
    val app get() = apps?.find { it.app.appId == appId }
    val tool get() = app?.tools?.find { it.name == toolName }
}

/** Stands in for the voice agent: it uses the same gateway calls, with typed input instead of AI. */
@HiltViewModel
class CommandViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val state = MutableStateFlow(CommandState())

    init {
        gateway.version.onEach { attempt { loadApps() } }.launchIn(viewModelScope)
    }

    private suspend fun loadApps() {
        val apps = gateway.apps().map { AppTools(it, Manifest.parse(it.manifestText).tools) }
        state.update { it.copy(apps = apps, appId = it.appId ?: apps.singleOrNull()?.app?.appId) }
    }

    fun chooseApp(appId: String) = state.update { CommandState(apps = it.apps, appId = appId) }

    fun chooseTool(name: String) = state.update { CommandState(it.apps, it.appId, toolName = name) }

    fun type(input: String, text: String) = state.update { it.copy(typed = it.typed + (input to text)) }

    fun run() = busy {
        val current = state.value
        val appId = current.appId ?: return@busy
        val tool = current.tool ?: return@busy
        when (val outcome = gateway.callTool(appId, tool.name, tool.argumentsFrom(current.typed))) {
            is ToolOutcome.NeedsConfirmation -> state.update { it.copy(waiting = outcome.change) }
            // Only what a real assistant would get, so this screen shows the true limits of its access.
            else -> state.update { it.copy(result = readable(outcome.forAssistant)) }
        }
    }

    fun confirm(change: PendingChange) = busy {
        gateway.confirm(change.changeId)
        state.update { it.copy(result = "Saved. You can undo this in Activity.") }
    }

    fun cancel(change: PendingChange) = busy {
        gateway.cancel(change.changeId)
        state.update { it.copy(result = "Cancelled. Nothing was saved.") }
    }

    private fun busy(block: suspend () -> Unit) {
        if (state.value.busy) return
        dismissProblem()
        state.update { it.copy(busy = true, result = null) }
        attempt {
            // Whatever happens next, the preview on screen has been used.
            state.update { it.copy(waiting = null) }
            try {
                block()
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    private fun readable(result: JsonObject): String {
        val texts = (result["content"] as? JsonArray).orEmpty()
            .mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }
        return texts.joinToString("\n").ifEmpty { "The tool finished." }
    }
}

@Composable
fun CommandScreen(navigation: NavController, model: CommandViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()

    PlatformScaffold("Command", navigation, main = true) { padding ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.apps?.isEmpty() == true) Text("Install a mini-app first.")
            Choices("App", state.apps.orEmpty(), { it.app.name }, { it.app.appId == state.appId }, !state.busy) {
                model.chooseApp(it.app.appId)
            }
            Choices("Tool", state.app?.tools.orEmpty(), { it.label }, { it.name == state.toolName }, !state.busy) {
                model.chooseTool(it.name)
            }
            state.tool?.let { tool ->
                Text(tool.description)
                for (input in tool.inputs) InputField(input, state.typed[input.name].orEmpty()) {
                    model.type(input.name, it)
                }
                Button(onClick = { model.run() }, enabled = !state.busy && state.waiting == null) {
                    Text(if (state.busy) "Working…" else "Run")
                }
            }
            ProblemCard(problem, model::dismissProblem)
            state.waiting?.let { ConfirmCard(it, { model.confirm(it) }, { model.cancel(it) }) }
            state.result?.let { Card(Modifier.fillMaxWidth()) { Text(it, Modifier.padding(16.dp)) } }
        }
    }
}

@Composable
private fun <T> Choices(
    title: String,
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    enabled: Boolean,
    onChoose: (T) -> Unit,
) {
    if (options.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for (option in options) {
            FilterChip(selected(option), { onChoose(option) }, { Text(label(option)) }, enabled = enabled)
        }
    }
}

@Composable
private fun InputField(input: ToolInput, value: String, onChange: (String) -> Unit) {
    val hint = listOfNotNull(
        input.description,
        input.options.takeIf { it.isNotEmpty() }?.joinToString(prefix = "One of: "),
        "Optional".takeUnless { input.required },
    ).joinToString(" ")
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(input.label) },
        supportingText = { if (hint.isNotEmpty()) Text(hint) },
    )
}

@Composable
private fun ConfirmCard(change: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
    var secondsLeft by remember(change) { mutableLongStateOf(secondsUntil(change.expiresAt)) }
    LaunchedEffect(change) {
        while (secondsLeft > 0) {
            delay(250)
            secondsLeft = secondsUntil(change.expiresAt)
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Change ${change.appName}?", style = MaterialTheme.typography.titleMedium)
            for (item in change.changes) ChangePreview(item)
            Text(
                if (secondsLeft > 0) "Nothing is saved yet. This expires in $secondsLeft seconds."
                else "This change expired. Nothing was saved.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, enabled = secondsLeft > 0) { Text("Confirm") }
                TextButton(onClick = onCancel) { Text(if (secondsLeft > 0) "Cancel" else "Close") }
            }
        }
    }
}

private fun secondsUntil(monotonicMillis: Long) =
    ((monotonicMillis - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)

/** Written from what the gateway will save, never from what the mini-app says it will do. */
@Composable
private fun ChangePreview(change: RecordChange) {
    Text(change.kind.verb(future = true) + " " + change.typeTitle, style = MaterialTheme.typography.titleSmall)
    val names = change.before?.data?.keys.orEmpty() + change.after?.data?.keys.orEmpty()
    for (name in names) {
        val before = change.before?.show(name)
        val after = change.after?.show(name)
        Text(
            when {
                change.kind != ChangeKind.UPDATE -> "$name: ${after ?: before}"
                before == after -> "$name: $after (same)"
                else -> "$name: ${before ?: "empty"} → ${after ?: "empty"}"
            },
        )
    }
}

private fun Snapshot.show(name: String) = data[name]?.let { (it as? JsonPrimitive)?.content ?: it.toString() }

fun ChangeKind.verb(future: Boolean) = when (this) {
    ChangeKind.CREATE -> if (future) "Add" else "Added"
    ChangeKind.UPDATE -> if (future) "Change" else "Changed"
    ChangeKind.DELETE -> if (future) "Delete" else "Deleted"
}
