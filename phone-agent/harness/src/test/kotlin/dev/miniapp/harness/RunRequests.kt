package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Runs requests through the whole harness, with a model that another program answers for. One JSON object per line in and
 * out. `phone-agent/eval/run_harness.py` makes the input. Without a server it only prints the first prompt of each request.
 *
 * The test set grades the first step, so a request ends after the first calls that ran. Nothing is really saved.
 */
fun main(args: Array<String>) = runBlocking {
    val (today, command, think) = args
    val server = command.takeIf { it.isNotEmpty() }?.let {
        ProcessBuilder(it.split("\n")).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    }
    val dates = DateFinder({ LocalDate.parse(today) })
    try {
        for (line in generateSequence(::readLine)) {
            val case = Json.parseToJsonElement(line).jsonObject
            val answers = mutableListOf<JsonObject>()
            var prompted: Prompt? = null
            val model = PromptedModel(
                runtime = { prompt ->
                    prompted = prompted ?: prompt
                    if (server == null) return@PromptedModel ""
                    server.outputStream.write((prompt.asJson().toString() + "\n").toByteArray())
                    server.outputStream.flush()
                    val answer = server.inputReader().readLine() ?: error("The model stopped.")
                    answers += Json.parseToJsonElement(answer).jsonObject
                    answers.last()["reply"]?.jsonPrimitive?.content ?: throw ModelFailed()
                },
                today = { case.text("today") },
                // As in the earlier runs, so that they can be compared.
                numberItems = false,
                room = Room(Int.MAX_VALUE),
            )
            val agent = Agent(
                model = { if (it.talk.last() is Turn.Used) ModelReply("Done.", emptyList()) else model.reply(it) },
                finder = { _, _ -> case.tools() },
                runner = { _, _, _ -> Ran.Done(JsonObject(emptyMap())) },
                dates = dates,
                secondLook = if (think.toBoolean()) SecondLook.ALWAYS else SecondLook.NEVER,
            )
            val outcome = try {
                agent.answer(case.text("said"), case.before())
            } catch (_: ModelFailed) {
                null
            }
            println(buildJsonObject {
                put("id", case.text("id"))
                put("said", case.text("said"))
                if (server == null) put("prompt", prompted!!.asJson())
                if (outcome == null) put("error", answers.last().text("error"))
                else {
                    put("ending", outcome.ending.name)
                    put("reply", outcome.text)
                    putJsonArray("calls") {
                        for (used in outcome.ran) addJsonObject {
                            put("tool", used.call.tool)
                            put("values", used.call.values)
                        }
                    }
                    put("refusals", JsonArray(outcome.refusals.map(::JsonPrimitive)))
                    put("repairs", JsonArray(outcome.repairs.map(::JsonPrimitive)))
                }
                put("answers", JsonArray(answers))
                put("seconds", answers.sumOf { it["seconds"]?.jsonPrimitive?.double ?: 0.0 })
            })
            System.out.flush()
        }
    } finally {
        server?.destroy()
    }
}

internal class ModelFailed : Exception()

private fun Prompt.asJson() = buildJsonObject {
    put("system", system)
    put("messages", messages)
    put("tools", tools)
    put("last", last)
    put("think", think)
}
