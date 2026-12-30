package dev.miniapp.platform.ui.command

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.FoundItem
import dev.miniapp.core.FoundItems
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.Refusal
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolInput
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.argumentsFrom
import dev.miniapp.core.inputs
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.PlatformScaffold
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.question.ChangeWords
import dev.miniapp.platform.ui.question.ConfirmSheet
import dev.miniapp.platform.ui.question.Labelled
import dev.miniapp.screens.ChoiceChip
import dev.miniapp.design.Heading
import dev.miniapp.screens.Tool as RoundButton
import dev.miniapp.design.MainButton
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.screens.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.R
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
    val found: FoundItems? = null,
    val waiting: PendingChange? = null,
) {
    val app get() = apps?.find { it.app.appId == appId }
    val tool get() = app?.tools?.find { it.name == toolName }
}

/**
 * Runs one tool by hand, with the same access as the assistant. Unlike the assistant, it shows each change before
 * it is saved, which is what a person who tries out a tool wants to see.
 */
@HiltViewModel
class CommandViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    private val _state = MutableStateFlow(CommandState())
    val state: StateFlow<CommandState> = _state.asStateFlow()

    init {
        attemptLatest(gateway.version) { loadApps() }
    }

    private suspend fun loadApps() {
        // One app that can't be read any more must not keep the others from being used.
        val apps = gateway.apps().mapNotNull { app ->
            try {
                AppTools(app, Manifest.parse(app.manifestText, gateway.catalog).offeredTools)
            } catch (_: Refusal) {
                null
            }
        }
        _state.update { it.copy(apps = apps, appId = it.appId ?: apps.singleOrNull()?.app?.appId) }
    }

    fun chooseApp(appId: String) = _state.update { CommandState(apps = it.apps, appId = appId) }

    fun chooseTool(name: String) = _state.update { CommandState(it.apps, it.appId, toolName = name) }

    /** Starts a tool on an item that was found, with the item already filled in. */
    fun use(item: FoundItem, tool: String) = _state.update {
        CommandState(it.apps, it.appId, tool, typed = mapOf("_id" to item.id, "_version" to "${item.version}"))
    }

    /** The next page belongs to the search as it was, so changing a filter takes Next page away. */
    fun type(input: String, text: String) = _state.update {
        it.copy(typed = it.typed + (input to text), found = it.found?.copy(nextCursor = null))
    }

    /** @param cursor only for this one run, so it never stays behind in the inputs. */
    fun run(cursor: String? = null) = busy {
        val current = state.value
        val appId = current.appId ?: return@busy
        val tool = current.tool ?: return@busy
        val typed = if (cursor == null) current.typed else current.typed + (FoundItems.CURSOR to cursor)
        when (val outcome = gateway.callTool(appId, tool.name, tool.argumentsFrom(typed))) {
            is ToolOutcome.NeedsConfirmation -> _state.update { it.copy(waiting = outcome.change) }
            // Only what a real assistant would get, so this screen shows the true limits of its access.
            is ToolOutcome.Completed ->
                _state.update { it.copy(result = readable(outcome.forAssistant), found = outcome.found) }
            ToolOutcome.NothingToChange -> _state.update { it.copy(result = readable(outcome.forAssistant)) }
        }
    }

    fun confirm(change: PendingChange) = busy {
        gateway.confirm(change.changeId)
        _state.update { it.copy(result = ChangeWords(change).done) }
    }

    fun cancel(change: PendingChange) = busy {
        gateway.cancel(change.changeId)
        _state.update { it.copy(result = ChangeWords(change).declined) }
    }

    private fun busy(block: suspend () -> Unit) {
        if (state.value.busy) return
        dismissProblem()
        _state.update { it.copy(busy = true, result = null, found = null) }
        attempt {
            // Whatever happens next, the preview on screen has been used.
            _state.update { it.copy(waiting = null) }
            try {
                block()
            } finally {
                _state.update { it.copy(busy = false) }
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
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun hideKeyboard() {
        focus.clearFocus()
        keyboard?.hide()
    }

    state.waiting?.let { ConfirmSheet(it, { model.confirm(it) }, { model.cancel(it) }) }
    PlatformScaffold(
        "Command",
        navigation,
        actions = { RoundButton(R.drawable.ic_activity, "Activity") { navigation.open(ActivityRoute) } },
    ) { padding ->
        LazyColumn(
            Modifier.testTag("command"),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Space.M.dp),
        ) {
            if (state.apps?.isEmpty() == true) item { Text("Install an app first.") }
            item {
                Choices("App", state.apps.orEmpty(), { it.app.name }, { it.app.appId == state.appId }, !state.busy) {
                    model.chooseApp(it.app.appId)
                }
            }
            state.app?.let { app ->
                val (basic, own) = app.tools.partition { it.provider == ToolProvider.PLATFORM }
                for ((title, tools) in listOf("Basic tools" to basic, "Tools from ${app.app.name}" to own)) item {
                    Choices(title, tools, { it.label }, { it.name == state.toolName }, !state.busy) {
                        model.chooseTool(it.name)
                    }
                }
            }
            state.tool?.let { tool ->
                item { Text(tool.description) }
                items(tool.inputs.filter { it.name != FoundItems.CURSOR }) { input ->
                    InputField(input, state.typed[input.name].orEmpty()) { model.type(input.name, it) }
                }
                item {
                    MainButton(
                        if (state.busy) "Working…" else "Run",
                        onClick = { hideKeyboard(); model.run() },
                        enabled = !state.busy && state.waiting == null,
                    )
                }
            }
            item { ProblemCard(problem, model::dismissProblem) }
            state.result?.let { item { Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Text(it) } } }
            state.found?.let { found ->
                items(found.items) { FoundCard(it, found, model::use) }
                found.nextCursor?.let { item { SmallButton("Next page", { model.run(it) }) } }
            }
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
    Heading(title, style = MaterialTheme.typography.titleSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
        for (option in options) {
            ChoiceChip(label(option), selected(option), enabled) { onChoose(option) }
        }
    }
}

/** The item's text is the app's, so it gets the same separate boxes as a change preview. */
@Composable
private fun FoundCard(item: FoundItem, found: FoundItems, use: (FoundItem, String) -> Unit) {
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            for (field in item.fields) {
                Labelled(field.name, field.text)
                if (field.moreCharacters > 0) Support("${field.moreCharacters} more characters are not shown.")
            }
            if (item.moreFields > 0) Support("${item.moreFields} more fields are not shown.")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                found.changeTool?.let { tool -> SmallButton("Change", { use(item, tool) }) }
                found.deleteTool?.let { tool -> SmallButton("Delete", { use(item, tool) }) }
            }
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
