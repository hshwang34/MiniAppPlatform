package dev.miniapp.harness.search

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the search in Python answered, written by `phone-agent/search/make_golden.py`. */
internal class PythonSearch(json: String, numbers: ByteArray) {
    class Answered(val asked: Asked, val among: Set<String>, val tools: List<String>)

    private val file = Json.parseToJsonElement(json).jsonObject
    private val vectors: Map<ToEmbed, FloatArray>
    private val meaning: ByMeaning

    val words: Map<String, List<String>> = file.getValue("words").jsonObject.mapValues { it.value.texts() }
    val cards: List<Card> = file.getValue("cards").jsonArray.map { it.jsonObject }.map {
        Card(
            it.text("tool"), it.text("app"), it.text("appName"), it.text("about"), it.text("name"), it.text("title"),
            it.text(
                "does",
            ),
            it.text("when"), it.getValue("tags").texts(), it.getValue("asks").texts(), it.getValue("fields").texts(),
            it.getValue(
                "alsoCalled",
            ).texts(),
        )
    }
    private val ranking = Ranking(cards)

    init {
        val average = file.getValue("average").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        val all = ByteBuffer.wrap(numbers).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        vectors = file.getValue("texts").jsonArray.associate { entry ->
            val (kind, text) = entry.texts()
            ToEmbed(text, Kind.valueOf(kind.uppercase())) to FloatArray(average.size).also { all.get(it) }
        }
        check(!all.hasRemaining()) { "The two files don't belong together" }
        meaning = ByMeaning(cards, vectors, average)
    }

    val answered: Sequence<Answered> =
        file.getValue("requests").jsonArray.asSequence().map { it.jsonObject }.map { row ->
            val before = row.getValue("before").jsonArray.map { it.jsonObject }.asReversed()
            Answered(
                Asked(
                    row.text("said"),
                    before.filter { "person" in it }.map { it.text("person") },
                    before.mapNotNull { it["call"]?.jsonObject?.text("tool") },
                ),
                cards.map { it.tool }.toSet() - row.getValue("without").texts().toSet(),
                row.getValue("tools").texts(),
            )
        }

    fun here(answered: Answered): List<String> = ranking.rank(
        answered.asked,
        meaning,
        vectors.getValue(ToEmbed(answered.asked.said, Kind.QUERY)),
        answered.among,
    )

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonElement.texts() = jsonArray.map { it.jsonPrimitive.content }
}

/**
 * Compares the two searches on every development request. The requests themselves are never printed.
 *
 *     cd phone-agent/search && .venv/bin/python make_golden.py --dev OUT
 *     ./gradlew :phone-agent:harness:compareSearch -Pgolden=OUT
 */
fun main(args: Array<String>) {
    val python = PythonSearch(File("${args[0]}.json").readText(), File("${args[0]}.f32").readBytes())
    var count = 0
    val same = sortedMapOf(1 to 0, 8 to 0, 10 to 0, 30 to 0, Int.MAX_VALUE to 0)
    val sameSet = sortedMapOf(8 to 0, 10 to 0)
    val started = System.nanoTime()
    for (answered in python.answered) {
        val here = python.here(answered)
        count++
        for (n in same.keys) if (here.take(n) == answered.tools.take(n)) same.merge(n, 1, Int::plus)
        for (n in sameSet.keys) if (here.take(n).toSet() == answered.tools.take(n).toSet()) sameSet.merge(
            n,
            1,
            Int::plus,
        )
        val first = here.zip(answered.tools).indexOfFirst { (a, b) -> a != b }
        if (first in 0..9) println(
            "Request $count differs from place ${first + 1}: ${here[first]} here, ${answered.tools[first]} in Python",
        )
    }
    println("$count requests, ${(System.nanoTime() - started) / 1_000_000 / count} ms each")
    for ((n, equal) in same) println(
        "${if (n == Int.MAX_VALUE) "The whole list" else "The first $n"} in the same order: $equal",
    )
    for ((n, equal) in sameSet) println("The same $n in any order: $equal")
}
