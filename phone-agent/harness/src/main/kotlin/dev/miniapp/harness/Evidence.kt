package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A call can have the right form and still not be what the person asked for. These checks look for a reason in the
 * person's own words before something is deleted, set to the opposite, or added. Without one, the person is asked.
 *
 * The words are English so far, like the numbers. Whoever says it in another way gets a question and not a wrong change.
 */
internal object Evidence {
    /** "I finished the milk" isn't a request to delete the milk. */
    val saidDelete = Check { call, situation ->
        if (!call.tool.substringAfter('/').startsWith("delete-") || "_id" !in call.values) return@Check Checked.Fine(
            call,
        )
        val said = situation.said
        if (situation.agreed(call)) return@Check Checked.Fine(call)
        val item =
            situation.shown(call) ?: return@Check if (Deletion.isOrdered(said)) Checked.Fine(call) else Checked.Wrong(
                "They didn't ask to delete anything.",
            )
        val title = MeantItem.title(item, call, situation)
        if (Deletion.isOrdered(said) && Deletion.isOfPart(said, title))
            return@Check Checked.Wrong(
                "They want something taken out of that item. The item itself stays. Use the change tool.",
            )
        if (Deletion.isOrdered(said) && !Deletion.isOnlyLike(said, title)) return@Check Checked.Fine(call)
        Checked.Ask("Should I delete ${item.inShort()}?", call.about())
    }

    private val clauseEnd = Regex("""[.,;!?]\s+|\b(?:but|because|so|although|though)\b""", RegexOption.IGNORE_CASE)
    internal val negated = Regex("""\b(not(?! only)|never|cannot|yet to|\p{L}+n['’]t)\b""", RegexOption.IGNORE_CASE)

    /**
     * "Sam hasn't returned it" was understood when only "returned" was heard. If some part of the sentence speaks of
     * the field, that part counts. Otherwise all of it does. Only for yes and no: "metal, not wood" is an ordinary change.
     */
    val notOpposite = Check { call, situation ->
        val fields = (situation.tool(call).inputs["properties"] as? JsonObject).orEmpty()
        if (!situation.tool(call).changes) return@Check Checked.Fine(call)
        // After "yes, that one", the sentence before still says what they want.
        val said = situation.meantSentence()
        for ((name, value) in call.values) {
            if (name.startsWith("_") || value != JsonPrimitive(true)) continue
            val about = fields[name].nameWords(name)
            if (about.any { it == "not" || it == "never" }) continue
            if (situation.agreed(call, name)) continue
            val clauses = said.split(clauseEnd).filter { it.isNotBlank() }
            val speaking =
                clauses.filter { clause -> clause.words().any { word -> about.any { it.isLike(word) } } }.ifEmpty {
                    clauses
                }
            if (speaking.none { negated.containsMatchIn(it) }) continue
            return@Check Checked.Ask(
                "Should I set “${name.replace('_', ' ')}” to yes?",
                call.about().copy(field = name),
            )
        }
        Checked.Fine(call)
    }

    internal val adding = Regex(
        """\b(add|log|save|note|record|track|remember|write|jot|put|enter|register|store|new|another|list|keep)\b""",
        RegexOption.IGNORE_CASE,
    )
    /** The name of an app doesn't count: "Lend List" has no request to list something. */
    internal fun asksToAdd(said: String, tools: List<AgentTool>) = adding.containsMatchIn(
        tools.map {
            it.appName
        }.filter { it.isNotEmpty() }.distinct().fold(said) { text, name -> text.replace(name, " ", ignoreCase = true) },
    )

    /** They are in the forms of many apps and in most small talk. */
    private val everyday = setOf(
        "day", "days", "date", "time", "name", "note", "notes", "title", "number", "many", "much", "what", "when",
        "where", "who", "how",
        "kind", "type", "thing", "things", "good", "bad", "yes", "other", "none", "some", "any", "all", "still",
        "now", "one", "own", "about",
        "today", "place", "person", "people", "last", "next", "first", "done", "last", "little", "lot", "well",
        "fine", "okay",
    )

    /**
     * Something new is only saved when a word of the person points to an app: its name, a word for adding, or a word of
     * its own. Small talk has none, and there a small model saves things too. A search score can't tell the two apart.
     */
    val reasonToAdd = Check { call, situation ->
        val tool = situation.tool(call)
        if (!tool.changes || !call.tool.substringAfter('/').startsWith("add-")) return@Check Checked.Fine(call)
        if (hasReason(tool, situation.said) || situation.spokeOf(tool) || situation.agreed(call)) Checked.Fine(call)
        else Checked.Ask("Should I save this in ${tool.appName}?", call.about())
    }

    internal fun hasReason(tool: AgentTool, said: String): Boolean {
        if (Checks.names(said, tool) || adding.containsMatchIn(said)) return true
        val fields = (tool.inputs["properties"] as? JsonObject).orEmpty().filterKeys { !it.startsWith("_") }
        val own = (
            tool.appName.words() + tool.name.substringAfter("/add-").replace('_', ' ').words() +
                fields.flatMap { (name, field) -> field.nameWords(name) + field.choices().flatMap { it.words() } }
            ) - everyday
        // "Walked" belongs to walks, and so does "5 km" when an app keeps km.
        if (said.words().any { word ->
                own.any { it.isLike(word) || it.length > 3 && word.startsWith(it.removeSuffix("s").removeSuffix("e")) }
            }
        ) return true
        val units = fields.keys.flatMap { it.split('_') }.filter { it.length <= 3 && it.isNotEmpty() }
        return units.any { Regex("""\d\s*${Regex.escape(it)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(said) }
    }

    /** "And another 3 km" goes on about the app of the sentence before. */
    private fun Situation.spokeOf(tool: AgentTool): Boolean {
        val before = talk.take(talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0))
        val last = before.takeLastWhile { it !is Turn.Person }
        return last.any { it is Turn.Used && it.call.tool.substringBefore('/') == tool.name.substringBefore('/') }
    }

    private fun Call.about() = Asked(tool, values["_id"])

    /** They said yes to the question about this very thing. */
    private fun Situation.agreed(call: Call, field: String? = null): Boolean {
        val asked = talk.take(talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0)).lastOrNull() as? Turn.Assistant
        return asked?.about == call.about().copy(field = field) && MeantItem.saysYes(said)
    }

    /** What the person said, or what they said before a question that they now only say yes to. */
    private fun Situation.meantSentence(): String {
        val before = talk.take(talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0))
        if ((before.lastOrNull() as? Turn.Assistant)?.about == null || !MeantItem.saysYes(said)) return said
        return (before.lastOrNull { it is Turn.Person } as? Turn.Person)?.let { "${it.said}. $said" } ?: said
    }

    private fun Situation.shown(call: Call) =
        talk.filterIsInstance<Turn.Used>().flatMap { it.result?.items().orEmpty() }
            .lastOrNull { it["_id"] == call.values["_id"] }

    private fun JsonElement?.nameWords(name: String) = (
        name.replace('_', ' ') + " " +
            ((this as? JsonObject)?.get("title") as? JsonPrimitive)?.contentOrNull.orEmpty()
        ).words()

    private fun JsonElement?.choices(): List<String> {
        val field = this as? JsonObject ?: return emptyList()
        return listOfNotNull(field["enum"], (field["items"] as? JsonObject)?.get("enum")).filterIsInstance<JsonArray>()
            .flatten()
            .filterIsInstance<JsonPrimitive>().map { it.content }
    }
}
