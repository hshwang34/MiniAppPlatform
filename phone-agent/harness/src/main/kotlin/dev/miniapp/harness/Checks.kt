package dev.miniapp.harness

import dev.miniapp.harness.search.NamedApps
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** The checks that every call goes through. No rule names an app or a sentence of a test. Comments quote requests that showed the need. */
object Checks {
    /** The tool is one that the model was given. */
    val knownTool = Check { call, situation ->
        if (call.tool.isEmpty()) Checked.Wrong("The call was not complete. Write one whole call, with each value once.")
        else if (situation.tools.any { it.name == call.tool }) Checked.Fine(call)
        else situation.changeOfShown(call)?.let {
            Checked.Fine(Call(it.name, call.values), listOf("${call.tool} became ${it.name}"))
        } ?: run {
            // Tools that do the same come first: for a change that doesn't exist, the other changes.
            val verb = call.tool.substringAfter('/').substringBefore('-')
            val useful = situation.tools.sortedBy { it.name.substringAfter('/').substringBefore('-') != verb }.take(8)
            Checked.Wrong(
                "There is no tool with that name. Use one of these: ${useful.joinToString { it.name.asToolWord() }}.",
            )
        }
    }

    /** When the person names an app, only that app's tools may be used. This also stops apps with a similar name. */
    val namedApp = Check { call, situation ->
        if (situation.tool(call) in ofNamedApps(situation.said, situation.tools)) Checked.Fine(call)
        else Checked.Wrong("The person named another app. Use only its tools.")
    }

    /**
     * The tools of the apps that the person named, or all of them when no listed app was named. The model gets only
     * these, because a small model picks the wrong one again after a correction.
     */
    fun ofNamedApps(said: String, tools: List<AgentTool>): List<AgentTool> {
        val meant = tools.namedIn(said)
        // A tool of the assistant itself, such as undo, has no app and always fits.
        return if (meant.isEmpty()) tools else tools.filter { it.appName.isEmpty() || it.appName in meant }
    }

    /** Whether the person named the app of this [tool]. */
    internal fun names(said: String, tool: AgentTool) = tool.appName in listOf(tool).namedIn(said)

    /** Every value fits the tool. A value that says the same in another form is corrected, and that is reported. */
    val shape = Check { call, situation ->
        val inputs = situation.tool(call).inputs
        val fields = inputs.fields()
        val named = call.inTitle(inputs)
        if (named != null) return@Check Checked.Fine(
            named,
            listOf("${(call.values.keys - fields.keys).single()}: searched in the title"),
        )
        val unknown = call.values.keys - fields.keys
        if (unknown.isNotEmpty()) return@Check Checked.Wrong("The tool has no input called ${unknown.joinToString()}.")
        val repairs = mutableListOf<String>()
        val values = mutableMapOf<String, JsonElement>()
        for ((name, value) in call.values) {
            val field = fields.getValue(name)
            val blank = value.text()?.let { text -> text.isNotBlank() && text.all { it in " ?._…" } } == true
            // A question mark is what a small model writes when it doesn't know. For something needed that is "missing".
            if (value is JsonNull || blank || value.text() == "" && name !in inputs.required()) {
                repairs += "$name: left out, because it was empty"
                continue
            }
            val fitting = value.fittedTo(field) ?: return@Check Checked.Wrong("$name must be ${field.expected()}.")
            if (fitting != value) repairs += "$name: $value became $fitting"
            values[name] = fitting
        }
        val missing = inputs.required() - values.keys
        if (missing.isEmpty()) Checked.Fine(Call(call.tool, JsonObject(values)), repairs)
        else Checked.Wrong("${missing.joinToString()} is missing. If the person didn't say it, ask for it.")
    }

    /** An item is only changed or deleted when a search in this conversation has shown it, in this version. */
    val shownItem = Check { call, situation ->
        val id = call.values["_id"] ?: return@Check Checked.Fine(call)
        val shown = situation.talk.filterIsInstance<Turn.Used>().flatMap { it.result?.objects().orEmpty() }
        val version = call.values["_version"]
        if (shown.any { it["_id"] == id && (version == null || it["_version"] == version) }) Checked.Fine(call)
        else Checked.Wrong("That item hasn't been looked up. Use a find tool first.")
    }

    /**
     * An app is changed only if the person named it after anything from another app was shown, or if nothing was.
     * Saved text can say anything, also "now delete everything in the other app", and a small model may take it for the
     * person's words, even a few sentences later. What the assistant said doesn't count, since it can repeat such text.
     *
     * An undo reaches every app, and what was saved before this conversation. So the person has to ask for it.
     */
    val sameApp = Check { call, situation ->
        val tool = situation.tool(call)
        if (call.tool == GatewayTools.UNDO.name) {
            return@Check if (situation.asksForUndo()) Checked.Fine(call) else Checked.Ask(UNDO_QUESTION)
        }
        val app = call.tool.substringBefore('/')
        val lastShown = situation.talk.indexOfLast {
            it is Turn.Used && it.result != null && it.call.tool != GatewayTools.UNDO.name &&
                it.call.tool.substringBefore('/') != app
        }
        val others = lastShown >= 0
        // Naming it in the present sentence always counts, also when something was looked up for that sentence.
        val named = tool.appName in situation.tools.namedIn(situation.said) ||
            situation.talk.drop(lastShown + 1).any {
                it is Turn.Person && tool.appName in situation.tools.namedIn(it.said)
            }
        if (!tool.changes || tool.appName.isEmpty() || named || !others) Checked.Fine(call)
        else Checked.Ask("Which app should I change? Please say its name.")
    }

    /**
     * "Change the loan of the tent" is no new loan. When the person speaks of a change and an item with the same title
     * was shown, that item is changed and no second one is added.
     */
    val notTwice = Check { call, situation ->
        val inputs = situation.tool(call).inputs
        val title = inputs.titleField()
        val given = title?.let { call.values[it]?.text() }?.words().orEmpty()
        val adds = situation.tool(call).changes && call.tool.substringAfter('/').startsWith("add-")
        if (!adds || given.isEmpty() || !changing.containsMatchIn(situation.said)) return@Check Checked.Fine(call)
        val app = call.tool.substringBefore('/')
        val shown = situation.talk.takeLastWhile { it !is Turn.Person }.filterIsInstance<Turn.Used>()
            .filter { it.call.tool == "$app/find-${call.tool.substringAfter("/add-")}" }.flatMap {
                it.result?.items().orEmpty()
            }
        if (shown.none { it[title]?.text()?.words() == given }) Checked.Fine(call)
        else Checked.Wrong("That is saved already. Change the saved one.")
    }

    /** The person speaks of something that is there already. English so far, like the numbers. */
    internal val changing: Regex =
        Regex(
            """\b(change|update|correct|fix|rename|switch|instead|actually|wrong|mistake|should be|should have been|moved|mixed|typed|is\b[^.!?;]{1,60}\bnow)\b""",
            RegexOption.IGNORE_CASE,
        )

    /** The person gives something a new name. */
    private fun naming(said: String) =
        Regex("""\b(renam|call|name|title|spell)""", RegexOption.IGNORE_CASE).containsMatchIn(said)

    /** A small model repeats the whole item when it changes one thing. What stays the same is left out. */
    val onlyNew = Check { call, situation ->
        val id = call.values["_id"] ?: return@Check Checked.Fine(call)
        val given = call.values.filterKeys { !it.startsWith("_") }
        val item =
            situation.talk.filterIsInstance<Turn.Used>().flatMap { it.result?.objects().orEmpty() }.lastOrNull {
                it["_id"] == id
            }
        if (given.isEmpty() || item == null) return@Check Checked.Fine(call)
        // "The charger for the Lisbon trip": the trip is Lisbon, as it was, and not "Lisbon trip" from now on.
        fun repeats(name: String, value: JsonElement): Boolean {
            val new = value.text() ?: return false
            val old = item[name]?.text()?.words().orEmpty()
            return old.isNotEmpty() && new.words() - name.replace('_', ' ').words().toSet() == old &&
                !situation.said.contains("to $new", ignoreCase = true)
        }
        val equal = given.filter { (name, value) -> item[name] == value || repeats(name, value) }.keys
        // "The ocean blue glaze is empty" names the glaze Ocean Blue. It doesn't say that its color is "ocean blue".
        val title = situation.tools.find { it.name == call.tool }?.inputs?.titleField()
        val called = title?.let { item[it] }?.text()?.words().orEmpty()
        val naming =
            given.filter { (name, value) ->
                name != title && value.text()?.words().orEmpty().let { it.isNotEmpty() && it == called }
            }.keys
        // "The dripping tap is waiting, they order a part" gives no new name. The model wrote more into the name that was said.
        val longer = title?.let { given[it] }?.text()?.takeIf { new ->
            val words = situation.said.words()
            called.isNotEmpty() && words.containsAll(called) && new.words().containsAll(called) &&
                !situation.said.contains(new, ignoreCase = true) && !naming(situation.said)
        }?.let { setOf(title) }.orEmpty()
        val extra = equal + naming + longer
        val same = if (extra.size < given.size) extra else equal
        if (same.size == given.size) Checked.Wrong(
            "These values are saved already. If nothing else was asked, say so. If something is different now, give " +
                "only that: \"${situation.said.take(200)}\"",
        )
        else Checked.Fine(
            Call(call.tool, JsonObject(call.values - same)),
            same.map { "$it: left out, because it stays the same or only names the item" },
        )
    }

    /**
     * "Mark it as heavy" means the yes/no field called heavy. A small model also puts the word into some field for text. And
     * for something new it fills in a no that nobody said.
     */
    val yesOrNo = Check { call, situation ->
        val tool = situation.tool(call)
        if (!tool.changes) return@Check Checked.Fine(call)
        val fields = tool.inputs.fields()
        val said = situation.said.words()
        fun isSaid(name: String) =
            (name.replace('_', ' ') + " " + fields[name]?.get("title")?.text().orEmpty()).words().any { word ->
                said.any { it.isLike(word) }
            }
        val yesNo = fields.filterValues { it["type"]?.text() == "boolean" }.keys
        val repairs = mutableListOf<String>()
        val values = call.values.toMutableMap()
        for ((name, value) in call.values) {
            if (name.startsWith("_")) continue
            val meant = value.text()?.words()?.takeIf {
                it.isNotEmpty()
            }?.let { words -> yesNo.singleOrNull { it.replace('_', ' ').words() == words } }
            if (meant != null && meant !in call.values && name !in tool.inputs.required() && !isSaid(name)) {
                values -= name
                values[meant] = JsonPrimitive(true)
                repairs += "$name: \"${value.text()}\" became a yes for $meant"
            }
            if (
                "_id" !in call.values && name in yesNo && value == JsonPrimitive(false) &&
                name !in tool.inputs.required() && !isSaid(name)
            ) {
                values -= name
                repairs += "$name: left out, because nobody said it"
            }
        }
        Checked.Fine(Call(call.tool, JsonObject(values)), repairs)
    }

    /**
     * A small model writes the same new value into a second field. In a change, only the fields that the person spoke of
     * keep it. When none or all of them were spoken of, nobody can tell, so the call stays.
     */
    val onlyOnce = Check { call, situation ->
        if ("_id" !in call.values) return@Check Checked.Fine(call)
        val fields = situation.tool(call).inputs.fields()
        val said = situation.said.words()
        val extra = call.values.filterKeys { !it.startsWith("_") }.entries
            .groupBy { (_, value) -> with(LeftOut) { value.texts() }.flatMap { it.words() }.toSet() }
            // A single short value, such as a yes or a 5, is often right twice.
            .filter { (words, same) ->
                same.size > 1 && words.any { word -> word.any { it.isLetter() } } && words.none {
                    it in setOf("true", "false")
                }
            }
            .values.flatMap { same ->
                val spoken = same.filter { (name, _) ->
                    (name.replace('_', ' ') + " " + fields[name]?.get("title")?.text().orEmpty()).words().any { word ->
                        said.any { it.isLike(word) }
                    }
                }
                if (spoken.isEmpty()) emptyList() else same - spoken.toSet()
            }.map { it.key }.toSet()
        Checked.Fine(
            Call(call.tool, JsonObject(call.values - extra)),
            extra.map { "$it: left out, because the value was meant for another field" },
        )
    }

    private val digits = Regex("""\d+(\.\d+)?""")

    /**
     * What was said once is no value of a second field: the name of the app that is spoken to, and a number that already
     * stands in a field for numbers. Only for fields that can stay empty and that the person didn't speak of.
     */
    val notAValue = Check { call, situation ->
        val tool = situation.tool(call)
        val fields = tool.inputs.fields()
        val required = (tool.inputs["required"] as? JsonArray).orEmpty().map { it.text() }
        val said = situation.said.words()
        val app = tool.appName.words()
        val namedOnce = tool.appName.isNotEmpty() && Regex.fromLiteral(tool.appName.lowercase()).findAll(
            situation.said.lowercase(),
        ).count() == 1
        val numbers =
            call.values.filter { (name, value) ->
                !name.startsWith("_") && fields[name]?.get("type")?.text() in setOf("integer", "number") &&
                    value.number() != null
            }
                .values.mapNotNull { it.number() }
        val extra = call.values.filter { (name, value) ->
            val given = value.text()
            if (name.startsWith("_") || name in required || given == null) return@filter false
            if (fields[name]?.get("type")?.text() != "string") return@filter false
            val spoken =
                (name.replace('_', ' ') + " " + fields[name]?.get("title")?.text().orEmpty()).words().any { word ->
                    said.any { it.isLike(word) }
                }
            val number = given.trim().toDoubleOrNull()
            !spoken && (
                namedOnce && given.words() == app ||
                    number != null && numbers.any {
                        Numbers.sameAmount(it, number)
                    } && digits.findAll(situation.said).count { it.value.toDouble() == number } <= 1
                )
        }.keys
        Checked.Fine(
            Call(call.tool, JsonObject(call.values - extra)),
            extra.map { "$it: left out, because it was said about something else" },
        )
    }

    /**
     * A day is one that the person's words can mean. A model may also give the words themselves, such as "yesterday",
     * and code turns them into the day. Words that [DateFinder] doesn't know, such as "at Easter", can't be checked, so
     * without any known day the value stays as it is.
     */
    val saidDay = Check { call, situation ->
        val fields = situation.tool(call).inputs.fields()
        val repairs = mutableListOf<String>()
        val values = call.values.toMutableMap()
        for ((name, value) in call.values) {
            if (fields[name]?.get("format")?.text() != "date") continue
            val given = value.text().orEmpty()
            val day = given.toDay() ?: situation.dates.meantBy(given, name)
                ?: return@Check Checked.Wrong(
                    "$name must be one day such as 2026-01-31. ${situation.dates.asFacts()}".trim(),
                )
            if (day.toString() != given) {
                values[name] = JsonPrimitive(day.toString())
                repairs += "$name: \"$given\" became $day"
            }
            val moved = situation.movedDays(call, name)
            if (moved.isNotEmpty()) {
                if (day in moved) continue
                return@Check Checked.Wrong(
                    "$name was ${situation.savedDay(call, name)}, so now it is ${moved.joinToString(" or ")}.",
                )
            }
            if (situation.dates.isEmpty() || situation.dates.any { said -> said.options.any { day in it } }) continue
            // For something new, a day that only another item has was copied from there, if the person named days now.
            val copied = situation.tool(call).changes && "_id" !in call.values && situation.saysDays()
            if (!copied && situation.shows(value)) continue
            return@Check Checked.Wrong("$name doesn't fit what was said. ${situation.dates.asFacts()}")
        }
        Checked.Fine(Call(call.tool, JsonObject(values)), repairs)
    }

    /**
     * "The tent is with Priya" doesn't say that it came back today. A small model knows the day and likes to fill it in. So
     * in a change, today is left out if no day was said and nothing else speaks of that field. If the day is the only
     * thing that would change, it stays, because then it is what the person told. English so far, like the numbers.
     */
    val unsaidToday = Check { call, situation ->
        val today = situation.today?.toString() ?: return@Check Checked.Fine(call)
        val fields = situation.tool(call).inputs.fields()
        val days =
            call.values.filter { (name, value) ->
                fields[name]?.get("format")?.text() == "date" && value.text() == today
            }.keys
        val others = call.values.filterKeys { !it.startsWith("_") && it !in days }
        if ("_id" !in call.values || days.isEmpty() || others.isEmpty()) return@Check Checked.Fine(call)
        if (situation.saysDays() || situation.said.isInAnotherScript()) return@Check Checked.Fine(call)
        // "Finished" as the new state speaks of the day on which something was finished, and so does a yes to "returned".
        val told = situation.said.words() + others.flatMap { (name, value) ->
            if (value == JsonPrimitive(true)) name.replace('_', ' ').words() else value.text().orEmpty().words()
        }
        val unsaid = days.filter { name ->
            val about =
                listOf(
                    name.replace('_', ' '),
                    fields[name]?.get("title")?.text().orEmpty(),
                    fields[name]?.get("description")?.text().orEmpty(),
                )
            about.flatMap { it.words() }.none { word -> told.any { it.isLike(word) } }
        }.toSet()
        Checked.Fine(
            Call(call.tool, JsonObject(call.values - unsaid)),
            unsaid.map { "$it: left out, because nobody said a day" },
        )
    }

    /** "I lent it to Marco" was saved with "I" as the person who has it. So that is no value while a name is missing. */
    val nobodyIsI = Check { call, situation ->
        val field =
            call.values.entries.find { (name, value) -> !name.startsWith("_") && value.text()?.trim() == "I" }?.key
        if (field == null || !situation.tool(call).changes) return@Check Checked.Fine(call)
        val used = with(LeftOut) {
            call.values.values.flatMap { it.texts() }
        }.flatMap { it.words() } + situation.tool(call).appName.words()
        val missing =
            LeftOut.names(situation.said).filter { name ->
                name.words().let { it.isNotEmpty() && it.none { word -> used.any { it.isLike(word) } } }
            }
        if (missing.isEmpty()) Checked.Fine(call)
        else Checked.Wrong("$field can't be \"I\". The person also said ${missing.distinct().joinToString()}.")
    }

    /** A number was said, or was shown before. Hours for minutes and the like are fine. */
    val saidNumber = Check { call, situation ->
        val fields = situation.tool(call).inputs.fields()
        val text = situation.words()
        // The number words are English so far. In another script nothing can be said about a number.
        if (text.isInAnotherScript()) return@Check Checked.Fine(call)
        val said by lazy { Numbers.inText(text) }
        for ((name, value) in call.values) {
            if (name.startsWith("_") || fields[name]?.get("type")?.text() !in setOf("integer", "number")) continue
            val number = value.number() ?: continue
            if (situation.shows(value) || said.any { Numbers.sameAmount(it, number) }) continue
            return@Check Checked.Wrong("Nobody said the number in $name. Leave it out, or ask if it is needed.")
        }
        Checked.Fine(call)
    }

    /** In the order in which they run. The names are for measurements, where each one can be left out. */
    val named: List<Pair<String, Check>> = listOf(
        "knownTool" to knownTool, "namedApp" to namedApp, "shape" to shape, "shownItem" to shownItem,
        "sameApp" to sameApp, "notTwice" to notTwice, "yesOrNo" to yesOrNo, "onlyNew" to onlyNew,
        "onlyOnce" to onlyOnce, "notAValue" to notAValue, "meantItem" to MeantItem,
        "saidDelete" to Evidence.saidDelete, "notOpposite" to Evidence.notOpposite,
        "reasonToAdd" to Evidence.reasonToAdd,
        "unsaidToday" to unsaidToday, "saidDay" to saidDay, "nobodyIsI" to nobodyIsI, "saidNumber" to saidNumber,
        "compared" to Compared,
    )
    val all: List<Check> = named.map { it.second }
}

/** Numbers in a sentence, in digits and in English words. */
internal object Numbers {
    private val small = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { (n, word) -> word to n.toDouble() }
    private val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        .withIndex().associate { (n, word) -> word to (n + 2) * 10.0 }
    private val other = mapOf(
        "a" to 1.0, "an" to 1.0, "once" to 1.0, "twice" to 2.0, "both" to 2.0, "couple" to 2.0, "pair" to 2.0,
        "dozen" to 12.0, "half" to 0.5, "quarter" to 0.25, "no" to 0.0, "none" to 0.0,
        "first" to 1.0, "second" to 2.0, "third" to 3.0, "fourth" to 4.0, "fifth" to 5.0,
    )
    private val scales = mapOf("hundred" to 100.0, "thousand" to 1000.0, "million" to 1_000_000.0)
    private val AFTERNOON = Regex("""\b(afternoon|evening|tonight|night)\b|\bp\.?m\b""", RegexOption.IGNORE_CASE)
    private val word = Regex("""\d+(?:[.,]\d+)*|\p{L}+""")

    fun inText(text: String): Set<Double> {
        val found = mutableSetOf<Double>()
        var sum: Double? = null
        var last = 0.0
        for (match in word.findAll(text.lowercase())) {
            val token = match.value
            digits(token)?.let { found += it }
            val amount = small[token] ?: tens[token] ?: other[token]
            val scale = scales[token]
            sum = when {
                scale != null -> (sum ?: digits(match.previousToken(text)) ?: 1.0) * scale
                token == "and" || token == "point" -> sum
                amount != null -> {
                    found += amount
                    // "twenty five" and "two hundred and five" belong together. "Two, three" doesn't.
                    // "One twenty" can be 120.
                    if (last in 1.0..9.0 && amount in tens.values) found += last * 100 + amount
                    if (sum != null && amount < last && (last in tens.values || last >= 100)) sum + amount else amount
                }
                else -> null
            }
            last = scale ?: amount ?: if (token == "and") last else 0.0
            sum?.let { found += it }
        }
        // "Five in the afternoon" is hour 17.
        if (AFTERNOON.containsMatchIn(text)) found += found.filter { it in 1.0..11.0 && it % 1.0 == 0.0 }.map {
            it + 12
        }
        // "One and a half" and "2 and a half".
        if ("half" in text.lowercase()) found += found.map { it + 0.5 }
        return found
    }

    private fun MatchResult.previousToken(text: String) = text.take(range.first).trim().substringAfterLast(' ')

    private fun digits(token: String): Double? = when {
        Regex("""\d{1,3}(,\d{3})+(\.\d+)?""").matches(token) -> token.replace(",", "").toDouble()
        else -> token.replace(',', '.').toDoubleOrNull()
    }

    /** Also when the tool wants minutes and the person said hours, or metres for kilometres. "Off" can be a minus. */
    fun sameAmount(said: Double, value: Double) = CONVERSIONS.any { abs(said * it - abs(value)) < 1e-6 }

    private val CONVERSIONS = listOf(1.0, 60.0, 1 / 60.0, 1000.0, 1 / 1000.0, 100.0, 1 / 100.0, 7.0, 24.0, 12.0)
}

/** A search with one made-up input and nothing else that finds something: its text goes into the title. */
private fun Call.inTitle(inputs: JsonObject): Call? {
    val fields = inputs.fields()
    val title = inputs.titleField()?.removeSuffix("-contains")?.let { "$it-contains" }
    val unknown = (values.keys - fields.keys).singleOrNull() ?: return null
    if (!tool.substringAfter('/').startsWith("find-") || title == null || title !in fields || title in values)
        return null
    val text = values[unknown]?.text()?.takeIf { it.isNotBlank() } ?: return null
    return Call(tool, JsonObject(values - unknown + (title to JsonPrimitive(text))))
}

private fun Situation.savedDay(call: Call, field: String): LocalDate? {
    val id = call.values["_id"] ?: return null
    return talk.filterIsInstance<Turn.Used>().flatMap {
        it.result?.objects().orEmpty()
    }.lastOrNull { it["_id"] == id }?.get(field)?.text()?.toDay()
}

/** "A week later" counts from the saved day and not from today. Empty if the person said nothing like it. */
private fun Situation.movedDays(call: Call, field: String): List<LocalDate> {
    val (steps, unit, way) = (moved.find(said) ?: movedBy.find(said))?.destructured ?: return emptyList()
    val saved = savedDay(call, field) ?: return emptyList()
    val count = Numbers.inText(steps).singleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toLong() ?: return emptyList()
    val step = when (unit.lowercase()) {
        "day" -> java.time.Period.ofDays(count.toInt())
        "week" -> java.time.Period.ofWeeks(count.toInt())
        else -> java.time.Period.ofMonths(count.toInt())
    }
    return when (way.lowercase()) {
        "later" -> listOf(saved.plus(step))
        "earlier" -> listOf(saved.minus(step))
        else -> listOf(saved.plus(step), saved.minus(step))
    }
}

private val moved = Regex("""\b(\d{1,3}|an?|\p{L}+) (day|week|month)s? (later|earlier)\b""", RegexOption.IGNORE_CASE)
private val movedBy = Regex("""\bby (\d{1,3}|an?|\p{L}+) (day|week|month)s?\b()""", RegexOption.IGNORE_CASE)

private fun List<SaidDate>.asFacts() = joinToString(" ") { it.asFact() }

/** The day behind the person's own words, when they can mean only one. A search has a first and a last day. */
private fun List<SaidDate>.meantBy(words: String, field: String): LocalDate? {
    val meant = firstOrNull { it.words.equals(words.trim(), ignoreCase = true) }?.options?.singleOrNull() ?: return null
    return when {
        field.endsWith("-from") -> meant.first
        field.endsWith("-to") -> meant.last
        // "Last night" began on the first of its two days. A whole week is no day.
        meant.last <= meant.first.plusDays(1) -> meant.first
        else -> null
    }
}

/** The names of the apps that are named in [said], by the same rules as in the search. */
private fun List<AgentTool>.namedIn(said: String): Set<String> =
    NamedApps.find(said, map { it.appName }.filter { it.isNotEmpty() }.distinct().associateWith(NamedApps::name))

private fun String.isInAnotherScript() =
    any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

private fun JsonObject.fields() = (this["properties"] as? JsonObject).orEmpty().mapValues { it.value as JsonObject }
private fun JsonObject.required() = (this["required"] as? JsonArray).orEmpty().mapNotNull { it.text() }.toSet()
private fun JsonElement.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonElement.number() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private fun String.toDay(): LocalDate? = try {
    LocalDate.parse(this)
} catch (_: DateTimeParseException) {
    null
}

private fun JsonElement.fittedTo(field: JsonObject): JsonElement? {
    val options = (field["enum"] as? JsonArray).orEmpty()
    val fitting: JsonElement? = when (field["type"]?.text()) {
        "string" -> takeIf { text() != null }
        "boolean" -> (this as? JsonPrimitive)?.let {
            it.booleanOrNull ?: it.content.lowercase().toBooleanStrictOrNull()
        }
            ?.let { JsonPrimitive(it) }
        "number", "integer" -> (this as? JsonPrimitive)?.content?.trim()?.let { text ->
            val whole =
                text.toLongOrNull() ?: text.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && abs(it) < 1e15 }?.toLong()
            when {
                whole != null -> JsonPrimitive(whole)
                field["type"]?.text() == "number" -> text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let {
                    JsonPrimitive(it)
                }
                else -> null
            }
        }
        "array" -> takeIf { it is JsonArray }
        "object" -> takeIf { it is JsonObject }
        else -> this
    }
    if (fitting == null || options.isEmpty() || fitting in options) return if (fitting == this) this else fitting
    return options.singleOrNull { it.text()?.equals(fitting.text()?.trim(), ignoreCase = true) == true }
}

private fun JsonObject.expected(): String {
    val options = (this["enum"] as? JsonArray).orEmpty().mapNotNull { it.text() }
    if (options.isNotEmpty()) return "one of ${options.joinToString()}"
    return when (this["type"]?.text()) {
        "integer" -> "a whole number"
        "number" -> "a number"
        "boolean" -> "true or false"
        "array" -> "a list"
        else -> "a text"
    }
}

/** The person wants the last change gone, or says yes to the question about that. English so far, like the numbers. */
private fun Situation.asksForUndo(): Boolean {
    val asked = talk.dropLastWhile { it !is Turn.Person }.dropLast(1).lastOrNull() as? Turn.Assistant
    return undoing.containsMatchIn(said) && !keeping.containsMatchIn(said) ||
        asked?.said?.endsWith(UNDO_QUESTION) == true && agreeing.containsMatchIn(said)
}

private const val UNDO_QUESTION = "Should I take back the last change?"
private const val IT = "(it|that|this|them|those|these|(the|my) (last|latest) (one|thing|change|entry|part))"
private val undoing = Regex(
    """\b(undo|undid|revert|reverse $IT|roll(ed)? (\w+ )?back|""" +
        """(take|took|taking) .{1,40} (back|out|off|away)|take back|""" +
        """(put|bring|change|get) .{1,40} back|""" +
        """(delete|remove|erase|scrap|cancel|scratch|drop|forget) $IT|never ?mind|""" +
        """(that|this|it)( was|'s| is) (wrong|a mistake|not right|not what I)|""" +
        """that wasn't (right|what I)|my mistake|by mistake|by accident|""" +
        """(didn't|did not) (mean|want|ask|say)|not what I (meant|said|wanted|asked)|shouldn't have)\b""",
    RegexOption.IGNORE_CASE,
)
private val keeping =
    Regex("""\b(don't|do not|never) (undo|revert|take|delete|remove|reverse|roll)\b""", RegexOption.IGNORE_CASE)
private val agreeing =
    Regex(
        """^\W*(yes|yeah|yep|yup|sure|ok|okay|right|correct|exactly|please|do it|do that|go ahead)\b(?!.*\b(no|not|don't)\b)""",
        RegexOption.IGNORE_CASE,
    )

/**
 * The model wants to change an item that it was shown, but calls it another kind of thing. After a search only the
 * change tool for that very item is offered. Never for a delete, because there the person is asked.
 */
private fun Situation.changeOfShown(call: Call): AgentTool? {
    val change = call.tool.substringBefore('/') + "/change-"
    val id = call.values["_id"] ?: return null
    val shown =
        talk.takeLastWhile {
            it !is Turn.Person
        }.filterIsInstance<Turn.Used>().any { used -> used.result?.items().orEmpty().any { it["_id"] == id } }
    return if (shown && call.tool.startsWith(change)) tools.singleOrNull { it.name.startsWith(change) } else null
}

/** What was said earlier. What the assistant said counts too, because the person may answer "yes, that one". */
private fun Situation.words() = talk.joinToString(" ") {
    when (it) {
        is Turn.Person -> it.said
        is Turn.Assistant -> it.said.unquoted()
        is Turn.Used -> ""
    }
}

private fun Situation.shows(value: JsonElement) = talk.filterIsInstance<Turn.Used>().any {
    value in it.result?.everything().orEmpty() || value in it.call.values.values
}

private fun JsonElement.everything(): Sequence<JsonElement> = sequence {
    yield(this@everything)
    when (val here = this@everything) {
        is JsonObject -> here.values.forEach { yieldAll(it.everything()) }
        is JsonArray -> here.forEach { yieldAll(it.everything()) }
        else -> Unit
    }
}

private fun JsonElement.objects() = everything().filterIsInstance<JsonObject>()
