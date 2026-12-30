package dev.miniapp.harness

import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Record
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Whole conversations with a real model and the real gateway, over a store in memory. One task per line in, what was
 * saved after every step out. `phone-agent/eval/run_tasks.py` makes the input and `tasks.py` grades the output.
 */
fun main(args: Array<String>) = runBlocking {
    val (today, command, think) = args
    // "slow": the model searches first. "quick": no second look for a change in which code finds the item.
    val way = args.getOrElse(3) { "" }
    val server = ProcessBuilder(command.split("\n")).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    try {
        for (line in generateSequence(::readLine)) {
            println(
                run(Json.parseToJsonElement(line).jsonObject, LocalDate.parse(today), think.toBoolean(), way, server),
            )
            System.out.flush()
        }
    } finally {
        server.destroy()
    }
}

private suspend fun run(task: JsonObject, today: LocalDate, think: Boolean, way: String, server: Process): JsonObject {
    val clock = FakeClock(wall = task.getValue("now").jsonPrimitive.content.toLong())
    val store = InMemoryStore()
    val signer = TestSigner()
    var ids = 0
    val gateway = Gateway(store, FakeFiles(), { JsonObject(emptyMap()) }, clock, { "id-${++ids}" })
    val reader = PackageReader(listOf(signer.publicKey))
    val apps = mutableMapOf<String, String>()
    for (manifest in task.getValue("apps").jsonArray) {
        val app = gateway.install(reader.read(TestPackage(manifest.toString()).build(signer).inputStream()))
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        apps[app.packageId.substringAfterLast('.')] = app.appId
    }
    val seeds = task.getValue("saved").jsonArray.map { it.jsonObject }
    store.transaction { tx ->
        seeds.forEachIndexed { n, item ->
            val (app, type) = item.text("in").split("/")
            val at = clock.wall - (seeds.size - n) * 3_600_000L
            tx.putRecord(
                Record(apps.getValue(app), "saved-${n + 1}", type, 1, item.getValue("data").jsonObject, at, at),
            )
        }
    }

    val answers = mutableListOf<JsonObject>()
    val sizes = mutableListOf<Int>()
    val prompts = mutableListOf<Prompt>()
    val model = PromptedModel(
        runtime = { prompt ->
            val asked = buildJsonObject {
                put("system", prompt.system)
                put("messages", prompt.messages)
                put("tools", prompt.tools)
                put("last", prompt.last)
                put("think", prompt.think)
            }.toString()
            sizes += asked.length
            prompts += prompt
            server.outputStream.write("$asked\n".toByteArray())
            server.outputStream.flush()
            answers += Json
                .parseToJsonElement(server.inputReader().readLine() ?: error("The model stopped.")).jsonObject
            answers.last()["reply"]?.jsonPrimitive?.content ?: throw ModelFailed()
        },
        today = { task.text("today") },
    )
    val tools = GatewayTools(gateway, { true }, direct = way != "slow") { _, _ -> }
    var listed = emptyList<String>()
    val shown = task.getValue("shown").jsonPrimitive.content.toInt()
    val conversation = Conversation(
        Agent(
            model,
            { said, before ->
                tools.listed(listed, shown, said, before.filterIsInstance<Turn.Person>().lastOrNull()?.said)
            },
            tools,
            DateFinder({ today }),
            secondLook = if (!think || way == "fast") SecondLook.NEVER else if (way.isEmpty()) SecondLook.IN_DOUBT
            else SecondLook.ALWAYS,
        ),
        clock::monotonicMillis,
    )
    return buildJsonObject {
        put("id", task.text("id"))
        putJsonArray("steps") {
            for (step in task.getValue("steps").jsonArray.map { it.jsonObject }) {
                clock.advance(20_000)
                answers.clear()
                sizes.clear()
                prompts.clear()
                listed = step.getValue("tools").jsonArray.map { it.jsonPrimitive.content }
                val outcome = try {
                    conversation.say(step.text("said"))
                } catch (_: ModelFailed) {
                    null
                }
                addJsonObject {
                    put("ending", outcome?.ending?.name ?: "FAILED")
                    put("reply", outcome?.text.orEmpty())
                    putJsonArray("saved") {
                        for ((app, appId) in apps) for (type in gateway.app(appId).let {
                            dev.miniapp.core.Manifest.parse(it.manifestText).dataTypes
                        }) {
                            for (record in store.read {
                                it.records(appId, type.name, 1_000, dev.miniapp.core.RecordPosition.START)
                            }) addJsonObject {
                                put("in", "$app/${type.name}")
                                put("data", record.data)
                            }
                        }
                    }
                    putJsonArray("calls") {
                        for (used in outcome?.ran.orEmpty()) addJsonObject {
                            put("tool", used.call.tool)
                            put("values", used.call.values)
                            put("result", used.result ?: JsonObject(emptyMap()))
                        }
                    }
                    put("refusals", JsonArray(outcome?.refusals.orEmpty().map(::JsonPrimitive)))
                    put("repairs", JsonArray(outcome?.repairs.orEmpty().map(::JsonPrimitive)))
                    put("answers", JsonArray(answers.toList()))
                    putJsonArray("asked") {
                        for (prompt in prompts) addJsonObject {
                            put("messages", prompt.messages)
                            put("last", prompt.last)
                            put("tools", JsonArray(prompt.tools.map { it.jsonObject.getValue("name") }))
                            put("think", prompt.think)
                        }
                    }
                    put("characters", JsonArray(sizes.map { JsonPrimitive(it) }))
                    put("seconds", answers.sumOf { it["seconds"]?.jsonPrimitive?.double ?: 0.0 })
                }
            }
        }
    }
}
