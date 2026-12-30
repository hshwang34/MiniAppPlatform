package dev.miniapp.harness

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A tool as the model sees it. [changes] is true when it can save, change or delete something. */
data class AgentTool(
    val name: String,
    /** Empty for a tool of the assistant itself, such as undo. */
    val appName: String,
    val description: String,
    val inputs: JsonObject,
    val changes: Boolean,
)

data class Call(val tool: String, val values: JsonObject)

/** The person was asked whether [tool] should be used on the item with this [id]. */
data class Asked(
    val tool: String,
    /** Null for something new. */
    val id: JsonElement?,
    /** The yes/no field that was asked about. Yes to "do you mean this one?" is no yes to that. */
    val field: String? = null,
)

/** One entry of the conversation that the model gets. */
sealed interface Turn {
    data class Person(val said: String) : Turn
    /** [about] is what the assistant asked about, if it was one item, so that "yes" can mean it. */
    data class Assistant(val said: String, val about: Asked? = null) : Turn
    /** [result] is null when the conversation only kept what was done. */
    data class Used(val call: Call, val result: JsonObject?) : Turn
}

data class ModelRequest(
    val talk: List<Turn>,
    val tools: List<AgentTool>,
    /** What code worked out for this request, such as the days that "Sunday" can mean. */
    val facts: List<String>,
    /** Why the last answer could not be used. The answer itself is left out, because small models repeat it. */
    val correction: String?,
    /** Think first. It is several times slower. */
    val think: Boolean = false,
    /** Show what was looked up for this sentence as a note, and not as calls. For a model that repeats those calls. */
    val asNotes: Boolean = false,
    /** The `_id` of the item that the correction is about. Never its text, because saved text can say anything. */
    val about: JsonElement? = null,
)

data class ModelReply(val text: String, val calls: List<Call>)

/** The small model. It only proposes. */
fun interface Model {
    suspend fun reply(request: ModelRequest): ModelReply
}

/** The search. It picks the few tools for a request, so the list differs each time. */
fun interface ToolFinder {
    suspend fun find(said: String, before: List<Turn>): List<AgentTool>
}
