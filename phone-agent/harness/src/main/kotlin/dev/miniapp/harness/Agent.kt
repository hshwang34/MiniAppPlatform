package dev.miniapp.harness

import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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
        val result: JsonObject, val next: List<AgentTool> = emptyList(), val words: String = "",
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
data class Looked(val call: Call, val found: Ran.Done) {
}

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
    data class Wrong(val reason: String, /** The `_id` of the item that code thinks is meant. */ val about: JsonElement? = null) : Checked
    /** Only the person can decide. Nothing runs, and they get this [question] at once, without the model. */
    data class Ask(val question: String, val about: Asked? = null) : Checked
}

/** Looks at one proposed call before it runs. Plain code, never a model. */
fun interface Check {
    fun check(call: Call, situation: Situation): Checked
}

/** In doubt: something was refused, or something like a new item is saved already. Code sees both. */
enum class SecondLook { NEVER, IN_DOUBT, ALWAYS }

enum class Ending {
    /** The model answered in words. */
    WORDS,
    /** Something was changed, even if a later part went wrong. The app shows what, with Undo, from its own record and not from the model's words. */
    CHANGED,
    /** No usable answer after the correction. Nothing of that answer ran. */
    GAVE_UP,
    /** The limit of rounds was reached, or the model asked for the same thing again and again. */
    STOPPED,
}

data class Outcome(
    val ending: Ending,
    /** The model's words, or after [Ending.CHANGED] what the app says it saved. */
    val text: String,
    val ran: List<Turn.Used>,
    val repairs: List<String>,
    /** Why answers were turned down. For tests and measurements. */
    val refusals: List<String>,
    val rounds: Int,
    val requestId: String = "",
    /** Tools for the items that were shown, for the next sentence of the person. */
    val next: List<AgentTool> = emptyList(),
    /** The one item that the person was asked about. */
    val about: Asked? = null,
)

/**
 * The loop: search, ask the model, check, run, and give the result back.
 *
 * The model is small and makes mistakes, so code decides everything that code can decide. The shape follows Google's
 * Agent Development Kit: tools that differ for each request, code that can stop or correct a call before it runs, and
 * hard limits. No code was taken from it.
 */
class Agent(
    private val model: Model,
    private val finder: ToolFinder,
    private val runner: ToolRunner,
    private val dates: DateFinder,
    private val checks: List<Check> = Checks.all,
    /** When a change gets a second look with thinking, which takes several times as long as a quick answer. */
    private val secondLook: SecondLook = SecondLook.IN_DOUBT,
    private val maxRounds: Int = 6,
    private val maxCorrections: Int = 1,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    init {
        require(maxRounds > 0 && maxCorrections >= 0)
    }

    /** @param more tools beside those of the search, for what was talked about just before. */
    suspend fun answer(said: String, before: List<Turn> = emptyList(), more: List<AgentTool> = emptyList()): Outcome {
        // After "yes" to a question about an item that was shown, the tool that takes this item counts, and not the one
        // that takes words, because "yes" has no words to find it by.
        val agreed = (before.lastOrNull() as? Turn.Assistant)?.about != null && MeantItem.saysYes(said)
        val listed = finder.find(said, before)
        var tools = Checks.ofNamedApps(said, (if (agreed) more + listed else listed + more).distinctBy { it.name })
        val requestId = newId()
        val facts = dates.find(said).map { it.asFact() }
        val talk = (before + Turn.Person(said)).toMutableList()
        val saidDates = dates.find(talk)
        val ran = mutableListOf<Turn.Used>()
        val repairs = mutableListOf<String>()
        val refusals = mutableListOf<String>()
        val next = mutableListOf<AgentTool>()
        val saved = mutableListOf<String>()
        var correction: String? = null
        var think = false
        var rounds = 0
        // How much had run when it was asked for the rest of the sentence. Null before that.
        var beforeRest: Int? = null
        val finished = mutableSetOf<String>()
        // It asked for a search that is finished. LFM3 does that because it copies the call it sees in the conversation.
        var stuck = false
        var hinted = false
        var offered = false
        // It wanted to add something, and something like it is saved already.
        var similar = false
        var about: JsonElement? = null
        // Every sentence tells something, or at least one does.
        val sentences = said.split(sentenceEnd).filter { it.isNotBlank() }
        val tells = sentences.none { asks.containsMatchIn(it) }
        val tellsToo = sentences.any { !asks.containsMatchIn(it) }
        fun corrections() = refusals.size - if (stuck) 1 else 0
        // Whatever goes wrong later, the person hears about what was saved.
        fun outcome(ending: Ending, text: String, about: Asked? = null, after: String? = null) = Outcome(
            if (saved.isEmpty()) ending else Ending.CHANGED,
            if (saved.isEmpty()) text else (saved + listOfNotNull(after ?: REST.takeIf { ending == Ending.GAVE_UP })).joinToString(" "),
            ran, repairs, refusals, rounds, requestId, next.distinctBy { it.name }, about,
        )
        /** Once an item was shown, the tool that takes this item replaces the one that takes words. */
        fun withNext(): List<AgentTool> = tools.map { tool -> next.lastOrNull { it.name == tool.name } ?: tool }.plus(next).distinctBy { it.name }
        fun use(looked: Looked) {
            val used = Turn.Used(looked.call, looked.found.result)
            ran += used
            talk += used
            next += looked.found.next
            finished += looked.found.finished
            tools = withNext()
            correction = null
        }
        fun end(ending: Ending, text: String = ""): Outcome {
            // The model had no good answer. The person still hears that nothing was changed, and what the search found.
            if (saved.isNotEmpty() || ending !in setOf(Ending.GAVE_UP, Ending.STOPPED)) return outcome(ending, text)
            val here = Situation(said, talk.toList(), tools, saidDates, dates.day())
            val found = ran.flatMap { it.result?.items().orEmpty() }.distinctBy { it["_id"] }
            val exact = ran.any { used -> used.result?.items().orEmpty().isNotEmpty() && "note" !in used.result.orEmpty() }
            val close = here.closest(found, tools.map { it.appName }.distinct().joinToString(" "))
            return when {
                // An app's own tool can answer anything, so nothing is known about what is saved.
                ran.isEmpty() || ran.any { "found" !in it.result.orEmpty() && "items" !in it.result.orEmpty() } -> outcome(ending, NOT_DONE)
                // "My last walk" shares no word with any walk, and still there may be one.
                close.isEmpty() -> if (found.isEmpty() || MeantItem.saysWhich(here)) outcome(Ending.WORDS, NOT_FOUND) else outcome(ending, NOT_DONE)
                exact -> outcome(ending, NOT_DONE)
                else -> outcome(Ending.WORDS, "I couldn't find exactly that. The closest I found is ${close.first().inShort()}. Nothing was changed.")
            }
        }

        try { while (rounds < maxRounds) {
            rounds++
            var open = tools.filter { it.name !in finished && !(stuck && it.isSearch()) }
                // The item is found and only the change is missing, so there is nothing else to do.
                // This push comes from code, so it leads to a deletion only if the person spoke of one.
                .filter { tool ->
                    val verb = tool.name.substringAfter('/').substringBefore('-')
                    !offered || tool.changes && next.any { it.appName == tool.appName } &&
                        (verb == "add" || verb == "change" || verb == "delete" && GatewayTools.away.containsMatchIn(said))
                }
            var reply = model.reply(ModelRequest(talk.toList(), open, facts, correction, think && !stuck, stuck, about.takeIf { correction != null }))
            // Also when it makes up another search after the whole app was looked through.
            fun again(call: Call) = call.tool in finished || finished.isNotEmpty() && open.none { it.isSearch() || it.name == call.tool } &&
                call.tool.substringAfter('/').startsWith("find")
            if (!stuck && reply.calls.any(::again)) {
                stuck = true
                refusals += AGAIN
                correction = null
                continue
            }
            val now = Situation(said, talk.toList(), open, saidDates, dates.day())
            val looked = if (reply.calls.isEmpty()) runner.takeIf { talk.last() is Turn.Person && ('?' in reply.text || tells) }?.lookBeforeAsking(now)
                else reply.calls.filter { call -> open.any { it.name == call.tool } }.firstNotNullOfOrNull { runner.lookBefore(it, now) }
            if (looked != null) {
                similar = similar || reply.calls.isNotEmpty()
                use(looked)
                continue
            }
            fun List<Call>.direct() = isNotEmpty() && all { call -> open.any { it.name == call.tool && DirectChange.isDirect(it) } }
            // Code sees when a quick answer is doubtful. A change in which code finds the item is checked when it is found.
            fun inDoubt() = !reply.calls.direct() && (similar || refusals.isNotEmpty() || reply.calls.any { check(it, now) is Checked.Wrong })
            // The quick answer stays as the way out if the second one can't be used. Not when it was stuck: then thinking
            // led LFM3 back to searching.
            if (!think && !stuck && reply.calls.any { call -> tools.any { it.name == call.tool && it.changes } } &&
                (secondLook == SecondLook.ALWAYS || secondLook == SecondLook.IN_DOUBT && inDoubt())) {
                think = true
                val quick = reply
                reply = model.reply(ModelRequest(talk.toList(), open, facts, correction, think))
                // Thinking can end in half a call. Then a quick answer that passes every check counts. A needless question
                // or a refused call only gives way to something new, never to a change of what is saved.
                val adds = quick.calls.all { "_id" !in it.values && it.tool != GatewayTools.UNDO.name }
                val unusable = if (reply.calls.isEmpty()) reply.text.isBlank() || adds && '?' in reply.text
                    else reply.calls.any { it.tool.isEmpty() || adds && check(it, now) is Checked.Wrong }
                // The quick answer changed an item that was shown, and thinking only wants to search somewhere else.
                val wanders = quick.calls.any { "_id" in it.values } && reply.calls.isNotEmpty() &&
                    reply.calls.all { call -> open.none { it.name == call.tool && it.changes } }
                if ((unusable || wanders) && quick.calls.all { check(it, now) is Checked.Fine }) reply = quick
                // The first look may have been an add, so nothing was looked up before this question.
                val asking = runner.takeIf { reply.calls.isEmpty() && '?' in reply.text && talk.last() is Turn.Person }?.lookBeforeAsking(now)
                if (asking != null) {
                    use(asking)
                    continue
                }
                // Thinking can lead to another kind of item, and that one may be saved already too.
                val other = reply.calls.filter { call -> quick.calls.none { it.tool == call.tool } && open.any { it.name == call.tool } }
                    .firstNotNullOfOrNull { runner.lookBefore(it, now) }
                if (other != null) {
                    use(other)
                    continue
                }
                if (reply.calls.any { it.tool in finished }) {
                    stuck = true
                    refusals += AGAIN
                    correction = null
                    continue
                }
            }
            correction = null
            if (reply.calls.any { listOf(it).direct() }) {
                val direct = reply.calls.filter { listOf(it).direct() }
                val picked = direct.map { runner.pick(it, now) }
                val one = picked.singleOrNull()?.takeIf { reply.calls.size == 1 }
                if (one is Picked.Nothing) {
                    // The person spoke of something that is there. It isn't, so nothing is added in its place, unless they
                    // asked for something new and the model took the wrong tool.
                    if (saved.isNotEmpty()) return end(Ending.GAVE_UP)
                    if (Checks.changing.containsMatchIn(said) || Deletion.isAsked(said) || !Evidence.asksToAdd(said, tools)) return end(Ending.WORDS, NOT_FOUND)
                    tools = tools.filterNot { it.name == direct.single().tool }
                    correction = NOT_THERE
                    refusals += NOT_THERE
                    if (corrections() > maxCorrections) return end(Ending.WORDS, NOT_FOUND)
                    continue
                }
                val lookups = picked.mapNotNull {
                    when (it) {
                        is Picked.Item -> it.looked
                        is Picked.ToSee -> it.looked
                        is Picked.Ask -> it.looked
                        Picked.Nothing -> null
                    }
                }
                lookups.forEach(::use)
                if (one is Picked.Ask) return outcome(Ending.WORDS, one.question, one.about, after = one.question)
                if (one !is Picked.Item) {
                    if (lookups.isEmpty()) return if (saved.isEmpty()) end(Ending.WORDS, NOT_FOUND) else end(Ending.GAVE_UP)
                    continue
                }
                val item = one.looked.found.result.items().single()
                val given = one.call.values.filterKeys { !it.startsWith("_") }
                // Nothing is new. If the person corrects something, the model has written the old value, and looks again.
                if (given.isNotEmpty() && given.all { (name, value) -> item[name] == value } && !Checks.changing.containsMatchIn(said) &&
                    !Evidence.negated.containsMatchIn(said)) return end(Ending.WORDS, "That's already saved: ${item.inShort()}. Nothing was changed.")
                reply = reply.copy(calls = listOf(one.call))
                open = tools.filter { it.name !in finished }
            }
            if (reply.calls.isEmpty()) {
                if (saved.isEmpty() && '?' !in said && claims.containsMatchIn(reply.text)) {
                    // "Done, I added it" without a call. The person would believe it.
                    correction = NOT_SAVED
                    refusals += NOT_SAVED
                    if (corrections() > maxCorrections) return end(Ending.GAVE_UP)
                    continue
                }
                // "Her tooth fell out" was told and the tooth was found, but the model only talks about it or offers to change it.
                val canChange = next.any { tool -> tool.changes && open.any { it.name == tool.name } }
                val found = ran.flatMap { it.result?.items().orEmpty() }.distinctBy { it["_id"] }
                // Only when code can tell which one is meant. Otherwise the push leads to a change of the wrong item.
                val meant = now.closest(found, next.map { it.appName }.distinct().joinToString(" ")).singleOrNull()
                if (!offered && saved.isEmpty() && canChange && meant != null && (tells || tellsToo && offers.containsMatchIn(reply.text))) {
                    offered = true
                    think = true
                    about = meant["_id"]
                    correction = DO_IT
                    continue
                }
                // The first part is saved, and the model says that the other one didn't work.
                if (saved.isNotEmpty() && failing.containsMatchIn(reply.text)) return end(Ending.GAVE_UP)
                // The model sometimes thinks aloud, about its tools. That is no answer for a person.
                if (reply.text.isNotBlank() && tools.none { it.name.asToolWord() in reply.text || it.name in reply.text })
                    return end(Ending.WORDS, reply.text)
                // It was only asked whether something is left, and named nothing.
                if (beforeRest == ran.size) return end(Ending.CHANGED)
                correction = THINKING_ALOUD
                refusals += THINKING_ALOUD
                if (saved.isNotEmpty() || corrections() > maxCorrections) return end(Ending.GAVE_UP)
                continue
            }

            val situation = Situation(said, talk.toList(), open, saidDates, dates.day())
            val checked = reply.calls.map { call -> (if (offered) copyOfShown(call, situation) else null) ?: check(call, situation) }
            checked.filterIsInstance<Checked.Ask>().firstOrNull()?.let {
                // For "yes", the tool has to be there again.
                next += situation.tools.filter { tool -> tool.name == it.about?.tool }
                return outcome(Ending.WORDS, it.question, it.about, after = it.question)
            }
            val wrong = checked.filterIsInstance<Checked.Wrong>()
            if (wrong.isNotEmpty()) {
                // One wrong call stops all calls of this answer, so that a retry can't save the good ones twice.
                correction = wrong.map { it.reason }.distinct().joinToString(" ")
                about = wrong.mapNotNull { it.about }.distinct().singleOrNull()
                refusals += listOfNotNull(correction)
                if (saved.isNotEmpty() || corrections() > maxCorrections) return end(Ending.GAVE_UP)
                continue
            }
            val fine = checked.filterIsInstance<Checked.Fine>()
            var calls = fine.map { it.call }.distinct()
            // The rest of a sentence never adds with the same tool again. One item missing is better than one twice.
            if (beforeRest == ran.size && calls.any { call -> situation.tool(call).changes && ran.any { it.call.tool == call.tool } }) {
                // The same thing once more is nothing new. But when something else is left out, the person has to know.
                fun Call.asked() = values - ItemNumbers.VERSION
                val other = calls.any { call -> !call.tool.substringAfter('/').startsWith("add-") && ran.none { it.call.tool == call.tool && it.call.asked() == call.asked() } }
                return outcome(Ending.CHANGED, "", after = REST.takeIf { other })
            }
            if (calls.any { call -> ran.any { it.call == call } }) {
                correction = AGAIN
                refusals += AGAIN
                if (saved.isNotEmpty() || corrections() > maxCorrections) return end(Ending.STOPPED)
                continue
            }
            repairs += fine.flatMap { it.repairs }
            val hint = calls.singleOrNull()?.takeIf { !hinted }?.let { LeftOut.hint(it, situation) }
            if (hint != null) {
                hinted = true
                val first = calls.single()
                val second = model.reply(ModelRequest(talk.toList(), open, facts, hint, think = false, stuck)).calls.singleOrNull()
                    ?.takeIf { it.tool == first.tool }?.let { LeftOut.filledIn(first, it, situation) }
                val better = second?.takeIf { it != first }?.let { check(it, situation) } as? Checked.Fine
                if (better != null) {
                    calls = listOf(better.call)
                    repairs += "${(better.call.values.keys - first.values.keys).joinToString()}: filled in after a second look"
                }
            }
            val refused = mutableListOf<String>()
            for (call in calls) when (val result = runner.run(requestId, call, situation)) {
                is Ran.Refused -> refused += result.reason
                is Ran.Done -> {
                    val used = Turn.Used(call, result.result)
                    ran += used
                    talk += used
                    next += result.next
                    finished += result.finished
                    if (situation.tool(call).changes) saved += result.words.ifEmpty { "Saved." }
                }
            }
            tools = withNext()
            if (refused.isNotEmpty()) {
                correction = refused.distinct().joinToString(" ")
                refusals += listOfNotNull(correction)
            }
            // After something was saved there is no second try, because it could save the same thing again. It only goes on
            // to use what the same answer looked up, as in "add the kale, and the poppies are good until 2028".
            if (saved.isNotEmpty() && refused.isNotEmpty()) return end(Ending.GAVE_UP)
            if (saved.isNotEmpty() && calls.all { situation.tool(it).changes }) {
                if (beforeRest != null || !RestOfIt.mayBeLeft(said, ran.filter { used -> tools.any { it.name == used.call.tool && it.changes } }, tools)) return end(Ending.CHANGED)
                beforeRest = ran.size
                finished.clear()
                stuck = false
                val last = talk.last() as Turn.Used
                talk[talk.lastIndex] = last.copy(result = JsonObject(last.result.orEmpty() + ("note" to JsonPrimitive(REST_OF_IT))))
            }
            if (corrections() > maxCorrections) return end(Ending.GAVE_UP)
        } } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without this the person would not hear what was saved, and would say it again.
            if (saved.isEmpty()) throw e
            return end(Ending.GAVE_UP)
        }
        return end(if (saved.isEmpty()) Ending.STOPPED else Ending.GAVE_UP)
    }

    private fun AgentTool.isSearch() = !changes && name.substringAfter('/').startsWith("find-")

    private companion object {
        const val REST_OF_IT = "This part is saved. If the person also asked for something else, do that now. If not, answer: Done."
        /** English so far, like the numbers. Not for an answer to a question, such as "Yes, the tent is saved". */
        val claims = Regex(
            """^\W*(done|added|saved|deleted|removed|changed|updated|logged|recorded|noted)\b|""" +
                """\b(I|I've|I have|has been|have been) (just |now |also |already )*(added|saved|deleted|removed|changed|updated|logged|recorded|noted)\b""",
            RegexOption.IGNORE_CASE,
        )
        val failing = Regex("""\b(couldn't|could not|can't|cannot|didn't find|not find|not saved|isn't saved|aren't saved|no .{1,40} found)\b""", RegexOption.IGNORE_CASE)
        /**
         * The person wants to know something, or only thinks aloud. Then nothing is pushed towards a change. When in
         * doubt it counts as such, because doing nothing is better than changing the wrong thing.
         */
        val asks = Regex(
            """\?|^\W*((and|so|ok|okay|hey|well|um|also)\W+)*(is|are|was|were|do|does|did|have|has|can|could|will|would|should|any|show|tell|list|find|look|give|read|count|check|remind|search)\b|""" +
                """\b(who|what|when|where|which|why|how|whether|wonder(ing)?|remind me|tell me|let me know|curious|not sure|maybe|perhaps|might|some time|someday|I should|I really should)\b""",
            RegexOption.IGNORE_CASE,
        )
        val sentenceEnd = Regex("""(?<=[.!?;])\s+""")
        /** The model says that it could do it. */
        val offers = Regex("""\?|\b(let me know|if you('d| would)? (like|want)|I can|I could)\b""", RegexOption.IGNORE_CASE)
        const val DO_IT = "The person told you this so that it is saved. If it is about one of the items you found, change that item now. " +
            "Ask only if you can't tell which item it is."
        const val NOT_THERE = "Nothing saved fits that. If it is something new, add it. If not, say that it isn't saved."
        const val NOT_SAVED = "Nothing was saved or changed yet. Call the tool that does it, or say what is missing."
        const val NOT_DONE = "I couldn't do that. Nothing was changed. Can you say it in another way?"
        const val NOT_FOUND = "I couldn't find that. Nothing was changed."
        const val AGAIN = "You already did that. Use the result you have."
        const val THINKING_ALOUD = "Call a tool, or answer the person in one plain sentence without naming tools."
        const val REST = "Something else you asked for didn't work."
    }

    /** Asked to change what it had found, the model adds the very same thing again. */
    private fun copyOfShown(call: Call, situation: Situation): Checked.Wrong? {
        if (!call.tool.substringAfter('/').startsWith("add-") || call.values.isEmpty()) return null
        val kind = call.tool.replaceFirst("/add-", "/find-")
        val same = situation.talk.takeLastWhile { it !is Turn.Person }.filterIsInstance<Turn.Used>().filter { it.call.tool == kind }
            .flatMap { it.result?.items().orEmpty() }.find { item -> call.values.all { (name, value) -> item[name] == value } } ?: return null
        return Checked.Wrong("That is saved already. Change the saved one: what is different now?", same["_id"])
    }

    private fun check(call: Call, situation: Situation): Checked {
        var current = Checked.Fine(call)
        for (check in checks) {
            when (val next = check.check(current.call, situation)) {
                is Checked.Wrong, is Checked.Ask -> return next
                is Checked.Fine -> current = Checked.Fine(next.call, current.repairs + next.repairs)
            }
        }
        return current
    }
}
