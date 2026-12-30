package dev.miniapp.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Runs one tool call in the app's own code, isolated from the app's visible screen. */
fun interface ToolExecutor {
    /** Returns the MCP tool result. Must release everything it started, even when cancelled. */
    suspend fun execute(call: ToolCall): JsonObject
}

/** A change the assistant proposed. Nothing in it has been saved. */
data class PendingChange(
    val changeId: String,
    val appId: String,
    val appName: String,
    val tool: UsedTool,
    val changes: List<RecordChange>,
    /** The same changes, made safe to show. */
    val preview: List<ChangePreview>,
    /** On [Clock.monotonicMillis]. */
    val expiresAt: Long,
    internal val revision: String,
    /** The private data the assistant had read when it proposed this. The changed app gets the mark for it. */
    internal val carries: Set<String> = emptySet(),
    internal val blockedBy: Refusal? = null,
    /**
     * Why this can't be saved as things are now, for the preview. Like the rest of this class, it is
     * not for the assistant.
     */
    val conflict: String? = null,
)

sealed interface ToolOutcome {
    /** The only part of an outcome the assistant may be given, as an MCP tool result. */
    val forAssistant: JsonObject

    /** Holds the app's own result. Only used while the assistant may read the app. */
    data class Completed(
        val result: JsonObject,
        /** The same result for the person, when a platform tool found something. */
        val found: FoundItems? = null,
        /** True for an app that holds text from outside. Then [result] is in its visible form and says so itself. */
        val fromOutside: Boolean = false,
    ) : ToolOutcome {
        override val forAssistant get() = result
    }

    /** A changing tool finished without changes, and the assistant may not see the app's result. */
    data object NothingToChange : ToolOutcome {
        const val MESSAGE = "The tool finished. There was nothing to change."
        override val forAssistant = platformResult(MESSAGE)
    }

    /** [change] is the preview for the person. It can hold saved data, so it is not for the assistant. */
    data class NeedsConfirmation(val change: PendingChange) : ToolOutcome {
        override val forAssistant get() = platformResult("The change is waiting for the person to confirm it.")
    }
}

private fun platformResult(text: String) = buildJsonObject {
    putJsonArray("content") {
        addJsonObject {
            put("type", "text")
            put("text", text)
        }
    }
}
