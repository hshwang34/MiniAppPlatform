package dev.miniapp.harness.search

/**
 * The apps that the person names. The search and the checks both ask here, so that they always agree.
 *
 * A name counts when the request holds it exactly, as whole words. Capitals don't matter for a name of two or more words.
 * A one-word name needs its capitals, because "notes" or "pulse" are ordinary words too. When one name is inside another
 * ("Bean Notes" in "Bean Notes Plus"), only the longest counts. Several names keep the tools of all of them.
 *
 * An app chooses its own name, so one called "Add a" or "I went" could catch every request. A name of everyday words
 * needs its capitals too, and one of them must be there only because it is a name: not "I", and not the first word of a
 * sentence. The list of everyday words is English so far, and `phone-agent/search/named.py` has the same.
 */
internal object NamedApps {
    // Written out, because `\w` and `\s` mean something else in Java, on Android and in Python.
    private const val LETTER = "[\\p{L}\\p{N}_]"
    private const val SPACE = "[\\s\\p{Z}\\x1c-\\x1f\\x85]+"
    private val space = Regex(SPACE)
    private val word = Regex("[\\p{L}\\p{N}'’]+")
    private val i = Regex("I(['’]\\p{L}+)?")

    private val everyday = (
        "a about add after again all also am an and another any are as at back be been before big but by " +
            "can change could day days delete did do does done down drop eat edit find finish first for from " +
            "get give go going good got had has have he help her here him his home how i i'd i'll i'm i've if " +
            "in into is it it's its just last let let's like list log long look made make many me more much my " +
            "new next no not note now of off oh ok okay old on one open or our out over please put record " +
            "remember remove save saved say see set she show so some start started stop take tell that that's " +
            "the their them then there these they thing things think this time to today tomorrow tonight too " +
            "took track two until up update us use want was we week went were what when where which who why " +
            "will with work would write yes yesterday you your"
        ).split(" ").toSet()

    class Name(internal val pattern: Regex, internal val everyday: Boolean)

    /** Null for a name that nobody can say, such as a single letter or sign. */
    fun name(name: String): Name? {
        val parts = name.split(space).filter { it.isNotEmpty() }
        if (name.codePoints().filter(Character::isLetterOrDigit).count() < 2) return null
        val common =
            word.findAll(name).all {
                (it.value.lowercase().replace('’', '\'')).let { one -> one in everyday || one.all(Char::isDigit) }
            }
        val options = if (parts.size > 1 && !common) setOf(RegexOption.IGNORE_CASE) else emptySet()
        return Name(
            Regex("(?<!$LETTER)" + parts.joinToString(SPACE) { Regex.escape(it) } + "(?!$LETTER)", options),
            common,
        )
    }

    /** @param names the name of each app, by app. */
    fun <T> find(said: String, names: Map<T, Name?>): Set<T> {
        val found = names.flatMap { (app, name) -> name?.let { ranges(said, it) }.orEmpty().map { app to it } }
        fun IntRange.size() = last - first
        return found.filter { (_, one) ->
            found.none { (_, other) -> other.first <= one.first && one.last <= other.last && one.size() < other.size() }
        }.mapTo(LinkedHashSet()) { it.first }
    }

    private fun ranges(said: String, name: Name): List<IntRange> {
        val found = name.pattern.findAll(said).map { it.range }.toList()
        if (!name.everyday) return found
        // In a sentence without small letters a capital says nothing.
        if (said.none(Char::isLowerCase)) return emptyList()
        return found.filter { range ->
            word.findAll(said.substring(range)).any {
                it.value.first().isUpperCase() && !i.matches(it.value) && !startsSentence(
                    said,
                    range.first + it.range.first,
                )
            }
        }
    }

    private fun startsSentence(said: String, at: Int): Boolean {
        val before = said.take(at).trimEnd { it in " \t\"'“‘«(" }
        return before.isEmpty() || before.last() in ".!?:;…\n-–—"
    }
}
