package dev.miniapp.platform.playground

import dev.miniapp.screens.Design
import dev.miniapp.screens.Form
import dev.miniapp.screens.Glyph
import dev.miniapp.screens.Idea

/** An idea and its blue drawing. Nobody has made any of these, and the drawing says so. */
class DrawnIdea(val idea: Idea, val design: Design)

private fun idea(id: String, name: String, tagline: String, words: String, glyph: Glyph, form: Form = glyph.form) =
    DrawnIdea(Idea("idea-$id", name, tagline, words), Design(glyph, form, inked = false))

/** Only what an app on one phone can do today: keep things and show them. No sounds, photos or other people's phones. */
internal val IDEAS: List<DrawnIdea> = listOf(
    idea("plants", "Thirsty Plants", "Plant care", "Tell me which plants need water today.", Glyph.PLANT),
    idea(
        "nights",
        "Moon Nights",
        "Sleep tracking",
        "Draw how I slept as a moon for each night.",
        Glyph.MOON,
        Form.GRID,
    ),
    idea("glasses", "Eight Glasses", "Water tracking", "Count my glasses of water.", Glyph.DROP),
    idea("turn", "Whose Turn", "Fair chores", "Pick who does the dishes, and keep it fair.", Glyph.PERSON),
    idea("reading", "Reading Pile", "Reading progress", "Show the books I still want to read.", Glyph.BOOK),
    idea("wins", "Small Wins", "Everyday wins", "Give me a star for every small win.", Glyph.STAR),
    idea("tea", "Tea Shelf", "Pantry tracking", "Show how much of each tea is left.", Glyph.CUP, Form.SHELF),
    idea("pets", "Hungry Pets", "Pet care", "Show which pet has had dinner.", Glyph.PET),
    idea("songs", "Guitar Days", "Practice tracking", "Keep the songs I practice, and how often.", Glyph.NOTE),
    idea("coffee", "Coffee Count", "Caffeine tracking", "How many coffees was that today?", Glyph.COFFEE),
    idea("lent", "Lent Out", "Lending list", "Remember which books I lent, and to whom.", Glyph.BOOK, Form.WAVE),
    idea("where", "Where Next", "Travel wishes", "Spin a wheel with the places I want to see.", Glyph.DOOR, Form.WHEEL),
    idea("closet", "Laundry Day", "Laundry tracking", "Show which clothes are clean.", Glyph.SHIRT),
    idea("calls", "Call Home", "Staying in touch", "Who haven't I called in a while?", Glyph.PERSON, Form.SHELF),
    idea(
        "herbs",
        "Herb Wheel",
        "Seasonal garden",
        "What can I pick from the balcony this month?",
        Glyph.PLANT,
        Form.RING,
    ),
    idea("week", "Good Days", "Mood tracking", "Give every day of the month a color.", Glyph.DAY),
)

/** The ideas that nobody has made. One with the name of a real app isn't an idea any more. */
internal fun ideasBeside(apps: List<String>): List<Idea> =
    IDEAS.map { it.idea }.filter { idea -> apps.none { it.equals(idea.name, ignoreCase = true) } }

private val SMALL_WORDS = setOf(
    "the", "and", "for", "that", "this", "with", "what", "which", "who", "how", "show", "tell", "make", "app", "each",
    "every", "want", "can", "need", "track", "keep", "from", "today", "day", "days", "have", "haven", "was", "are",
    "often", "many", "much", "month", "something",
)

/** The words that say what something is about, without their endings. */
private fun roots(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
    .filter {
        it.length > 2 && it !in SMALL_WORDS
    }.map { it.removeSuffix("ing").removeSuffix("es").removeSuffix("s") }.filter { it.length > 2 }.toSet()

/** Every word that was typed, however short. */
private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/**
 * How well a name answers what was typed so far: 2 if it starts with it, 1 if each word typed starts one of its
 * words, else 0. Here a single letter counts and so does "day", because someone who types a name means the name.
 * One or many is the same.
 */
internal fun nameFit(query: String, name: String): Int {
    val typed = words(query)
    val has = words(name)
    return when {
        // "days" also finds a "Day".
        typed.isEmpty() || !typed.all { word ->
            has.any { it.startsWith(word) || word.length > 3 && it.startsWith(word.removeSuffix("s")) }
        } -> 0
        has.joinToString(" ").startsWith(typed.joinToString(" ")) -> 2
        else -> 1
    }
}

/**
 * The things that [query] names or is about, best first: a name that starts with it, then a name with such a word,
 * then the ones that share the most words with it. Things that fit in neither way are left out.
 *
 * @param name what the thing is called. Without it, only what it is about counts.
 */
internal fun <T> List<T>.about(query: String, name: (T) -> String = { "" }, text: (T) -> String): List<T> =
    matches(query, name, text).map { it.first }

/** The one that fits best. If several fit equally well, one that is [ready] comes first. */
internal fun <T> List<T>.closest(
    query: String,
    text: (T) -> String,
    name: (T) -> String = { "" },
    ready: (T) -> Boolean,
): T? {
    val found = matches(query, name, text)
    val best = found.filter { it.second == found.first().second }.map { it.first }
    return best.find(ready) ?: best.firstOrNull()
}

/** A name that fits counts more than any number of shared words. */
private const val NAMED = 1000

/** With how well each fits, the best first. */
private fun <T> List<T>.matches(query: String, name: (T) -> String, text: (T) -> String): List<Pair<T, Int>> {
    val asked = roots(query)
    return map { thing ->
        val has = roots(text(thing))
        thing to nameFit(query, name(thing)) * NAMED + asked.count { word ->
            has.any { it.startsWith(word) || word.startsWith(it) }
        }
    }.filter { it.second > 0 }.sortedByDescending { it.second }
}
