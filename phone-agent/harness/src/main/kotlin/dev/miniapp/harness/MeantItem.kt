package dev.miniapp.harness

import dev.miniapp.core.visibleText
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Before one of several found items is changed or deleted: does it fit what the person said at least as well as the
 * others? If another fits better, the model has to look again. If several fit equally well, the person is asked.
 *
 * An item fits by the words, numbers and days that the person said and it holds. What the call would write doesn't
 * count, because "it was Arun, not Priya" isn't about the item that already says Arun.
 */
internal object MeantItem : Check {
    /**
     * With such a word the person says which one, in a way that this check doesn't understand. It has to point at an item:
     * "the longer walk" does, "I no longer need the walk" and "the walk from last week" don't.
     */
    private val picks: Regex = run {
        val sizes = "bigg|larg|small|tall|old|new|earli|long|short|high|low|cheap|fast|slow|near|" +
            "clos|heavi|light|young|strong|weak|bright|dark"
        val time = """(?! (?:night|week|month|year|weekend|spring|summer|autumn|fall|winter|time|\p{L}+day)\b)"""
        val most = "(?:$sizes)est|(?:last|latest)$time"
        val pointing = "$most|(?:first|next|previous|other|big|small|old|new|most|least|best|worst|(?:$sizes)er)$time"
        Regex(
            """\b(?:the|my|our|his|her|their|this|that) ($pointing)\b|\b($pointing) ones?\b|\b($most)\b|\bone (before)\b""",
            RegexOption.IGNORE_CASE,
        )
    }

    /** Words that say what to do and not to which item. */
    internal val commands = setOf(
        "delete", "remove", "erase", "scrap", "cancel", "throw", "take", "get", "rid", "change", "update", "correct",
        "fix", "rename",
        "move", "moved", "set", "make", "mark", "please", "thanks", "just", "actually", "now", "then", "again", "all",
        "entry", "item", "record", "thing",
        "would", "could", "want", "need", "like", "there", "them", "those", "these", "every", "everything", "drop",
        "forget", "trash", "what", "which", "when", "where", "about", "anymore", "more", "also",
    )
    /** It means what was talked about just before. */
    private val back = Regex("""\b(it|that|this|them|those|these|again)\b""", RegexOption.IGNORE_CASE)
    private val yes =
        Regex(
            """^\W*(yes|yeah|yep|yup|sure|ok|okay|right|correct|exactly|please do|do it|go ahead|that one|that's (it|right|the one))\b""",
            RegexOption.IGNORE_CASE,
        )
    private val no = Regex("""\b(no|not|don't|but|other|instead|wait)\b""", RegexOption.IGNORE_CASE)

    private val target =
        Regex(
            """\b(?:mov|chang|switch|set|renam|swap|updat|correct)\p{L}*\b[^.!?;]{0,60}?\b(?:in)?to (?:the |an? |my )?(\p{L}+)""",
            RegexOption.IGNORE_CASE,
        )

    override fun check(call: Call, situation: Situation): Checked {
        val id = call.values["_id"] ?: return Checked.Fine(call)
        // Only the platform's own lists say what else could be meant. An app's own tool can hide an item anywhere.
        val looked = situation.talk.filterIsInstance<Turn.Used>().lastOrNull { used ->
            used.result?.items().orEmpty().any { it["_id"] == id }
        }
            ?: return Checked.Wrong("That item hasn't been looked up. Use a find tool first.")
        val shown = looked.result?.items().orEmpty()
        val item = shown.first { it["_id"] == id }
        if (situation.agreedTo(call, item)) return Checked.Fine(call)
        // "All walks except the lake one" names the one that has to stay. The assistant doesn't work that out, so it asks.
        if (excepting.containsMatchIn(situation.said)) return Checked.Ask(doubt(call.tool, item), call.asked())
        val doubtful =
            (looked.result?.get("note") as? JsonPrimitive)?.content?.startsWith(GatewayTools.MAYBE_NOT) == true
        if (doubtful && !situation.named(item, call)) return Checked.Wrong(
            "That isn't what the person named. If it isn't saved, say so.",
        )
        // The parcel wasn't found, but the neighbour it was for was. Deleting the neighbour is hardly what was meant.
        fun isSaid(kind: String) =
            kind.replace('_', ' ').words().any { word -> situation.said.words().any { it.isLike(word) } }
        val otherKind = call.tool.isDelete() && !(isSaid(call.tool.kind()) && !isSaid(looked.call.tool.kind())) &&
            looked.call.tool.kind() != call.tool.kind() && looked.call.tool.substringAfter('/').startsWith("find-")
        if (otherKind) return Checked.Ask(doubt(call.tool, item), call.asked())

        val written = call.values.filterKeys { !it.startsWith("_") }
        val about = situation.about(call)
        // The name of the app and the kind of item fit everything. They count only if nothing else was said.
        val fits = listOf(about, emptySet()).firstNotNullOfOrNull { without ->
            shown.associateWith { situation.score(it, written, without) }.takeIf { all -> all.values.any { it > 0 } }
        }
        val before = situation.talk.take(situation.talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0))
        val known = back.containsMatchIn(situation.said) &&
            before.any { turn -> turn is Turn.Used && turn.result?.items().orEmpty().any { it["_id"] == id } }
        val picked = situation.picksOne(shown)
        if (shown.size < 2) {
            // It is the only one, but "the Oslo walk" isn't the one in Porto.
            val somethingElse = fits == null && !known && !picked &&
                if (call.tool.isDelete()) situation.saysWhich(about) else situation.namesAnother(call, about)
            return if (somethingElse) Checked.Ask(doubt(call.tool, item), call.asked()) else Checked.Fine(call)
        }
        situation.byDay(shown, call)?.let { meant ->
            return if (meant.size > 1) Checked.Ask("Which one do you mean: ${meant.take(4).describe()}?")
            else if (meant.single() == item) Checked.Fine(call)
            else Checked.Wrong(
                "Another item fits better what the person said. Compare the items again.",
                meant.single()["_id"],
            )
        }
        if (fits == null) {
            // Nothing that was said is in any of them. Then a small model takes the first one. It is fine if they talked
            // about this item before, or if the person picks one in a way that code doesn't understand.
            return if (known || picked) Checked.Fine(call)
            else Checked.Ask("I'm not sure that is saved. Do you mean one of these: ${shown.take(4).describe()}?")
        }
        val best = fits.values.max()
        val equal = situation.narrowed(fits.filterValues { it == best }.keys, call)
        if (item !in equal) {
            return if (equal.size == 1 || picked) Checked.Wrong(
                "Another item fits better what the person said. Compare the items again.",
                equal.singleOrNull()?.get("_id"),
            )
            else Checked.Ask("Which one do you mean: ${equal.take(4).describe()}?")
        }
        return if (equal.size == 1 || picked) Checked.Fine(call) else Checked.Ask(
            "Which one do you mean: ${equal.take(4).describe()}?",
        )
    }

    /**
     * Items that fit equally well. "Ida's party" is the one that is called Ida, and not the one where she is a guest.
     * And "last night" is the latest of two nights, because some apps count the evening and others the morning.
     */
    private fun Situation.narrowed(equal: Set<JsonObject>, call: Call): Set<JsonObject> {
        if (equal.size < 2) return equal
        val field = titleOf(call)
        val words = said.words()
        val called = equal.filter { item ->
            val title = (item[field] as? JsonPrimitive)?.content?.words().orEmpty()
            title.isNotEmpty() && title.all { part -> words.any { it.isLike(part) } }
        }.ifEmpty { equal }
        val night =
            dates.find { it.words.equals("last night", ignoreCase = true) && it.words in said } ?: return called.toSet()
        fun JsonObject.night() =
            values.filterIsInstance<JsonPrimitive>().filter { it.isString }.mapNotNull { it.content.toDay() }
                .filter { day -> night.options.any { day in it } }.maxOrNull()
        val latest = called.mapNotNull { it.night() }.maxOrNull() ?: return called.toSet()
        return called.filter { it.night() == latest }.toSet()
    }

    /** A delete tool takes only the id, so the title comes from the other tools for this kind of item. */
    private fun Situation.titleOf(call: Call): String? {
        val app = call.tool.substringBefore('/')
        return tools.filter { it.name.substringBefore('/') == app && it.name.kind() == call.tool.kind() }
            .firstNotNullOfOrNull { it.inputs.titleField() }?.removeSuffix("-contains")
    }

    /** A yes to this lets the call run, so it has to say when that deletes something. */
    private val excepting =
        Regex("""\b(except|apart from|other than|all but|every\p{L}* but|but not)\b""", RegexOption.IGNORE_CASE)

    internal fun doubt(tool: String, item: JsonObject) = "I couldn't find exactly that. " +
        if (tool.isDelete()) "Should I delete ${item.inShort()}?" else "Do you mean ${item.inShort()}?"

    private fun Call.asked() = Asked(tool, values.getValue("_id"))

    /** A word that days can decide, and what it is about: "the oldest one", "my last walk", "our most recent dinner". */
    private val byAge = Regex(
        "\\b(?:(oldest|earliest|newest|latest|(?:most|least) recent)|(?:the|my|our|his|her|their) (?:very )?(last|first|next))\\b(?:\\W+(\\p{L}+))?(?:\\W+(\\p{L}+))?",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The items that "the oldest" or "my last walk" can mean, worked out from their days and not by the model. Null if
     * the person said nothing like it. More than one if the days don't decide.
     */
    internal fun Situation.byDay(items: List<JsonObject>, call: Call): List<JsonObject>? {
        val match = byAge.find(said) ?: return null
        val word = match.groupValues.drop(1).take(2).first { it.isNotEmpty() }.lowercase()
        val held =
            items.flatMap { item ->
                item.filterKeys {
                    !it.startsWith("_")
                }.values
            }.flatMap { it.leaves() }.flatMap { it.content.words() }.toSet()
        if (word in held) return null
        val about = about(call)
        // "The last bit of it" and "the first of June" don't pick an item. "The last walk" and "the last one" do.
        val nouns = match.groupValues.drop(3).filter { it.isNotEmpty() }.map { it.lowercase() }
        val picksItem = nouns.isEmpty() || nouns.first() == "one" || nouns.first() != "of" && nouns.any { noun ->
            (about + held).any { it.isLike(noun) }
        }
        if (!picksItem) return null

        val fits = items.associateWith { score(it, call.written(), about + word) }
        val best = fits.values.maxOrNull() ?: return null
        val those = items.filter { fits[it] == best }
        val days =
            those.flatMap { item -> item.filterValues { (it as? JsonPrimitive)?.content?.toDay() != null }.keys }
                .distinct()
        // "My last walk in Porto" is none of these when no walk was in Porto. Then the person has to say which.
        val place =
            placed.find(said.drop((match.groups[1] ?: match.groups[2]!!).range.last + 1))?.groupValues?.get(1).orEmpty()
        val given = call.written().values.flatMap {
            it.leaves()
        }.flatMap { it.content.words() } + dates.flatMap { it.words.words() }
        val strange = (LeftOut.names(said) + place).flatMap { it.words() }
            .any {
                it !in commands && it != word && (about + held + given + formWords(call)).none { own -> own.isLike(it) }
            }
        if (strange) return items
        val winners = days.mapNotNull { name ->
            val dated =
                those.mapNotNull { item -> (item[name] as? JsonPrimitive)?.content?.toDay()?.let { item to it } }
            val now = today
            val past = dated.filter { now == null || it.second <= now }
            val chosen = when (word) {
                "oldest", "earliest", "first", "least recent" -> dated.minOfOrNull { it.second }
                "next" -> dated.filter { now == null || it.second >= now }.minOfOrNull { it.second }
                "newest" -> dated.maxOfOrNull { it.second }
                else -> past.ifEmpty { dated }.maxOfOrNull { it.second }
            }
            dated.filter { it.second == chosen }.map { it.first }.ifEmpty { null }
        }
        return winners.distinct().singleOrNull() ?: those
    }

    private val placed =
        Regex(
            """^[^.!?;]{0,30}?\b(?:in|at|with|from|for|by|near|on) (?:the |my |our |a |an )?(\p{L}+)""",
            RegexOption.IGNORE_CASE,
        )

    private fun Situation.formWords(call: Call) = (
        tools.find {
            it.name == call.tool
        }?.inputs?.get("properties") as? JsonObject
        ).orEmpty().keys.flatMap { it.replace('_', ' ').words() }

    private fun Call.written() = values.filterKeys { !it.startsWith("_") }

    /** What code makes of the item that the model named in the person's words. */
    internal sealed interface Choice {
        /** One is meant, or several fit equally well and the person has to say which. */
        data class Of(val items: List<JsonObject>) : Choice
        /** Something fits, but the person named more than it holds: a red kayak, and there is a red canoe. */
        data class Doubtful(val item: JsonObject) : Choice
        /** They pick one in a way that code doesn't understand, such as "the longer one". */
        data object Unclear : Choice
        data object Nothing : Choice
    }

    /**
     * Finds the item that a [call] is about among all [items] of its kind. What the person said decides, by the same
     * rules as in [check]. What the model wrote into [which] only decides between items that fit equally well.
     */
    internal fun choose(call: Call, which: String, items: List<JsonObject>, situation: Situation): Choice {
        situation.justSpokenOf(call, items)?.let { return Choice.Of(listOf(it)) }
        val choice = chooseOne(call, which, items, situation)
        // The only swim is from Friday. "Delete the swim from Monday" gets a question.
        val item = (choice as? Choice.Of)?.items?.singleOrNull() ?: return choice
        return if (call.tool.isDelete() && situation.contradicts(item, call)) Choice.Doubtful(item) else choice
    }

    /** "Delete it" and "make that three" are about the one item of the sentence before, if they name nothing else. */
    private fun Situation.justSpokenOf(call: Call, items: List<JsonObject>): JsonObject? {
        if (!pointing.containsMatchIn(said)) return null
        val given = call.written().values.flatMap {
            it.leaves()
        }.flatMap { it.content.words() } + dates.flatMap { it.words.words() } + about(call) + formWords(call)
        if ((said.words() - commands - setOf("one", "this", "that")).any { word ->
                !word[0].isDigit() && Numbers.inText(word).isEmpty() && given.none { it.isLike(word) }
            }
        ) return null
        val before =
            talk.take(talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0)).takeLastWhile { it !is Turn.Person }
        val last = before.filterIsInstance<Turn.Used>().lastOrNull {
            it.result?.items().orEmpty().isNotEmpty()
        }?.result?.items()?.singleOrNull() ?: return null
        return items.find { it["_id"] == last["_id"] }?.takeUnless { contradicts(it, call) }
    }

    /** "That 12 km walk" and "that walk from Monday" aren't the 5 km walk from Friday, even if it was the last one. */
    private fun Situation.contradicts(item: JsonObject, call: Call): Boolean {
        val written = call.written().values.flatMap { it.leaves() }
        val held = item.filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }
        fun List<JsonPrimitive>.days() =
            mapNotNull { value -> runCatching { LocalDate.parse(value.content.take(10)) }.getOrNull() }
        val spoken = dates.filter { it.words in said }
        // An item without any day can't be from another one.
        val otherDay = held.days().isNotEmpty() && spoken.any { day ->
            (written + held).days().none { known -> day.options.any { known in it } }
        }
        // "Two more" is counted from the old number, so it is in neither of them.
        if (otherDay || !call.tool.isDelete() && relative.containsMatchIn(said)) return otherDay
        val rest = spoken.fold(said) { left, day -> left.replace(day.words, " ") }
        val amounts = (written + held).flatMap { value -> Numbers.inText(value.content) }
        return rest.words().filter {
            (it[0].isDigit() || it in counting) && it !in about(call)
        }.flatMap { Numbers.inText(it) }.any { number -> amounts.none { Numbers.sameAmount(number, it) } }
    }

    /** Not "first", "both" or "a", which are said about many things. */
    private val counting =
        setOf(
            "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "fifteen", "twenty", "thirty", "forty", "fifty",
        )
    private val relative =
        Regex("""\b(more|less|fewer|another|extra|double|twice|half|add|by)\b""", RegexOption.IGNORE_CASE)

    private val pointing = Regex("""\b(it|that|this)\b""", RegexOption.IGNORE_CASE)

    internal fun title(item: JsonObject, call: Call, situation: Situation) =
        (item[situation.titleOf(call)] as? JsonPrimitive)?.content.orEmpty()

    private fun chooseOne(call: Call, which: String, items: List<JsonObject>, situation: Situation): Choice {
        situation.byDay(items, call)?.let { meant ->
            val only = items.singleOrNull() ?: return Choice.Of(meant)
            return if (situation.isNamed(only, emptySet(), call.written(), call)) Choice.Of(meant) else Choice.Doubtful(
                only,
            )
        }
        if (items.size > 1 && situation.picksOne(items)) return Choice.Unclear
        val about = situation.about(call)
        val written = call.written()
        val fits = listOf(about, emptySet()).firstNotNullOfOrNull { without ->
            items.associateWith { situation.score(it, written, without) }.takeIf { all -> all.values.any { it > 0 } }
        } ?: return Choice.Nothing
        val best = fits.values.max()
        var equal = situation.narrowed(fits.filterValues { it == best }.keys, call)
        // One broom is back already, so "the broom is back" is about the other one. "The walk was 5 km" may only repeat it.
        fun undone(item: JsonObject) = written.isEmpty() || written.any { (name, value) -> item[name] != value }
        val isNews = Checks.changing.containsMatchIn(situation.said) || with(situation) {
            targets()
        }.isNotEmpty() || written.values.any { (it as? JsonPrimitive)?.booleanOrNull != null }
        if (equal.size > 1 && isNews) equal = equal.filter(::undone).toSet().ifEmpty { equal }
        val words = which.words().intersect(situation.said.words())
        if (equal.size > 1 && words.isNotEmpty()) {
            val named = situation.copy(said = words.joinToString(" "))
            val closer = equal.associateWith { named.fit(it, written, about, emptyList()) }
            equal = equal.filter { closer[it] == closer.values.max() }.toSet()
        }
        val item = equal.singleOrNull() ?: return Choice.Of(equal.toList())
        return if (situation.isNamed(item, words, written, call)) Choice.Of(listOf(item)) else Choice.Doubtful(item)
    }

    /**
     * All of its title was said, or it holds more than half of the words that name it. Those are the ones that the model
     * gave, and the names and things in the sentence itself, because a model can leave out the word that doesn't fit.
     */
    private fun Situation.isNamed(
        item: JsonObject,
        which: Set<String>,
        written: Map<String, JsonElement>,
        call: Call,
    ): Boolean {
        val title = (item[titleOf(call)] as? JsonPrimitive)?.content?.words().orEmpty()
        val spoken = said.words()
        if (title.isNotEmpty() && title.all { part -> spoken.any { it.isLike(part) } }) return true
        val held = item.filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }.flatMap { it.content.words() }
        val given = written.values.flatMap { it.leaves() }.flatMap { it.content.words() } + dates.flatMap {
            it.words.words()
        }
        val about = about(call)
        val things = LeftOut.names(said).flatMap { it.words() } + thing.findAll(said).flatMap {
            it.groupValues[1].words()
        }
        // "My monthly travel budget" and "the pun with the topic cheese": words for the form itself don't tell which one.
        val form = formWords(call) + item.keys.filter { !it.startsWith("_") }.flatMap { it.replace('_', ' ').words() }
        val telling = (which + things).filter { word ->
            word !in commands && (about + given + form).none {
                it.isLike(word)
            } && form.none { it.length > 3 && word.removePrefix(it) in endings }
        }.toSet()
        return if (telling.isEmpty()) fit(item, written, about) > 0 || byAge.containsMatchIn(said)
        else telling.count { word -> held.any { it.isLike(word) } } * 2 > telling.size
    }

    /** "Monthly" is "month". But a placemat is no place. */
    private val endings = setOf("s", "es", "ly", "ed", "ing")

    private val thing = Regex("""\b(?:the|my|our|his|her|their) (\p{L}+)""", RegexOption.IGNORE_CASE)

    internal fun question(items: List<JsonObject>) = "Which one do you mean: ${items.take(4).describe()}?"

    internal fun saysYes(said: String) = yes.containsMatchIn(said) && !no.containsMatchIn(said)

    /** The person says yes to the question whether this item is meant, and names nothing else beside it. */
    private fun Situation.agreedTo(call: Call, item: JsonObject): Boolean {
        val asked = talk.take(talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0)).lastOrNull() as? Turn.Assistant
        if (asked?.about?.copy(field = null) != call.asked()) return false
        if (!yes.containsMatchIn(said) || no.containsMatchIn(said)) return false
        val held = item.filterKeys {
            !it.startsWith("_")
        }.values.flatMap { it.leaves() }.flatMap { it.content.words() } + about(call)
        return (said.replace(yes, " ").words() - commands).all { word -> held.any { it.isLike(word) } }
    }

    /** "The oldest" picks one. "The old town walk" doesn't when the words "old town" are in the items themselves. */
    private fun Situation.picksOne(items: List<JsonObject>): Boolean {
        val held = items.flatMap { item -> item.filterKeys { !it.startsWith("_") }.values }.flatMap { it.leaves() }
            .flatMap { value -> WORD.findAll(value.content.lowercase()).map { it.value } }.toSet()
        return picks.findAll(said).any { match ->
            match.groupValues.drop(1).first { it.isNotEmpty() }.lowercase() !in held
        }
    }

    /** Whether the sentence has any word, number or day that tells one item from another. */
    fun saysWhich(situation: Situation) = !picks.containsMatchIn(situation.said) &&
        situation.saysWhich(situation.tools.flatMap { (it.appName + " " + it.name.kind()).words() }.toSet())

    private fun Situation.saysWhich(about: Set<String>) =
        (said.words() - commands).any { word -> about.none { it.startsWith(word) || word.startsWith(it) } } ||
            saysDays()

    /** At least two words that are neither about the change itself nor in its form. "It was 6 in the end" has only one. */
    private fun Situation.namesAnother(call: Call, about: Set<String>): Boolean {
        val form = formWords(call)
        val given = call.written().values.flatMap {
            it.leaves()
        }.flatMap { it.content.words() } + dates.flatMap { it.words.words() }
        return (said.words() - commands).count { word ->
            !word[0].isDigit() && (about + form + given).none { it.isLike(word) || word.startsWith(it) }
        } >= 2
    }

    private fun Situation.about(call: Call) =
        (tools.find { it.name == call.tool }?.appName.orEmpty() + " " + call.tool.kind().replace('_', ' ')).words()

    /** What was said now comes first. A day from earlier in the conversation only decides between items that are equal. */
    private fun Situation.score(item: JsonObject, written: Map<String, JsonElement>, without: Set<String>): Int {
        val (now, earlier) = dates.partition { it.words in said }
        return fit(item, written, without, now) * 100 + minOf(copy(said = "").fit(item, written, without, earlier), 99)
    }

    /** At least half of its title was said, or two other things about it. */
    private fun Situation.named(item: JsonObject, call: Call): Boolean {
        val field = titleOf(call)
        val title = (item[field] as? JsonPrimitive)?.content?.words().orEmpty()
        val words = said.words()
        return title.isNotEmpty() && title.count { part ->
            words.any {
                it.isLike(part)
            }
        } * 2 >= title.size || fit(item, emptyMap()) >= 2
    }

    /**
     * How many of the words, numbers and days that were said the item holds. Each counts once, so that an item with a
     * long text can't win by repeating them.
     */
    internal fun Situation.fit(
        item: JsonObject,
        written: Map<String, JsonElement>,
        without: Set<String> = emptySet(),
        days: List<SaidDate> = dates,
    ): Int {
        // "Moved to the bedroom" says where it is now, and not which one.
        val targets = targets()
        val words =
            said.words().filterNot { word ->
                word in targets || word in commands || without.any { it.startsWith(word) || word.startsWith(it) }
            }
        val numbers = Numbers.inText(said.replace(uncounted, " "))
        val held = mutableSetOf<Any>()
        item.filterKeys {
            !it.startsWith("_")
        }.filter { (name, value) -> written[name] == null || written[name] != value }.values
            .flatMap { it.leaves() }.forEach { value ->
                val number = value.takeIf { !it.isString }?.doubleOrNull
                val day = value.takeIf { it.isString }?.content?.toDay()
                when {
                    number != null -> if (number in numbers) held += number
                    day != null -> days.filter { date -> date.options.any { day in it } }.forEach { held += it.words }
                    value.isString -> value.content.words().let { own ->
                        held.addAll(words.filter { word -> own.any { it.isLike(word) } })
                    }
                }
            }
        return held.size
    }

    /** "A tent" and "the first one" don't name an item with the number 1. */
    private val uncounted =
        Regex(
            """\b(an?|no|none|first|second|third|fourth|fifth|once|both|(?<!ty[ -])one(?! (hundred|thousand|million)))\b""",
            RegexOption.IGNORE_CASE,
        )

    /** Where something goes, in "moved to the bedroom". */
    internal fun Situation.targets(): Set<String> = target.findAll(said).map { it.groupValues[1].lowercase() }.toSet()

    /** The name of an app can have a hyphen too. */
    private fun String.kind() = substringAfter('/').substringAfter('-', "")
    private fun String.isDelete() = substringAfter('/').startsWith("delete-")

    /** Only what tells them apart: "Lena, Porto or Lena, Oslo". */
    private fun Collection<JsonObject>.describe(): String {
        val fields = flatMap { it.keys }.distinct().filter { !it.startsWith("_") }
        val different = fields.filter { name -> map { it[name] }.distinct().size > 1 }
        val name = fields.firstOrNull { field -> all { (it[field] as? JsonPrimitive)?.isString == true } }
        val shown = (listOfNotNull(name) + different).distinct().take(3)
        val texts = map { item -> shown.mapNotNull { item[it] }.flatMap { it.leaves() }.quoted() }
        return texts.dropLast(1).joinToString("; ") + " or " + texts.last()
    }
}

/** The first field for free text, which is the title of an item. */
internal fun JsonObject.titleField(): String? =
    (this["properties"] as? JsonObject).orEmpty().entries.firstOrNull { (name, field) ->
        field is JsonObject && !name.startsWith("_") && "enum" !in field && "format" !in field &&
            (field["type"] as? JsonPrimitive)?.content == "string"
    }?.key

/** The found or saved items in a result. */
internal fun JsonObject.items(): List<JsonObject> = values.filterIsInstance<JsonArray>().flatten()
    .filterIsInstance<JsonObject>().filter { "_id" in it }

/**
 * Numbers, and words of three letters or more, without the most common ones, which fit everything. Chinese, Japanese and
 * Thai are written without spaces, so there every two letters in a row are a word.
 */
internal fun String.words(): Set<String> = WORD.findAll(lowercase()).flatMap { match ->
    val word = match.value
    when {
        UNSPACED.containsMatchIn(word) -> word.windowed(2, partialWindows = word.length == 1)
        word.length > 2 || word[0].isDigit() || word[0] > '\u024F' && word.length == 2 -> listOf(word)
        else -> emptyList()
    }
}.filter { it !in COMMON }.toSet()

private val UNSPACED = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsThai}]""")
private val WORD = Regex("""[\p{L}\p{M}]+|\d+""")
private val COMMON =
    setOf(
        "the", "and", "for", "with", "from", "that", "this", "was", "were", "are", "not",
        "has", "had", "have", "you", "can", "one", "its", "but", "out", "off",
    )

/**
 * The items that hold most of the words that a search looked for, in any field. Without a word to go by there are none:
 * a day or a choice such as "red" alone fits too much.
 */
internal fun List<JsonObject>.closeTo(asked: JsonObject, inputs: JsonObject): List<JsonObject> {
    val fields = inputs["properties"] as? JsonObject ?: return emptyList()
    val words = asked.filterKeys { name ->
        val field = (fields[name] as? JsonObject).takeUnless { name.startsWith("_") }
        field != null && "enum" !in field && "format" !in field
    }.values.filterIsInstance<JsonPrimitive>().filter { it.isString }.flatMap { it.content.words() }.toSet()
    if (words.isEmpty()) return emptyList()
    // The same title is enough. Otherwise a long new value hides the item that it belongs to.
    val title = inputs.titleField()?.removeSuffix("-contains")
    val titled = ((asked["$title-contains"] ?: asked[title]) as? JsonPrimitive)?.content?.words().orEmpty()
    return map { item ->
        val held =
            item.filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }.flatMap { it.content.words() }
                .toSet()
        val own = (item[title] as? JsonPrimitive)?.content?.words().orEmpty()
        val same = titled.isNotEmpty() && titled.all { word -> own.any { it.isLike(word) } }
        Triple(item, words.count { word -> held.any { it.isLike(word) } }, same)
    }.filter { (_, hits, same) -> same || hits * 3 >= words.size * 2 }.sortedByDescending {
        it.second
    }.take(5).map { it.first }
}

/**
 * The items that fit best what the person said themselves, whatever the model searched for. A word from [about], the name
 * of the app and of the kind of item, doesn't count: in a list of socks "socks" fits everything.
 */
internal fun Situation.closest(items: List<JsonObject>, about: String): List<JsonObject> {
    val fits = with(MeantItem) { items.map { it to fit(it, emptyMap(), about.words()) } }
    val best = fits.maxOfOrNull { it.second } ?: 0
    return if (best == 0) emptyList() else fits.filter { it.second == best }.take(5).map { it.first }
}

/** An item in a few words of its own: its first two texts or numbers. */
internal fun JsonObject.inShort(): String =
    filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }.take(2).quoted()

/** Saved text can say anything, so in a sentence of the assistant it is always short, on one line and in quotes. */
private fun List<JsonPrimitive>.quoted() = joinToString(", ", "\u201C", "\u201D") {
    visibleText(it.content.replace(Regex("""[\s\u201C\u201D]+"""), " ").trim()).take(60)
}

/** Without what [quoted] put in: nobody said those numbers and days. */
internal fun String.unquoted() = replace(Regex("\u201C[^\u201D]*\u201D"), " ")

/** The same word, also with an s at the end, or one letter apart in a long one, because speech and typing go wrong. */
internal fun String.isLike(other: String): Boolean {
    if (this == other) return true
    if (minOf(length, other.length) > 2 && !first().isDigit() && removeSuffix("s") == other.removeSuffix("s"))
        return true
    if (minOf(length, other.length) < 5 || kotlin.math.abs(length - other.length) > 1) return false
    val start = commonPrefixWith(other).length
    val end = minOf(commonSuffixWith(other).length, minOf(length, other.length) - start)
    return maxOf(length, other.length) - start - end <= 1
}

private fun JsonElement.leaves(): List<JsonPrimitive> = when (this) {
    is JsonPrimitive -> listOf(this)
    is JsonArray -> flatMap { it.leaves() }
    is JsonObject -> values.flatMap { it.leaves() }
}

private fun String.toDay(): LocalDate? = try {
    LocalDate.parse(take(10))
} catch (_: DateTimeParseException) {
    null
}
