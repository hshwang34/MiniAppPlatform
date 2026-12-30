package dev.miniapp.harness.search

import kotlin.math.ln

/** What a search made of one request: the points of each tool that it found. */
internal typealias Points = Map<String, Double>

/** Best first. Equal points go by name, so the order never depends on chance. */
internal fun Points.ranked(): List<String> = entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key }

/** One request, with what came before it, newest first. */
internal class Asked(
    val said: String,
    val saidBefore: List<String> = emptyList(),
    val calledBefore: List<String> = emptyList(),
)

/**
 * Ranked keyword search (BM25). A tool scores for each word it shares with the request, and rare words count more.
 * A word that no tool has may stand for one that is one or two typing slips away.
 */
internal class ByWords(private val cards: Map<String, Card>) {
    private val counts: Map<String, Map<String, Int>> =
        cards.mapValues { (_, card) -> Words.of(card.words()).groupingBy { it }.eachCount() }
    private val lengths = counts.mapValues { it.value.values.sum() }
    private val having = LinkedHashMap<String, MutableList<String>>().apply {
        for ((tool, count) in counts) for (word in count.keys) getOrPut(word) { mutableListOf() } += tool
    }
    private val known = having.keys.map { it to it.codePoints().toArray() }

    /** Also looks for the words of the last thing that was said before, and gives a head start to what was just used. */
    fun search(asked: Asked, among: Set<String>): Points {
        val wanted = LinkedHashMap<String, Double>()
        for (word in Words.of(asked.said)) wanted.merge(word, 1.0, Double::plus)
        for (word in Words.of(asked.saidBefore.firstOrNull().orEmpty())) wanted.merge(word, FADE, Double::plus)
        val points = score(wanted, among)
        // "Oh, and another one" has no word that finds the tool. People often go on with what they were doing.
        val best = points.values.maxOrNull()?.takeIf { it != 0.0 } ?: 1.0
        var fade = 1.0
        for (used in asked.calledBefore) {
            cards[used]?.app?.let { app ->
                for (tool in among) {
                    val share = if (tool == used) AGAIN else if (cards.getValue(tool).app == app) SAME_APP else continue
                    points.merge(tool, share * best * fade, Double::plus)
                }
            }
            fade *= FADE
        }
        return points
    }

    private fun score(wanted: Map<String, Double>, among: Set<String>): MutableMap<String, Double> {
        val average =
            (among.sumOf { lengths.getValue(it) }.toDouble() / maxOf(among.size, 1)).takeIf { it != 0.0 } ?: 1.0
        val points = LinkedHashMap<String, Double>()
        for ((word, worth) in wanted) {
            val exact = word in having
            for (found in if (exact) listOf(word) else standsFor(word)) {
                val tools = having.getValue(found).filter { it in among }
                val rarity = ln(1 + (among.size - tools.size + 0.5) / (tools.size + 0.5))
                for (tool in tools) {
                    val count = counts.getValue(tool).getValue(found)
                    val more = worth * (if (exact) 1.0 else TYPO_WORTH) * rarity * count * (K1 + 1) /
                        (count + K1 * (1 - B + B * lengths.getValue(tool) / average))
                    points.merge(tool, more, Double::plus)
                }
            }
        }
        return points
    }

    /** The words that [word] is probably a typing slip of. Short words are too easily confused. */
    private fun standsFor(word: String): List<String> {
        val letters = word.codePoints().toArray()
        if (letters.size < 4) return emptyList()
        val most = if (letters.size < 8) 1 else 2
        val near = known.filter { (_, other) -> other[0] == letters[0] || most == 2 }
            .map { (text, other) -> text to Words.slips(letters, other, most) }
        val closest = near.minOfOrNull { it.second } ?: return emptyList()
        return if (closest > most) emptyList() else near.filter { it.second == closest }.map { it.first }
    }

    private companion object {
        const val K1 = 1.2
        const val B = 0.75
        const val TYPO_WORTH = 0.6
        /** Each step back in the conversation counts this much of the one after it. */
        const val FADE = 0.5
        const val AGAIN = 0.5
        const val SAME_APP = 0.25
    }
}
