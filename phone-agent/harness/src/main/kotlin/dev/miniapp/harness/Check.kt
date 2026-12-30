package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.serialization.json.JsonElement

/** What a check may look at. */
data class Situation(
    val said: String,
    val talk: List<Turn>,
    val tools: List<AgentTool>,
    /** The days that were named anywhere in the conversation, because "take that out again" can mean last night's. */
    val dates: List<SaidDate>,
    val today: LocalDate? = null,
) {
    fun tool(call: Call) = tools.first { it.name == call.tool }
    /** The person named a day in this sentence, and not only earlier. */
    fun saysDays() = dates.any { it.words in said }
}

sealed interface Checked {
    /** [repairs] says in words what code changed. It is always reported, so a repair never hides a mistake. */
    data class Fine(val call: Call, val repairs: List<String> = emptyList()) : Checked
    /** [reason] is for the model: one short sentence about what is wrong, without the wrong call. */
    data class Wrong(
        val reason: String,
        /** The `_id` of the item that code thinks is meant. */ val about: JsonElement? = null,
    ) : Checked
    /** Only the person can decide. Nothing runs, and they get this [question] at once, without the model. */
    data class Ask(val question: String, val about: Asked? = null) : Checked
}

/** Looks at one proposed call before it runs. Plain code, never a model. */
fun interface Check {
    fun check(call: Call, situation: Situation): Checked
}
