package dev.miniapp.harness.search

/** The whole search over a fixed set of tools: by words, by meaning when there are vectors, and the named app first. */
internal class Ranking(cards: Collection<Card>) {
    private val cards = cards.associateBy { it.tool }
    private val words = ByWords(this.cards)
    private val names = cards.associate { it.app to NamedApps.pattern(it.appName) }

    /**
     * @param meaning together with [vector], the vector of what was said. Without them only the words count, and then
     *   tools that share no word with the request are left out.
     * @return names of tools, best first.
     */
    fun rank(asked: Asked, meaning: ByMeaning? = null, vector: FloatArray? = null, among: Set<String> = cards.keys): List<String> {
        val apps = among.mapTo(LinkedHashSet()) { cards.getValue(it).app }
        val named = NamedApps.find(asked.said, names.filterKeys { it in apps })
        val searched = if (named.isEmpty()) among else among.filterTo(LinkedHashSet()) { cards.getValue(it).app in named }
        val byWords = words.search(asked, searched)
        if (meaning == null || vector == null) return byWords.ranked()
        return fused(byWords.ranked(), meaning.search(asked, vector, searched).ranked())
    }

    /** Only the places count, because points for words and for meaning can't be compared. */
    private fun fused(vararg lists: List<String>): List<String> {
        val points = LinkedHashMap<String, Double>()
        for (list in lists) list.forEachIndexed { place, tool -> points.merge(tool, 1.0 / (K + place + 1), Double::plus) }
        return points.ranked()
    }

    private companion object {
        const val K = 10
    }
}

/**
 * When the person names an app, only that app's tools are searched.
 *
 * A name counts when the request holds it exactly, as whole words. Capitals don't matter for a name of two or more words.
 * A one-word name needs its capitals, because "notes" or "pulse" are ordinary words too. When one name is inside another
 * ("Bean Notes" in "Bean Notes Plus"), only the longest counts. Several names keep the tools of all of them.
 */
internal object NamedApps {
    // Written out, because `\w` and `\s` mean something else in Java, on Android and in Python.
    private const val LETTER = "[\\p{L}\\p{N}_]"
    private const val SPACE = "[\\s\\p{Z}\\x1c-\\x1f\\x85]+"
    private val space = Regex(SPACE)

    fun pattern(name: String): Regex? {
        val parts = name.split(space).filter { it.isNotEmpty() }.ifEmpty { return null }
        val options = if (parts.size > 1) setOf(RegexOption.IGNORE_CASE) else emptySet()
        return Regex("(?<!$LETTER)" + parts.joinToString(SPACE) { Regex.escape(it) } + "(?!$LETTER)", options)
    }

    /** @param names the pattern of each app's name, by app. */
    fun find(said: String, names: Map<String, Regex?>): Set<String> {
        val found = names.flatMap { (app, name) -> name?.findAll(said).orEmpty().map { app to it.range } }
        fun IntRange.size() = last - first
        return found.filter { (_, one) ->
            found.none { (_, other) -> other.first <= one.first && one.last <= other.last && one.size() < other.size() }
        }.mapTo(LinkedHashSet()) { it.first }
    }
}
