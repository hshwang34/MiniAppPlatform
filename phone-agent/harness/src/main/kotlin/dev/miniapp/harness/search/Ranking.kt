package dev.miniapp.harness.search

import dev.miniapp.core.visibleText

/** The whole search over a fixed set of tools: by words, by meaning when there are vectors, and the named app first. */
internal class Ranking(cards: Collection<Card>) {
    private val cards = cards.associateBy { it.tool }
    private val words = ByWords(this.cards)
    private val names = cards.associate { it.app to NamedApps.name(visibleText(it.appName)) }

    /**
     * @param meaning together with [vector], the vector of what was said. Without them only the words count, and then
     *   tools that share no word with the request are left out.
     * @return names of tools, best first.
     */
    fun rank(
        asked: Asked,
        meaning: ByMeaning? = null,
        vector: FloatArray? = null,
        among: Set<String> = cards.keys,
    ): List<String> {
        val apps = among.mapTo(LinkedHashSet()) { cards.getValue(it).app }
        val named = NamedApps.find(asked.said, names.filterKeys { it in apps })
        val searched = if (named.isEmpty()) among else among.filterTo(LinkedHashSet()) {
            cards.getValue(it).app in named
        }
        val byWords = words.search(asked, searched)
        if (meaning == null || vector == null) return byWords.ranked()
        return fused(byWords.ranked(), meaning.search(asked, vector, searched).ranked())
    }

    /** Only the places count, because points for words and for meaning can't be compared. */
    private fun fused(vararg lists: List<String>): List<String> {
        val points = LinkedHashMap<String, Double>()
        for (list in lists) list.forEachIndexed { place, tool ->
            points.merge(tool, 1.0 / (K + place + 1), Double::plus)
        }
        return points.ranked()
    }

    private companion object {
        const val K = 10
    }
}
