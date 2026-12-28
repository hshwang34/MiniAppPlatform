package dev.miniapp.harness

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/**
 * "Which walks were over 5 km?" The model never sees that a search can have a lowest and a highest number, because two more
 * inputs for every number are a lot to read in every run, and hardly any question needs them. It gives the plain number, and
 * code reads "over" in the sentence. English so far, like the numbers.
 */
internal object Compared : Check {
    private const val AMOUNT = """((?:\d+(?:[.,]\d+)*|\p{L}+)(?:[ -]\p{L}+)?)"""
    private const val LONGER = """(?:more|longer|higher|bigger|larger|heavier|older|greater|hotter|warmer|faster|later)"""
    private const val SHORTER = """(?:less|fewer|shorter|lower|smaller|lighter|younger|cheaper|colder|cooler|slower|earlier)"""
    private val between = pattern("""between $AMOUNT and $AMOUNT""")
    private val atLeast = pattern("""(?:at least|no $SHORTER than|not $SHORTER than|minimum of) $AMOUNT|$AMOUNT or $LONGER""")
    private val atMost = pattern("""(?:at most|up to|no $LONGER than|not $LONGER than|maximum of) $AMOUNT|$AMOUNT or $SHORTER""")
    private val over = pattern("""(?:over|above|$LONGER than) $AMOUNT""")
    private val under = pattern("""(?:under|below|$SHORTER than) $AMOUNT""")

    private data class Limits(val low: Double?, val high: Double?, val without: Boolean, val said: Set<Double>)

    override fun check(call: Call, situation: Situation): Checked {
        val fields = (situation.tool(call).inputs["properties"] as? JsonObject).orEmpty()
        val numbers = fields.keys.filter { "$it-min" in fields && "$it-max" in fields }
        if (numbers.isEmpty() || numbers.any { "$it-min" in call.values || "$it-max" in call.values }) return Checked.Fine(call)
        val limits = limits(situation.said) ?: return Checked.Fine(call)
        val given = numbers.filter { name -> call.values[name]?.number()?.let { value -> limits.said.any { Numbers.sameAmount(it, value) } } == true }
        // Without a number from the model, only an app with a single number leaves no doubt about which one is meant.
        val name = given.singleOrNull() ?: numbers.singleOrNull()?.takeIf { it !in call.values } ?: return Checked.Fine(call)
        val isWhole = (fields.getValue(name).jsonObject["type"] as? JsonPrimitive)?.content == "integer"
        // "90 minutes" can be saved as 1.5 hours, so the limit is in the unit that the model gave.
        val unit = call.values[name]?.number()?.let { value -> limits.said.first { Numbers.sameAmount(it, value) }.let { if (it == 0.0) 1.0 else value / it } } ?: 1.0
        fun limit(value: Double, up: Boolean): JsonElement {
            val at = value * unit
            return when {
                isWhole && up -> JsonPrimitive((if (limits.without) Math.floor(at) + 1 else Math.ceil(at)).toLong())
                isWhole -> JsonPrimitive((if (limits.without) Math.ceil(at) - 1 else Math.floor(at)).toLong())
                limits.without -> JsonPrimitive(if (up) Math.nextUp(at) else Math.nextDown(at))
                else -> JsonPrimitive(at)
            }
        }
        val values = call.values - name + listOfNotNull(
            limits.low?.let { "$name-min" to limit(it, up = true) }, limits.high?.let { "$name-max" to limit(it, up = false) },
        )
        return Checked.Fine(Call(call.tool, JsonObject(values)), listOf("$name: compared, as it was said"))
    }

    private fun limits(said: String): Limits? {
        between.find(said)?.amounts()?.let { (a, b) -> return Limits(minOf(a, b), maxOf(a, b), false, setOf(a, b)) }
        atLeast.find(said)?.amounts()?.let { return Limits(it[0], null, false, it.toSet()) }
        atMost.find(said)?.amounts()?.let { return Limits(null, it[0], false, it.toSet()) }
        over.find(said)?.amounts()?.let { return Limits(it[0], null, true, it.toSet()) }
        under.find(said)?.amounts()?.let { return Limits(null, it[0], true, it.toSet()) }
        return null
    }

    /** Null when one of the words is no number, as in "over the hill". */
    private fun MatchResult.amounts(): List<Double>? {
        val words = groupValues.drop(1).filter { it.isNotEmpty() }
        return words.map { Numbers.inText(it).singleOrNull() ?: return null }
    }

    private fun pattern(text: String) = Regex("""\b(?:$text)""", RegexOption.IGNORE_CASE)
    private fun JsonElement.number() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
}
