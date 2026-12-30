package dev.miniapp.harness

import kotlinx.serialization.json.JsonObject

/** What came of a call. */
sealed interface Ran {
    /**
     * @property result for the model. A saved item in it has `_id` and `_version`, however deep it is.
     * @property next tools that only make sense now, such as changing one of the items that were just found.
     * @property words what was saved, in the words of the app and never of the model. Empty for a tool that only reads.
     * @property finished names of tools that have nothing more to give for this part of the request. A small model
     *   doesn't know when to stop searching, so it doesn't get them again.
     */
    data class Done(
        val result: JsonObject,
        val next: List<AgentTool> = emptyList(),
        val words: String = "",
        val finished: Set<String> = emptySet(),
    ) : Ran
    /** Nothing was done. [reason] is one short sentence that the model may see. */
    data class Refused(val reason: String) : Ran
}

/** Runs a call that passed every check. For our app this is the gateway, which checks again and keeps the undo. */
fun interface ToolRunner {
    /**
     * @param requestId the same for all that one sentence of the person causes, so that it is undone together.
     * @param situation what the person said, for finding what they may mean when a search has no exact match.
     */
    suspend fun run(requestId: String, call: Call, situation: Situation): Ran

    /**
     * Something that the model should see before it makes this [call], such as an item that is already saved under the
     * same name. The call then doesn't run, and the model decides again. Null when there is nothing.
     */
    suspend fun lookBefore(call: Call, situation: Situation): Looked? = null

    /** Finds the item for a [DirectChange]. */
    suspend fun pick(call: Call, situation: Situation): Picked = Picked.Nothing

    /** Saved items that fit what the person said, when the model asks them something without having looked. */
    suspend fun lookBeforeAsking(situation: Situation): Looked? = null
}

/** What code made of a change in which the model only named the item, in the person's words. See [DirectChange]. */
sealed interface Picked {
    /** The [call] for the item that is meant, which was looked up as if the model had searched for it. */
    data class Item(val looked: Looked, val call: Call) : Picked
    /** The item is there, but the new value depends on what is saved. So the model has to see it first. */
    data class ToSee(val looked: Looked) : Picked
    /** Only the person can tell. */
    data class Ask(val looked: Looked, val question: String, val about: Asked? = null) : Picked
    data object Nothing : Picked
}

/** What code looked up by itself, as if the model had made this [call]. */
data class Looked(val call: Call, val found: Ran.Done)
