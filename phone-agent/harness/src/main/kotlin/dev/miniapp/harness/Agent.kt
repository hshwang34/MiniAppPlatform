package dev.miniapp.harness

import java.util.UUID
import kotlinx.coroutines.CancellationException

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
        val tools = Checks.ofNamedApps(said, (if (agreed) more + listed else listed + more).distinctBy { it.name })
        val answer = Answer(said, tools, (before + Turn.Person(said)).toMutableList(), dates, newId(), maxCorrections)
        try {
            while (answer.rounds < maxRounds) {
                answer.rounds++
                round(answer)?.let { return it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without this the person would not hear what was saved, and would say it again.
            if (answer.saved.isEmpty()) throw e
            return answer.end(Ending.GAVE_UP)
        }
        return answer.end(if (answer.saved.isEmpty()) Ending.STOPPED else Ending.GAVE_UP)
    }

    // Each of these handles one kind of reply. Null means that the model is asked again.

    private suspend fun round(answer: Answer): Outcome? {
        val open = answer.open()
        var reply = model.reply(answer.request(open))
        if (!answer.stuck && reply.calls.any { answer.isAgain(it, open) }) {
            answer.getsStuck()
            return null
        }
        val now = answer.situation(open)
        val looked = lookFirst(answer, reply, now)
        if (looked != null) {
            answer.similar = answer.similar || reply.calls.isNotEmpty()
            answer.use(looked)
            return null
        }
        if (needsSecondLook(answer, reply, now)) reply = secondLook(answer, reply, now) ?: return null
        answer.correction = null
        return when {
            reply.calls.any { isDirect(it, open) } -> directChange(answer, reply.calls, now)
            reply.calls.isEmpty() -> words(answer, reply.text, now)
            else -> calls(answer, reply.calls, open)
        }
    }

    /** What code looks up by itself before a question or a call of the model counts. */
    private suspend fun lookFirst(answer: Answer, reply: ModelReply, now: Situation): Looked? =
        if (reply.calls.isEmpty()) {
            if (answer.isFresh && ('?' in reply.text || answer.tells)) runner.lookBeforeAsking(now) else null
        } else reply.calls.filter { call -> now.tools.any { it.name == call.tool } }
            .firstNotNullOfOrNull { runner.lookBefore(it, now) }

    private fun isDirect(call: Call, open: List<AgentTool>) =
        open.any { it.name == call.tool && DirectChange.isDirect(it) }

    private fun needsSecondLook(answer: Answer, reply: ModelReply, now: Situation): Boolean {
        // Not when it was stuck: then thinking led LFM3 back to searching.
        if (answer.think || answer.stuck) return false
        if (reply.calls.none { call -> answer.tools.any { it.name == call.tool && it.changes } }) return false
        // Code sees when a quick answer is doubtful. A change in which code finds the item is checked when it is found.
        fun inDoubt() = !reply.calls.all { isDirect(it, now.tools) } &&
            (answer.similar || answer.hasRefusals || reply.calls.any { check(it, now) is Checked.Wrong })
        return secondLook == SecondLook.ALWAYS || secondLook == SecondLook.IN_DOUBT && inDoubt()
    }

    /**
     * Asks again with thinking. The quick answer stays as the way out if the second one can't be used.
     *
     * @return null if something came up that the model has to see first.
     */
    private suspend fun secondLook(answer: Answer, quick: ModelReply, now: Situation): ModelReply? {
        answer.think = true
        val open = now.tools
        var reply = model.reply(answer.secondRequest(open))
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
        val asks = reply.calls.isEmpty() && '?' in reply.text && answer.isFresh
        // Thinking can lead to another kind of item, and that one may be saved already too.
        val others = reply.calls
            .filter { call -> quick.calls.none { it.tool == call.tool } && open.any { it.name == call.tool } }
        val looked = (if (asks) runner.lookBeforeAsking(now) else null)
            ?: others.firstNotNullOfOrNull { runner.lookBefore(it, now) }
        if (looked != null) {
            answer.use(looked)
            return null
        }
        if (reply.calls.any { it.tool in answer.finished }) {
            answer.getsStuck()
            return null
        }
        return reply
    }

    /** The model named the item in the person's words, and code finds it. */
    private suspend fun directChange(answer: Answer, calls: List<Call>, now: Situation): Outcome? {
        val direct = calls.filter { isDirect(it, now.tools) }
        val picked = direct.map { runner.pick(it, now) }
        val one = picked.singleOrNull()?.takeIf { calls.size == 1 }
        if (one is Picked.Nothing) return notThere(answer, direct.single())
        val lookups = picked.mapNotNull {
            when (it) {
                is Picked.Item -> it.looked
                is Picked.ToSee -> it.looked
                is Picked.Ask -> it.looked
                Picked.Nothing -> null
            }
        }
        lookups.forEach(answer::use)
        if (one is Picked.Ask) return answer.outcome(Ending.WORDS, one.question, one.about, after = one.question)
        if (one !is Picked.Item) {
            if (lookups.isNotEmpty()) return null
            if (answer.saved.isNotEmpty()) return answer.end(Ending.GAVE_UP)
            return answer.end(Ending.WORDS, Answer.NOT_FOUND)
        }
        val item = one.looked.found.result.items().single()
        val given = one.call.values.filterKeys { !it.startsWith("_") }
        // Nothing is new. If the person corrects something, the model has written the old value, and looks again.
        if (given.isNotEmpty() && given.all { (name, value) -> item[name] == value } &&
            !Checks.changing.containsMatchIn(answer.said) && !Evidence.negated.containsMatchIn(answer.said)
        ) return answer.end(Ending.WORDS, "That's already saved: ${item.inShort()}. Nothing was changed.")
        return calls(answer, listOf(one.call), answer.tools.filter { it.name !in answer.finished })
    }

    /**
     * The person spoke of something that is there. It isn't, so nothing is added in its place, unless they asked for
     * something new and the model took the wrong tool.
     */
    private fun notThere(answer: Answer, call: Call): Outcome? {
        val said = answer.said
        if (answer.saved.isNotEmpty()) return answer.end(Ending.GAVE_UP)
        val changes = Checks.changing.containsMatchIn(said) || Deletion.isAsked(said)
        if (changes || !Evidence.asksToAdd(said, answer.tools)) return answer.end(Ending.WORDS, Answer.NOT_FOUND)
        answer.tools = answer.tools.filterNot { it.name == call.tool }
        answer.turnDown(NOT_THERE)
        return if (answer.isOutOfCorrections) answer.end(Ending.WORDS, Answer.NOT_FOUND) else null
    }

    /** The model used no tool. */
    private fun words(answer: Answer, text: String, now: Situation): Outcome? {
        val saved = answer.saved.isNotEmpty()
        if (!saved && '?' !in answer.said && claims.containsMatchIn(text)) {
            // "Done, I added it" without a call. The person would believe it.
            answer.turnDown(NOT_SAVED)
            return if (answer.isOutOfCorrections) answer.end(Ending.GAVE_UP) else null
        }
        // "Her tooth fell out" was told and the tooth was found, but the model only talks about it or offers to change
        // it.
        val next = answer.next
        val canChange = next.any { tool -> tool.changes && now.tools.any { it.name == tool.name } }
        // Only when code can tell which one is meant. Otherwise the push leads to a change of the wrong item.
        val meant = now.closest(answer.found(), next.map { it.appName }.distinct().joinToString(" ")).singleOrNull()
        val wantsIt = answer.tells || answer.tellsToo && offers.containsMatchIn(text)
        if (!answer.offered && !saved && canChange && meant != null && wantsIt) {
            answer.push(meant)
            return null
        }
        // The first part is saved, and the model says that the other one didn't work.
        if (saved && failing.containsMatchIn(text)) return answer.end(Ending.GAVE_UP)
        // The model sometimes thinks aloud, about its tools. That is no answer for a person.
        if (text.isNotBlank() && answer.tools.none { it.name.asToolWord() in text || it.name in text }) {
            return answer.end(Ending.WORDS, text)
        }
        // It was only asked whether something is left, and named nothing.
        if (answer.nothingSinceRest) return answer.end(Ending.CHANGED)
        answer.turnDown(THINKING_ALOUD)
        return if (saved || answer.isOutOfCorrections) answer.end(Ending.GAVE_UP) else null
    }

    /** Checks the calls and runs them if every one passes. */
    private suspend fun calls(answer: Answer, proposed: List<Call>, open: List<AgentTool>): Outcome? {
        val now = answer.situation(open)
        val checked = proposed.map { (if (answer.offered) copyOfShown(it, now) else null) ?: check(it, now) }
        checked.filterIsInstance<Checked.Ask>().firstOrNull()?.let {
            // For "yes", the tool has to be there again.
            answer.next += open.filter { tool -> tool.name == it.about?.tool }
            return answer.outcome(Ending.WORDS, it.question, it.about, after = it.question)
        }
        val wrong = checked.filterIsInstance<Checked.Wrong>()
        if (wrong.isNotEmpty()) {
            // One wrong call stops all calls of this answer, so that a retry can't save the good ones twice.
            answer.turnDown(wrong.map { it.reason }.distinct().joinToString(" "))
            answer.about = wrong.mapNotNull { it.about }.distinct().singleOrNull()
            return if (answer.saved.isNotEmpty() || answer.isOutOfCorrections) answer.end(Ending.GAVE_UP) else null
        }
        val fine = checked.filterIsInstance<Checked.Fine>()
        val calls = fine.map { it.call }.distinct()
        // The rest of a sentence never adds with the same tool again. One item missing is better than one twice.
        if (answer.nothingSinceRest && calls.any { now.tool(it).changes && answer.hasUsed(it.tool) }) {
            return answer.outcome(Ending.CHANGED, "", after = Answer.REST.takeIf { calls.any(answer::isLeftOut) })
        }
        if (calls.any { call -> answer.ran.any { it.call == call } }) {
            answer.turnDown(Answer.AGAIN)
            return if (answer.saved.isNotEmpty() || answer.isOutOfCorrections) answer.end(Ending.STOPPED) else null
        }
        answer.repairs += fine.flatMap { it.repairs }
        return run(answer, calls.singleOrNull()?.let { listOf(filledIn(answer, it, now)) } ?: calls, now)
    }

    /** The [call] with what the model had left out, if it sees that once it is told. */
    private suspend fun filledIn(answer: Answer, call: Call, now: Situation): Call {
        if (answer.hinted) return call
        val hint = LeftOut.hint(call, now) ?: return call
        answer.hinted = true
        val second = model.reply(answer.hintRequest(now.tools, hint)).calls.singleOrNull()
            ?.takeIf { it.tool == call.tool }?.let { LeftOut.filledIn(call, it, now) }
        val better = second?.takeIf { it != call }?.let { check(it, now) } as? Checked.Fine ?: return call
        val names = (better.call.values.keys - call.values.keys).joinToString()
        answer.repairs += "$names: filled in after a second look"
        return better.call
    }

    private suspend fun run(answer: Answer, calls: List<Call>, now: Situation): Outcome? {
        val refused = mutableListOf<String>()
        for (call in calls) when (val result = runner.run(answer.requestId, call, now)) {
            is Ran.Refused -> refused += result.reason
            is Ran.Done -> {
                answer.use(call, result)
                if (now.tool(call).changes) answer.saved += result.words.ifEmpty { "Saved." }
            }
        }
        answer.withNext()
        if (refused.isNotEmpty()) answer.turnDown(refused.distinct().joinToString(" "))
        if (answer.saved.isNotEmpty()) {
            // After something was saved there is no second try, because it could save the same thing again. It only
            // goes on to use what the same answer looked up, as in "add the kale, and the poppies are good until 2028".
            if (refused.isNotEmpty()) return answer.end(Ending.GAVE_UP)
            if (calls.all { now.tool(it).changes }) {
                if (answer.askedForRest || !mayBeLeft(answer)) return answer.end(Ending.CHANGED)
                answer.askForRest()
            }
        }
        return if (answer.isOutOfCorrections) answer.end(Ending.GAVE_UP) else null
    }

    private fun mayBeLeft(answer: Answer): Boolean {
        val changed = answer.ran.filter { used -> answer.tools.any { it.name == used.call.tool && it.changes } }
        return RestOfIt.mayBeLeft(answer.said, changed, answer.tools)
    }

    private companion object {
        /** English so far, like the numbers. Not for an answer to a question, such as "Yes, the tent is saved". */
        val claims = Regex(
            """^\W*(done|added|saved|deleted|removed|changed|updated|logged|recorded|noted)\b|""" +
                """\b(I|I've|I have|has been|have been) (just |now |also |already )*(added|saved|deleted|removed|changed|updated|logged|recorded|noted)\b""",
            RegexOption.IGNORE_CASE,
        )
        val failing =
            Regex(
                """\b(couldn't|could not|can't|cannot|didn't find|not find|not saved|isn't saved|aren't saved|no .{1,40} found)\b""",
                RegexOption.IGNORE_CASE,
            )

        /** The model says that it could do it. */
        val offers =
            Regex("""\?|\b(let me know|if you('d| would)? (like|want)|I can|I could)\b""", RegexOption.IGNORE_CASE)

        // For the model.
        const val NOT_THERE =
            "Nothing saved fits that. If it is something new, add it. If not, say that it isn't saved."
        const val NOT_SAVED = "Nothing was saved or changed yet. Call the tool that does it, or say what is missing."
        const val THINKING_ALOUD = "Call a tool, or answer the person in one plain sentence without naming tools."
    }

    /** Asked to change what it had found, the model adds the very same thing again. */
    private fun copyOfShown(call: Call, situation: Situation): Checked.Wrong? {
        if (!call.tool.substringAfter('/').startsWith("add-") || call.values.isEmpty()) return null
        val kind = call.tool.replaceFirst("/add-", "/find-")
        val same = situation.talk.takeLastWhile {
            it !is Turn.Person
        }.filterIsInstance<Turn.Used>().filter { it.call.tool == kind }
            .flatMap {
                it.result?.items().orEmpty()
            }.find { item -> call.values.all { (name, value) -> item[name] == value } } ?: return null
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
