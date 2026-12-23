package dev.miniapp.platform.ui

import android.os.SystemClock
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangePreview
import dev.miniapp.core.FoundItem
import dev.miniapp.core.FoundItems
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolInput
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
import dev.miniapp.core.ValueKind
import dev.miniapp.core.argumentsFrom
import dev.miniapp.core.inputs
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

/** Stands in for the voice agent: it uses the same gateway calls, with typed input instead of AI. */
@HiltViewModel
class CommandViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val state = MutableStateFlow(CommandState())

    init {
        gateway.version.onEach { attempt { loadApps() } }.launchIn(viewModelScope)
    }

    private suspend fun loadApps() {
        val apps = gateway.apps().map { AppTools(it, Manifest.parse(it.manifestText).offeredTools) }
        state.update { it.copy(apps = apps, appId = it.appId ?: apps.singleOrNull()?.app?.appId) }
    }

    fun chooseApp(appId: String) = state.update { CommandState(apps = it.apps, appId = appId) }

    fun chooseTool(name: String) = state.update { CommandState(it.apps, it.appId, toolName = name) }

    /** Starts a tool on an item that was found, with the item already filled in. */
    fun use(item: FoundItem, tool: String) = state.update {
        CommandState(it.apps, it.appId, tool, typed = mapOf("_id" to item.id, "_version" to "${item.version}"))
    }

    /** The next page belongs to the search as it was, so changing a filter takes Next page away. */
    fun type(input: String, text: String) = state.update {
        it.copy(typed = it.typed + (input to text), found = it.found?.copy(nextCursor = null))
    }

    /** @param cursor only for this one run, so it never stays behind in the inputs. */
    fun run(cursor: String? = null) = busy {
        val current = state.value
        val appId = current.appId ?: return@busy
        val tool = current.tool ?: return@busy
        val typed = if (cursor == null) current.typed else current.typed + (FoundItems.CURSOR to cursor)
        when (val outcome = gateway.callTool(appId, tool.name, tool.argumentsFrom(typed))) {
            is ToolOutcome.NeedsConfirmation -> state.update { it.copy(waiting = outcome.change) }
            // Only what a real assistant would get, so this screen shows the true limits of its access.
            is ToolOutcome.Completed ->
                state.update { it.copy(result = readable(outcome.forAssistant), found = outcome.found) }
            ToolOutcome.NothingToChange -> state.update { it.copy(result = readable(outcome.forAssistant)) }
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
        state.update { it.copy(busy = true, result = null, found = null) }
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
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun hideKeyboard() {
        focus.clearFocus()
        keyboard?.hide()
    }

    state.waiting?.let { ConfirmSheet(it, { model.confirm(it) }, { model.cancel(it) }) }
    PlatformScaffold("Command", navigation, main = true) { padding ->
        LazyColumn(
            Modifier.testTag("command"),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.apps?.isEmpty() == true) item { Text("Install a mini-app first.") }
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
                    Button(onClick = { hideKeyboard(); model.run() }, enabled = !state.busy && state.waiting == null) {
                        Text(if (state.busy) "Working…" else "Run")
                    }
                }
            }
            item { ProblemCard(problem, model::dismissProblem) }
            state.result?.let { item { Card(Modifier.fillMaxWidth()) { Text(it, Modifier.padding(16.dp)) } } }
            state.found?.let { found ->
                items(found.items) { FoundCard(it, found, model::use) }
                found.nextCursor?.let { item { TextButton(onClick = { model.run(it) }) { Text("Next page") } } }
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
    Text(title, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for (option in options) {
            FilterChip(selected(option), { onChoose(option) }, { Text(label(option)) }, enabled = enabled)
        }
    }
}

/** The item's text is the app's, so it gets the same separate boxes as a change preview. */
@Composable
private fun FoundCard(item: FoundItem, found: FoundItems, use: (FoundItem, String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (field in item.fields) {
                Labelled(field.name, field.text)
                if (field.moreCharacters > 0) Text("${field.moreCharacters} more characters are not shown.")
            }
            if (item.moreFields > 0) Text("${item.moreFields} more fields are not shown.")
            Row {
                found.changeTool?.let { tool -> TextButton(onClick = { use(item, tool) }) { Text("Change") } }
                found.deleteTool?.let { tool -> TextButton(onClick = { use(item, tool) }) { Text("Delete") } }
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

/**
 * Asks about a waiting change. Closing this in any way other than the Confirm button cancels the change.
 * Only the values scroll, so a long one can't push the buttons off the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfirmSheet(change: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    var timeLeft by remember(change) { mutableStateOf(timeLeft(change)) }
    // A second tap meant for Run could otherwise land on Confirm while the sheet slides up.
    var settled by remember(change) { mutableStateOf(false) }
    val list = remember(change) { LazyListState() }
    var seenAll by remember(change) { mutableStateOf(false) }
    LaunchedEffect(change) {
        launch {
            snapshotFlow { sheet.currentValue }.first { it == SheetValue.Expanded }
            delay(SETTLE_MILLIS)
            settled = true
            // Nothing can be approved that was never on screen.
            snapshotFlow { list.layoutInfo.totalItemsCount > 0 && !list.canScrollForward }.first { it }
            seenAll = true
        }
        while (timeLeft != null) {
            delay(250)
            timeLeft = timeLeft(change)
        }
    }
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Change ${change.appName}?", style = MaterialTheme.typography.titleLarge)
            Text(change.tool.describe(change.appName))
            LazyColumn(
                Modifier.weight(1f, fill = false).testTag("changes"),
                state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Deletions come first, because they matter most.
                for (item in change.preview.sortedBy { it.kind != ChangeKind.DELETE }) changePreview(item)
            }
            Text(summary(change), style = MaterialTheme.typography.titleSmall)
            if (settled && !seenAll && timeLeft != null) Text("Scroll to the end to confirm.")
            timeLeft?.let { Text("Nothing is saved yet. This expires in $it.") } ?: Text(
                "This change expired. Nothing was saved.",
                // The one moment that a screen reader should speak up about.
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Row(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (timeLeft == null) {
                    Button(onClick = onCancel) { Text("Close") }
                } else {
                    Button(onClick = onConfirm, enabled = settled && seenAll) { Text("Confirm") }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
        }
    }
}

private const val SETTLE_MILLIS = 300L

/** Always visible beside the buttons, and written by the platform, for example "3 changes: 2 deleted, 1 added". */
private fun summary(change: PendingChange): String {
    val counts = change.preview.groupingBy { it.kind }.eachCount()
    val parts = listOf(ChangeKind.DELETE to "deleted", ChangeKind.UPDATE to "changed", ChangeKind.CREATE to "added")
        .mapNotNull { (kind, word) -> counts[kind]?.let { "$it $word" } }
    val total = change.preview.size
    return "$total ${if (total == 1) "change" else "changes"}: ${parts.joinToString()}"
}

/** Null once the change has expired. Changes every ten seconds, and every second only at the end. */
private fun timeLeft(change: PendingChange): String? {
    val seconds = (change.expiresAt - SystemClock.elapsedRealtime() + 999) / 1000
    return when {
        seconds <= 0 -> null
        seconds == 1L -> "1 second"
        seconds <= 10 -> "$seconds seconds"
        else -> "about ${(seconds + 9) / 10 * 10} seconds"
    }
}

/**
 * Each field gets its own card, and names and values each get their own outlined box, so no text can look
 * like another field. Hidden characters are already marked, see [ChangePreview].
 */
private fun LazyListScope.changePreview(change: ChangePreview) {
    item {
        Text(change.kind.verb(future = true) + " " + change.typeTitle, style = MaterialTheme.typography.titleSmall)
    }
    items(change.fields) { field ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Labelled("Field", field.name)
                when {
                    change.kind == ChangeKind.CREATE -> PreviewText("Value", field.after)
                    change.kind == ChangeKind.DELETE -> PreviewText("Value", field.before)
                    !field.changed -> PreviewText("Not changed", field.after)
                    else -> {
                        PreviewText("Before", field.before)
                        PreviewText("After", field.after)
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewText(label: String, value: PreviewValue?) {
    val kind = when (value?.kind) {
        null -> "missing"
        ValueKind.TEXT -> "text"
        ValueKind.NUMBER -> "number"
        ValueKind.YES_OR_NO -> "yes or no"
        ValueKind.LIST -> "list"
        ValueKind.GROUP -> "group"
        ValueKind.NOTHING -> "nothing"
    }
    Labelled("$label ($kind)", value?.text.orEmpty())
}

@Composable
private fun Labelled(label: String, text: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(
            text,
            Modifier.fillMaxWidth().clipToBounds()
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(8.dp),
            // Right-to-left text reads correctly, and only inside its own box.
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
        )
    }
}

/** Who provides the tool comes first, because the rest of an app's tool title is the app's own text. */
fun UsedTool.describe(appName: String) = when (provider) {
    ToolProvider.PLATFORM -> "Basic tool: $label"
    ToolProvider.APP -> "Tool from $appName: $label"
    null -> "Tool: $label" // Saved before the platform kept track of this.
}

fun ChangeKind.verb(future: Boolean) = when (this) {
    ChangeKind.CREATE -> if (future) "Add" else "Added"
    ChangeKind.UPDATE -> if (future) "Change" else "Changed"
    ChangeKind.DELETE -> if (future) "Delete" else "Deleted"
}
