package dev.miniapp.platform.ui.command

import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.FoundItem
import dev.miniapp.core.FoundItems
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.Refusal
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.argumentsFrom
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.question.ChangeWords
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
