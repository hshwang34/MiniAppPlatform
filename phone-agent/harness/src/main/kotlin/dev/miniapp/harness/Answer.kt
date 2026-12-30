package dev.miniapp.harness

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where the answer to one sentence of the person stands, from round to round: what was looked up and saved, what the
 * model is told next, and what the person hears if it ends now.
 *
 * @property tools the ones for this sentence. Once an item was shown, the tool for this item takes the place of the one
 * that takes words.
 * @property talk the conversation, with everything that was used for this sentence.
 */
internal class Answer(
    val said: String,
    var tools: List<AgentTool>,
    private val talk: MutableList<Turn>,
    private val dates: DateFinder,
    val requestId: String,
    private val maxCorrections: Int,
) {
    private val facts = dates.find(said).map { it.asFact() }
    private val saidDates = dates.find(talk)

    val ran = mutableListOf<Turn.Used>()
    val repairs = mutableListOf<String>()
    private val refusals = mutableListOf<String>()

    /** Tools for the items that were shown. */
    val next = mutableListOf<AgentTool>()

    /** What was saved, in the words of the apps. */
    val saved = mutableListOf<String>()
    var rounds = 0

    /** Why the last answer could not be used. */
    var correction: String? = null

    /** The item that the correction is about. */
    var about: JsonElement? = null
    var think = false

    /** Tools that have nothing more to give for this sentence. */
    val finished = mutableSetOf<String>()

    /**
     * It asked for a search that is finished. LFM3 does that because it copies the call it sees in the conversation.
     */
    var stuck = false
        private set

    /** It was shown once what it left out. */
    var hinted = false

    /** The item is found and the model only talked about it, so it was told to make the change. */
    var offered = false
        private set

    /** It wanted to add something, and something like it is saved already. */
    var similar = false

    /** How much had run when it was asked for the rest of the sentence. Null before that. */
    private var beforeRest: Int? = null

    /** Nothing has run since it was asked for the rest of the sentence. */
    val nothingSinceRest get() = beforeRest == ran.size
    val askedForRest get() = beforeRest != null

    /** Every sentence of the person tells something, or at least one does. */
    val tells: Boolean
    val tellsToo: Boolean

    init {
        val sentences = said.split(sentenceEnd).filter { it.isNotBlank() }
        tells = sentences.none { asks.containsMatchIn(it) }
        tellsToo = sentences.any { !asks.containsMatchIn(it) }
    }

    /** Nothing was used yet for what the person said last. */
    val isFresh get() = talk.last() is Turn.Person

    fun situation(tools: List<AgentTool>) = Situation(said, talk.toList(), tools, saidDates, dates.day())

    fun found() = ran.flatMap { it.result?.items().orEmpty() }.distinctBy { it["_id"] }

    fun hasUsed(tool: String) = ran.any { it.call.tool == tool }

    /** The same thing once more is nothing new. But when something else is left out, the person has to know. */
    fun isLeftOut(call: Call): Boolean {
        fun Call.asked() = values - ItemNumbers.VERSION
        return !call.tool.substringAfter('/').startsWith("add-") &&
            ran.none { it.call.tool == call.tool && it.call.asked() == call.asked() }
    }

    /** The tools that the model gets in this round. */
    fun open() = tools.filter { it.name !in finished && !(stuck && it.isSearch()) }
        // The item is found and only the change is missing, so there is nothing else to do.
        // This push comes from code, so it leads to a deletion only if the person spoke of one.
        .filter { tool ->
            val verb = tool.name.substringAfter('/').substringBefore('-')
            !offered || tool.changes && next.any { it.appName == tool.appName } &&
                (verb == "add" || verb == "change" || verb == "delete" && GatewayTools.away.containsMatchIn(said))
        }

    fun request(open: List<AgentTool>) = ModelRequest(
        talk.toList(),
        open,
        facts,
        correction,
        think && !stuck,
        stuck,
        about.takeIf { correction != null },
    )

    /** The same question for a second look, with thinking. */
    fun secondRequest(open: List<AgentTool>) = ModelRequest(talk.toList(), open, facts, correction, think)

    fun hintRequest(open: List<AgentTool>, hint: String) =
        ModelRequest(talk.toList(), open, facts, hint, think = false, stuck)

    /** Asks for something that is done. Also when it makes up another search after the whole app was looked through. */
    fun isAgain(call: Call, open: List<AgentTool>) = call.tool in finished ||
        finished.isNotEmpty() && open.none { it.isSearch() || it.name == call.tool } &&
        call.tool.substringAfter('/').startsWith("find")

    private fun AgentTool.isSearch() = !changes && name.substringAfter('/').startsWith("find-")

    /** From here on it gets no search, and what was looked up is shown to it as notes. */
    fun getsStuck() {
        stuck = true
        refusals += AGAIN
        correction = null
    }

    fun turnDown(reason: String) {
        correction = reason
        refusals += reason
    }

    val hasRefusals get() = refusals.isNotEmpty()

    /** True once it was corrected as often as it may be. */
    val isOutOfCorrections get() = refusals.size - (if (stuck) 1 else 0) > maxCorrections

    /** Pushes towards the change that the person told about, on the one item that code can tell is [meant]. */
    fun push(meant: JsonObject) {
        offered = true
        think = true
        about = meant["_id"]
        correction = DO_IT
    }

    /** What code looked up counts as if the model had asked for it. */
    fun use(looked: Looked) {
        use(looked.call, looked.found)
        withNext()
        correction = null
    }

    fun use(call: Call, done: Ran.Done) {
        val used = Turn.Used(call, done.result)
        ran += used
        talk += used
        next += done.next
        finished += done.finished
    }

    /** Once an item was shown, the tool that takes this item replaces the one that takes words. */
    fun withNext() {
        tools = tools.map { tool -> next.lastOrNull { it.name == tool.name } ?: tool }.plus(next).distinctBy { it.name }
    }

    /** The first part is saved. Asks for the rest of the sentence, for which every tool is there again. */
    fun askForRest() {
        beforeRest = ran.size
        finished.clear()
        stuck = false
        val last = talk.last() as Turn.Used
        val noted = JsonObject(last.result.orEmpty() + ("note" to JsonPrimitive(REST_OF_IT)))
        talk[talk.lastIndex] = last.copy(result = noted)
    }

    /**
     * Ends it. Whatever went wrong, the person hears about what was saved.
     *
     * @param after what follows on what was saved.
     */
    fun outcome(ending: Ending, text: String, about: Asked? = null, after: String? = null): Outcome {
        val more = after ?: REST.takeIf { ending == Ending.GAVE_UP }
        return Outcome(
            if (saved.isEmpty()) ending else Ending.CHANGED,
            if (saved.isEmpty()) text else (saved + listOfNotNull(more)).joinToString(" "),
            ran, repairs, refusals, rounds, requestId, next.distinctBy { it.name }, about,
        )
    }

    /**
     * Ends it too. Without a good answer the person still hears that nothing was changed, and what the search found.
     */
    fun end(ending: Ending, text: String = ""): Outcome {
        if (saved.isNotEmpty() || ending !in setOf(Ending.GAVE_UP, Ending.STOPPED)) return outcome(ending, text)
        val here = situation(tools)
        val found = found()
        val exact = ran.any { it.result?.items().orEmpty().isNotEmpty() && "note" !in it.result.orEmpty() }
        val close = here.closest(found, tools.map { it.appName }.distinct().joinToString(" "))
        return when {
            // An app's own tool can answer anything, so nothing is known about what is saved.
            ran.isEmpty() || ran.any { "found" !in it.result.orEmpty() && "items" !in it.result.orEmpty() } ->
                outcome(ending, NOT_DONE)
            // "My last walk" shares no word with any walk, and still there may be one.
            close.isEmpty() ->
                if (found.isEmpty() || MeantItem.saysWhich(here)) outcome(Ending.WORDS, NOT_FOUND)
                else outcome(ending, NOT_DONE)
            exact -> outcome(ending, NOT_DONE)
            else -> outcome(
                Ending.WORDS,
                "I couldn't find exactly that. The closest I found is ${close.first().inShort()}. Nothing was changed.",
            )
        }
    }

    companion object {
        // For the model.
        const val AGAIN = "You already did that. Use the result you have."
        private const val REST_OF_IT =
            "This part is saved. If the person also asked for something else, do that now. If not, answer: Done."
        private const val DO_IT = "The person told you this so that it is saved. " +
            "If it is about one of the items you found, change that item now. " +
            "Ask only if you can't tell which item it is."

        // For the person.
        const val NOT_FOUND = "I couldn't find that. Nothing was changed."
        const val REST = "Something else you asked for didn't work."
        private const val NOT_DONE = "I couldn't do that. Nothing was changed. Can you say it in another way?"

        private val sentenceEnd = Regex("""(?<=[.!?;])\s+""")

        /**
         * The person wants to know something, or only thinks aloud. Then nothing is pushed towards a change. When in
         * doubt it counts as such, because doing nothing is better than changing the wrong thing.
         */
        private val asks = Regex(
            """\?|^\W*((and|so|ok|okay|hey|well|um|also)\W+)*(is|are|was|were|do|does|did|have|has|""" +
                """can|could|will|would|should|any|show|tell|list|find|look|give|read|count|check|remind|search)\b|""" +
                """\b(who|what|when|where|which|why|how|whether|wonder(ing)?|remind me|tell me|let me know|curious|not sure|maybe|perhaps|might|some time|someday|I should|I really should)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
