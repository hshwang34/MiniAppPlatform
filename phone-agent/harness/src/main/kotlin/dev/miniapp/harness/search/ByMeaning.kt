package dev.miniapp.harness.search

import kotlin.math.sqrt

/** A text whose vector the search needs. Example requests are compared with requests, so they are embedded as one. */
internal data class ToEmbed(val text: String, val kind: Kind)

/**
 * Search by closeness of meaning. A tool scores with half its closest example request and half its closest written text,
 * and a part for what its app is for.
 *
 * All vectors of LFM2.5 have a large part in common, which hides the differences. So the average of the written texts is
 * taken away from them, and [requestAverage], the average of requests that belong to no app, from every request.
 */
internal class ByMeaning(
    cards: Collection<Card>,
    vectors: Map<ToEmbed, FloatArray>,
    private val requestAverage: FloatArray,
) {
    private class Near(val tool: String, val app: String, val texts: List<Centred>, val asks: List<Centred>)

    private val tools: List<Near>
    private val apps: Map<String, Centred>

    init {
        fun document(text: String) = vectors.getValue(ToEmbed(text, Kind.DOCUMENT))
        val texts = cards.associateWith { card -> card.texts().map(::document) }
        val about = cards.associate { it.app to document(it.appText()) }
        val average = average(texts.values.flatten() + about.values, requestAverage.size)
        val requests = DoubleArray(requestAverage.size) { requestAverage[it].toDouble() }
        apps = about.mapValues { Centred(it.value, average) }
        tools = cards.map { card ->
            Near(
                card.tool,
                card.app,
                texts.getValue(card).map { Centred(it, average) },
                card.asks.map { Centred(vectors.getValue(ToEmbed(it, Kind.QUERY)), requests) },
            )
        }
    }

    private val byName = tools.associateBy { it.tool }

    /** @param said the vector of the request. Every tool gets points, because everything is a little close. */
    fun search(asked: Asked, said: FloatArray, among: Set<String>): Points {
        val wanted = DoubleArray(said.size) { said[it].toDouble() - requestAverage[it] }
        val length = sqrt(wanted.sumOf { it * it })
        if (length > 0) for (i in wanted.indices) wanted[i] /= length

        val byApp = apps.mapValues { it.value.closeness(wanted) }
        val points = LinkedHashMap<String, Double>()
        for (near in tools) if (near.tool in among) {
            val text = near.texts.maxOf { it.closeness(wanted) }
            val ask = near.asks.maxOfOrNull { it.closeness(wanted) }
            val own = if (ask == null) text else ASK_SHARE * ask + (1 - ASK_SHARE) * text
            points[near.tool] = (own + APP_SHARE * byApp.getValue(near.app)) / (1 + APP_SHARE)
        }
        val best = points.values.maxOrNull() ?: return points
        var share = HEAD_START
        for (used in asked.calledBefore) {
            byName[used]?.let { last ->
                val more = share * best
                for (near in tools) if (near.app == last.app) points.computeIfPresent(near.tool) { _, now ->
                    now + more
                }
                points.computeIfPresent(used) { _, now -> now + more }
            }
            share *= 0.5
        }
        return points
    }

    /** [vector] without the [average], at length 1. Worked out while comparing, so the vector isn't in memory twice. */
    private class Centred(private val vector: FloatArray, private val average: DoubleArray) {
        private val length = sqrt(vector.indices.sumOf { i -> (vector[i] - average[i]).let { it * it } })

        /** 1 for the same direction, 0 for nothing in common. */
        fun closeness(wanted: DoubleArray): Double {
            var sum = 0.0
            for (i in wanted.indices) sum += (vector[i] - average[i]) * wanted[i]
            return if (length > 0) sum / length else 0.0
        }
    }

    companion object {
        private const val ASK_SHARE = 0.5
        private const val APP_SHARE = 0.25
        private const val HEAD_START = 0.2

        /** Every vector that the search over [cards] needs. */
        fun needed(cards: Collection<Card>): Set<ToEmbed> = cards.flatMapTo(LinkedHashSet()) { card ->
            (card.texts() + card.appText()).map { ToEmbed(it, Kind.DOCUMENT) } + card.asks.map {
                ToEmbed(it, Kind.QUERY)
            }
        }

        private fun average(vectors: List<FloatArray>, size: Int): DoubleArray {
            val sum = DoubleArray(size)
            for (vector in vectors) for (i in sum.indices) sum[i] += vector[i].toDouble()
            for (i in sum.indices) sum[i] /= maxOf(vectors.size, 1).toDouble()
            return sum
        }
    }
}
