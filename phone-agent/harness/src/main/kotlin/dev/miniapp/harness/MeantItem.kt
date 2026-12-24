package dev.miniapp.harness

import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Before one of several found items is changed or deleted: does it fit what the person said at least as well as the
 * others? If another fits better, the model has to look again. If several fit equally well, the person is asked.
 *
 * An item fits by the words, numbers and days that the person said and it holds. What the call would write doesn't
 * count, because "it was Arun, not Priya" isn't about the item that already says Arun.
 */
internal object MeantItem : Check {
    /** With such a word the person says which one, in a way that this check doesn't understand. */
    private val picks = Regex("""\b(last|latest|first|next|previous|before|other|big|small|old|new|\p{L}{2,}(est|er) one|\p{L}{3,}est)\b""", RegexOption.IGNORE_CASE)

    private val target = Regex("""\b(?:mov|chang|switch|set|renam|swap|updat|correct)\p{L}*\b[^.!?;]{0,60}?\b(?:in)?to (?:the |an? |my )?(\p{L}+)""", RegexOption.IGNORE_CASE)

    override fun check(call: Call, situation: Situation): Checked {
        val id = call.values["_id"] ?: return Checked.Fine(call)
        val result = situation.talk.filterIsInstance<Turn.Used>().lastOrNull { used -> used.result?.items().orEmpty().any { it["_id"] == id } }?.result
        val shown = result?.items().orEmpty()
        val doubtful = (result?.get("note") as? JsonPrimitive)?.content?.startsWith(GatewayTools.MAYBE_NOT) == true
        if (doubtful && !situation.named(shown.first { it["_id"] == id }, call))
            return Checked.Wrong("That isn't what the person named. If it isn't saved, say so.")
        val looked = situation.talk.filterIsInstance<Turn.Used>().last { used -> used.result?.items().orEmpty().any { it["_id"] == id } }
        // The parcel wasn't found, but the neighbour it was for was. Deleting the neighbour is hardly what was meant.
        val otherKind = call.tool.isDelete() && looked.call.tool.kind() != call.tool.kind() && looked.call.tool.substringAfter('/').startsWith("find-")
        if (otherKind) return Checked.Ask("I couldn't find exactly that. Do you mean ${shown.first { it["_id"] == id }.inShort()}?")
        if (shown.size < 2) return Checked.Fine(call)
        val written = call.values.filterKeys { !it.startsWith("_") }
        val fits = shown.associateWith { situation.fit(it, written) }
        val mine = fits.entries.first { it.key["_id"] == id }.value
        val best = fits.values.max()
        if (best == 0) {
            // Nothing that was said is in any of them. Then a small model takes the first one. It is fine if they talked
            // about this item before, or if the person picks one in a way that code doesn't understand.
            val before = situation.talk.take(situation.talk.indexOfLast { it is Turn.Person }.coerceAtLeast(0))
            val known = before.any { turn -> turn is Turn.Used && turn.result?.items().orEmpty().any { it["_id"] == id } }
            return if (known || picks.containsMatchIn(situation.said)) Checked.Fine(call)
            else Checked.Ask("I'm not sure that is saved. Do you mean one of these: ${shown.take(4).describe()}?")
        }
        val equal = fits.filterValues { it == best }.keys
        if (mine < best) {
            return if (equal.size == 1 || picks.containsMatchIn(situation.said))
                Checked.Wrong("Another item fits better what the person said. Compare the items again.")
            else Checked.Ask("Which one do you mean: ${equal.take(4).describe()}?")
        }
        if (equal.size == 1 || picks.containsMatchIn(situation.said)) return Checked.Fine(call)
        return Checked.Ask("Which one do you mean: ${equal.take(4).describe()}?")
    }

    /** At least half of its title was said, or two other things about it. */
    private fun Situation.named(item: JsonObject, call: Call): Boolean {
        // A delete tool takes only the id, so the title comes from the other tools for this kind of item.
        val kind = call.tool.substringAfter('-')
        val app = call.tool.substringBefore('/')
        val field = tools.filter { it.name.substringBefore('/') == app && it.name.substringAfter('-') == kind }
            .firstNotNullOfOrNull { it.inputs.titleField() }?.removeSuffix("-contains")
        val title = (item[field] as? JsonPrimitive)?.content?.words().orEmpty()
        val words = said.words()
        return title.isNotEmpty() && title.count { part -> words.any { it.isLike(part) } } * 2 >= title.size || fit(item, emptyMap()) >= 2
    }

    internal fun Situation.fit(item: JsonObject, written: Map<String, JsonElement>, without: Set<String> = emptySet()): Int {
        // "Moved to the bedroom" says where it is now, and not which one.
        val targets = targets()
        val words = said.words().filterNot { word -> word in targets || without.any { it.startsWith(word) || word.startsWith(it) } }
        val numbers = Numbers.inText(said)
        return item.filterKeys { !it.startsWith("_") }.filter { (name, value) -> written[name] == null || written[name] != value }.values
            .flatMap { it.leaves() }.sumOf { value ->
                val number = value.takeIf { !it.isString }?.doubleOrNull
                val day = value.takeIf { it.isString }?.content?.toDay()
                when {
                    number != null -> if (number in numbers) 1 else 0
                    day != null -> if (dates.any { date -> date.options.any { day in it } }) 1 else 0
                    value.isString -> value.content.words().count { word -> words.any { it.isLike(word) } }
                    else -> 0
                }
            }
    }

    /** Where something goes, in "moved to the bedroom". */
    internal fun Situation.targets(): Set<String> = target.findAll(said).map { it.groupValues[1].lowercase() }.toSet()

    private fun String.kind() = substringAfter('-', "")
    private fun String.isDelete() = substringAfter('/').startsWith("delete-")

    /** Only what tells them apart: "Lena, Porto or Lena, Oslo". */
    private fun Collection<JsonObject>.describe(): String {
        val fields = flatMap { it.keys }.distinct().filter { !it.startsWith("_") }
        val different = fields.filter { name -> map { it[name] }.distinct().size > 1 }
        val name = fields.firstOrNull { field -> all { (it[field] as? JsonPrimitive)?.isString == true } }
        val shown = (listOfNotNull(name) + different).distinct().take(3)
        val texts = map { item -> shown.mapNotNull { item[it] }.flatMap { it.leaves() }.joinToString(", ") { it.content.take(60) } }
        return texts.dropLast(1).joinToString("; ") + " or " + texts.last()
    }
}

/** The first field for free text, which is the title of an item. */
internal fun JsonObject.titleField(): String? = (this["properties"] as? JsonObject).orEmpty().entries.firstOrNull { (name, field) ->
    field is JsonObject && !name.startsWith("_") && "enum" !in field && "format" !in field && (field["type"] as? JsonPrimitive)?.content == "string"
}?.key

/** The found or saved items in a result. */
internal fun JsonObject.items(): List<JsonObject> = values.filterIsInstance<JsonArray>().flatten()
    .filterIsInstance<JsonObject>().filter { "_id" in it }

/** Numbers, and words of three letters or more, without the most common ones, which fit everything. */
internal fun String.words(): Set<String> = WORD.findAll(lowercase()).map { it.value }.filter { (it.length > 2 || it[0].isDigit()) && it !in COMMON }.toSet()

private val WORD = Regex("""[\p{L}\p{M}]+|\d+""")
private val COMMON = setOf("the", "and", "for", "with", "from", "that", "this", "was", "were", "are", "not", "has", "had", "have", "you", "can", "one", "its", "but", "out", "off")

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
        val held = item.filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }.flatMap { it.content.words() }.toSet()
        val own = (item[title] as? JsonPrimitive)?.content?.words().orEmpty()
        val same = titled.isNotEmpty() && titled.all { word -> own.any { it.isLike(word) } }
        Triple(item, words.count { word -> held.any { it.isLike(word) } }, same)
    }.filter { (_, hits, same) -> same || hits * 3 >= words.size * 2 }.sortedByDescending { it.second }.take(5).map { it.first }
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
    filterKeys { !it.startsWith("_") }.values.flatMap { it.leaves() }.take(2).joinToString(", ") { it.content.take(60) }

/** The same word, also with an s at the end, or one letter apart in a long one, because speech and typing go wrong. */
private fun String.isLike(other: String): Boolean {
    if (this == other) return true
    if (minOf(length, other.length) > 2 && !first().isDigit() && removeSuffix("s") == other.removeSuffix("s")) return true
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
