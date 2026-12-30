package dev.miniapp.harness

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the assistant remembers between two sentences of the person, so that "make that three" and "take it out again"
 * work. It lives in memory only and is forgotten after a pause. What should last is saved in the person's apps.
 *
 * @param clock milliseconds that only go up.
 */
class Conversation(
    private val agent: Agent,
    private val clock: () -> Long,
    private val forgetAfterMillis: Long = 10 * 60_000,
    private val exchanges: Int = 6,
) {
    private val talk = mutableListOf<Turn>()
    private var next = emptyList<AgentTool>()
    private var last: Long? = null

    suspend fun say(said: String): Outcome {
        if (last.let { it != null && clock() - it >= forgetAfterMillis }) forget()
        val outcome = agent.answer(said, talk.toList(), next)
        // Which tool ran decides, because an app can put any name into its own result.
        val undone = outcome.ran.any { it.call.tool == GatewayTools.UNDO.name && TAKEN_BACK in it.result.orEmpty() }
        // Everything the model could read for this answer: what earlier sentences left in the talk, and what ran now.
        val fromOutside =
            (talk + outcome.ran).any { it is Turn.Used && GatewayTools.FROM_OUTSIDE_KEY in it.result.orEmpty() }
        if (undone) dropSaved()
        talk += Turn.Person(said)
        talk += outcome.ran
        // From an app that holds outside text, whatever was said can quote an item: the app's words for what was saved,
        // close matches, or the model repeating what it read. The items stay in the marked results. What is kept as the
        // assistant's turn, which the model later reads as its own words, is a fixed sentence, whatever the ending,
        // and also when the answer only repeats a result of an earlier sentence without running anything.
        talk += Turn.Assistant(
            if (undone) TOOK_IT_BACK else when (outcome.ending) {
                Ending.WORDS -> if (fromOutside) ANSWERED_IT else outcome.text
                Ending.CHANGED -> if (fromOutside) SAVED_IT else outcome.text
                Ending.GAVE_UP, Ending.STOPPED -> NOT_DONE
            },
            outcome.about,
        )
        next = outcome.next.ifEmpty { next }
        val starts = talk.indices.filter { talk[it] is Turn.Person }
        if (starts.size > exchanges) talk.subList(0, starts[starts.size - exchanges]).clear()
        last = clock()
        return outcome
    }

    /** The person pressed Undo. What it was stays out of the conversation, because it can be from any app. */
    fun undone() {
        dropSaved()
        if (talk.isNotEmpty()) talk += Turn.Assistant(TOOK_IT_BACK)
    }

    fun forget() {
        talk.clear()
        next = emptyList()
        last = null
    }

    /** After an undo, items can be gone or have another version. They have to be looked up again. */
    private fun dropSaved() {
        talk.replaceAll { turn ->
            val result = turn.takeIf { it is Turn.Used }?.let { (it as Turn.Used).result.orEmpty() }
            if (result == null || SAVED !in result) turn
            // That the model read text from outside in this turn stays true after the items are gone.
            else (turn as Turn.Used).copy(
                result = JsonObject(
                    result.filterKeys { it == GatewayTools.FROM_OUTSIDE_KEY } + (SAVED to JsonPrimitive(false)),
                ),
            )
        }
    }

    companion object {
        /** In the result of a tool that changed something: the items as they are saved now. */
        const val SAVED = "saved"
        /** In the result of an undo. */
        const val TAKEN_BACK = "takenBack"
        const val TOOK_IT_BACK = "That was taken back."
        const val SAVED_IT = "Saved."
        const val ANSWERED_IT = "I answered from what the app holds."
        const val NOT_DONE = "That didn't work. Nothing was changed."
    }
}
