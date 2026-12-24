package dev.miniapp.harness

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

/** One entry of the conversation that the model gets. */
sealed interface Turn {
    data class Person(val said: String) : Turn
    data class Assistant(val said: String) : Turn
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

/** Runs a call that passed every check. For our app this is the gateway, which checks again and keeps the undo. */
fun interface ToolRunner {
    suspend fun run(call: Call): JsonObject
}

/** What a check may look at. */
data class Situation(
    val said: String,
    val talk: List<Turn>,
    val tools: List<AgentTool>,
    /** The days that were named anywhere in the conversation, because "take that out again" can mean last night's. */
    val dates: List<SaidDate>,
) {
    fun tool(call: Call) = tools.first { it.name == call.tool }
}

sealed interface Checked {
    /** [repairs] says in words what code changed. It is always reported, so a repair never hides a mistake. */
    data class Fine(val call: Call, val repairs: List<String> = emptyList()) : Checked
    /** [reason] is for the model: one short sentence about what is wrong, without the wrong call. */
    data class Wrong(val reason: String) : Checked
}

/** Looks at one proposed call before it runs. Plain code, never a model. */
fun interface Check {
    fun check(call: Call, situation: Situation): Checked
}

enum class Ending {
    /** The model answered in words. */
    WORDS,
    /** Something was changed. The app shows what, with Undo, from its own record and not from the model's words. */
    CHANGED,
    /** No usable answer after the correction. Nothing of that answer ran. */
    GAVE_UP,
    /** The limit of rounds was reached, or the model asked for the same thing again. */
    STOPPED,
}

data class Outcome(
    val ending: Ending,
    /** The model's words. Empty unless [ending] is [Ending.WORDS]. */
    val text: String,
    val ran: List<Turn.Used>,
    val repairs: List<String>,
    /** Why answers were turned down. For tests and measurements. */
    val refusals: List<String>,
    val rounds: Int,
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
    /**
     * Quick answers for questions, and a second look with thinking before anything changes. Code decides this from the
     * tool that the model picked. The quick answer is then thrown away.
     */
    private val thinkBeforeChange: Boolean = true,
    private val maxRounds: Int = 4,
    private val maxCorrections: Int = 1,
) {
    init {
        require(maxRounds > 0 && maxCorrections >= 0)
    }

    suspend fun answer(said: String, before: List<Turn> = emptyList()): Outcome {
        val tools = Checks.ofNamedApps(said, finder.find(said, before))
        val facts = dates.find(said).map { it.asFact() }
        val talk = (before + Turn.Person(said)).toMutableList()
        val saidDates = dates.find(talk)
        val ran = mutableListOf<Turn.Used>()
        val repairs = mutableListOf<String>()
        val refusals = mutableListOf<String>()
        var correction: String? = null
        var think = false
        var rounds = 0
        fun end(ending: Ending, text: String = "") = Outcome(ending, text, ran, repairs, refusals, rounds)

        while (rounds < maxRounds) {
            rounds++
            var reply = model.reply(ModelRequest(talk.toList(), tools, facts, correction, think))
            if (thinkBeforeChange && !think && reply.calls.any { call -> tools.any { it.name == call.tool && it.changes } }) {
                think = true
                reply = model.reply(ModelRequest(talk.toList(), tools, facts, correction, think))
            }
            correction = null
            if (reply.calls.isEmpty()) return end(Ending.WORDS, reply.text)

            val situation = Situation(said, talk.toList(), tools, saidDates)
            val checked = reply.calls.map { check(it, situation) }
            val wrong = checked.filterIsInstance<Checked.Wrong>()
            if (wrong.isNotEmpty()) {
                // One wrong call stops all calls of this answer, so that a retry can't save the good ones twice.
                correction = wrong.map { it.reason }.distinct().joinToString(" ")
                refusals += correction
                if (refusals.size > maxCorrections) return end(Ending.GAVE_UP)
                continue
            }
            val fine = checked.filterIsInstance<Checked.Fine>()
            val calls = fine.map { it.call }.distinct()
            if (calls.any { call -> ran.any { it.call == call } }) return end(Ending.STOPPED)
            repairs += fine.flatMap { it.repairs }
            for (call in calls) {
                val used = Turn.Used(call, runner.run(call))
                ran += used
                talk += used
            }
            if (calls.all { situation.tool(it).changes }) return end(Ending.CHANGED)
        }
        return end(Ending.STOPPED)
    }

    private fun check(call: Call, situation: Situation): Checked {
        var current = Checked.Fine(call)
        for (check in checks) {
            when (val next = check.check(current.call, situation)) {
                is Checked.Wrong -> return next
                is Checked.Fine -> current = Checked.Fine(next.call, current.repairs + next.repairs)
            }
        }
        return current
    }
}
