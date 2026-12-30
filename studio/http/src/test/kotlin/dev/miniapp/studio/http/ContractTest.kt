package dev.miniapp.studio.http

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Speaker
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.Step
import dev.miniapp.studio.connection.safe
import io.github.optimumcode.json.schema.JsonSchema
import io.github.optimumcode.json.schema.ValidationError
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests this side of the contract against the examples that the builder service is tested with. */
class ContractTest {
    private val folder = File(checkNotNull(System.getProperty("studio.contract")))
    private val schema = File(folder, "schema.json").readText().let(ContractJson::parseToJsonElement).jsonObject
    private val examples = File(folder, "examples.json").readText().let(ContractJson::parseToJsonElement).jsonObject
    private val events = examples.getValue("events").jsonArray
    private val design = examples.getValue("design").jsonArray

    private fun assertFits(type: String, body: JsonElement) {
        val part = buildJsonObject {
            put("\$defs", schema.getValue("\$defs"))
            put("\$ref", "#/\$defs/$type")
        }
        val errors = mutableListOf<ValidationError>()
        assertTrue("$type: $errors", JsonSchema.fromJsonElement(part).validate(body, errors::add))
    }

    @Test
    fun `every example event is understood`() = assertUnderstood(events)

    @Test
    fun `every event of the design conversation is understood`() = assertUnderstood(design)

    private fun assertUnderstood(events: List<JsonElement>) {
        val read = events.map { ContractJson.decodeFromJsonElement(BuilderEvent.serializer(), it) }
        assertEquals(events.map { it.jsonObject.getValue("id").jsonPrimitive.int }, read.map { it.id })
        for (event in read) {
            assertTrue("$event", event !is BuilderEvent.Unknown && event.step != Step.OTHER)
        }
        assertEquals(Speaker.PERSON, (read.first() as BuilderEvent.Said).from)
        // Kept on the phone in the same shape.
        for (event in read) {
            val again = ContractJson.encodeToString(BuilderEvent.serializer(), event)
            assertEquals(event, ContractJson.decodeFromString(BuilderEvent.serializer(), again))
        }
    }

    /** Each of these would look right on the screen and still be wrong, so they are looked at one by one. */
    @Test
    fun `the design conversation says what the example says`() {
        val read = design.map { ContractJson.decodeFromJsonElement(BuilderEvent.serializer(), it) }
        val ask = read.filterIsInstance<BuilderEvent.Ask>().single()
        assertEquals(listOf("a1", "a2", "a3"), ask.choices.map { it.id })
        assertEquals(listOf(false, true), read.filterIsInstance<BuilderEvent.Notes>().single().notes.map { it.guess })

        val similar = read.filterIsInstance<BuilderEvent.Similar>().single()
        assertEquals("dev.miniapp.made.fern" to "Fern diary", similar.apps.single().let { it.appId to it.name })
        assertEquals(listOf(BuilderEvent.Similar.FRESH), similar.choices.map { it.id })

        // What the app would use is on the preview, where the person reads it before approving.
        val preview = read.filterIsInstance<BuilderEvent.Preview>().single()
        assertEquals(listOf("Weather (Open-Meteo)", "https://api.example.org/v1/"), preview.uses)
        // And an app that uses nothing lists nothing.
        val plain = events.map { ContractJson.decodeFromJsonElement(BuilderEvent.serializer(), it) }
        assertEquals(emptyList<String>(), plain.filterIsInstance<BuilderEvent.Preview>().single().uses)

        val drafts = read.filterIsInstance<BuilderEvent.Draft>()
        assertEquals(listOf("v1" to null, "v2" to "v1", "v3" to "v2"), drafts.map { it.version to it.from })
        // Nothing in the example breaks a rule, so nothing is left out.
        assertEquals(
            drafts.map { it.screens.map { s -> s.parts.toSet() } },
            drafts.map { it.safe().screens.map { s -> s.parts.toSet() } },
        )
        val sill = drafts.first().screens.first()
        assertEquals("plant", sill.parts.first { it.id == "fern" }.leadsTo)
        assertEquals(
            BuilderEvent.DraftPart("water-all", 32, 1690, 760, 112, name = "Water all"),
            sill.parts.first { it.id == "water-all" },
        )

        val proposal = read.filterIsInstance<BuilderEvent.Proposal>().single()
        assertEquals(listOf(BuilderEvent.Proposal.BUILD, BuilderEvent.Proposal.NOT_YET), proposal.choices.map { it.id })
        assertEquals("v2", proposal.version)
        assertEquals(3, proposal.statements.size)
        assertEquals(About("v2", "sill"), read.filterIsInstance<BuilderEvent.Said>().last().about)
        assertEquals(design.map { "yourTurn" in it.jsonObject }, read.map { it.yourTurn })
        assertTrue(read.last().yourTurn)
    }

    @Test
    fun `an older builder starts with a plan, and so does one with a flow that this app doesn't know`() {
        MockWebServer().use { server ->
            val connection = server.startSecurely(newCertificate()).let { (door, known) -> door.connect { known } }
            for ((flow, designs) in listOf(
                "" to false,
                ""","flow":"plan"""" to false,
                ""","flow":"design"""" to true,
                ""","flow":"opera"""" to false,
            )) {
                server.enqueue(
                    MockResponse(
                        200,
                        body = """{"service":"miniapp-builder","apiVersion":1,"agent":"claude",""" +
                            """"maxRequestBytes":9$flow}""",
                    ),
                )
                assertEquals(flow, designs, runBlocking { connection.status() }.designs)
            }
        }
    }

    @Test
    fun `events, steps and fields from a newer builder do no harm`() {
        val newer = """{"type":"applause","id":7,"step":"celebrating","volume":11}"""
        assertEquals(BuilderEvent.Unknown(7, Step.OTHER), ContractJson.decodeFromString<BuilderEvent>(newer))
    }

    @Test
    fun `every request matches the examples and the schema`() {
        MockWebServer().use { server ->
            val connection = server.startSecurely(newCertificate()).let { (door, known) -> door.connect { known } }
            var tried = 0
            for (example in examples.getValue("exchanges").jsonArray.map { it.jsonObject }) {
                val line = example.getValue("request").jsonPrimitive.content
                val response = example.getValue("response").jsonObject.getValue("body")
                val status = example.getValue("status").jsonPrimitive.int
                val body = example["body"]?.jsonObject
                val sent = body?.getValue("body")?.jsonObject
                fun text(name: String) = sent!!.getValue(name).jsonPrimitive.content
                val project = line.split('/').getOrNull(3).orEmpty()
                val call: (suspend () -> Any)? = when {
                    line == "POST /v1/projects" -> ({ connection.start(text("requestId"), text("text")) })
                    line.endsWith("/messages") -> (
                        {
                            val photos = sent!!["photos"]?.jsonArray.orEmpty().map { Photo(byteArrayOf(1)) }
                            connection.say(
                                project,
                                text("requestId"),
                                text("text"),
                                photos,
                                sent["about"]?.let { ContractJson.decodeFromJsonElement(About.serializer(), it) },
                            )
                        }
                        )
                    line.endsWith("/choices") -> (
                        {
                            connection.choose(
                                project,
                                text("requestId"),
                                sent!!.getValue("eventId").jsonPrimitive.int,
                                text("choice"),
                            )
                        }
                        )
                    line.endsWith("/ready") -> ({ connection.ready(project, text("requestId")) })
                    line.endsWith("/cancel") -> ({ connection.cancel(project, text("requestId")) })
                    line == "GET /v1/status" -> ({ connection.status().also { assertTrue(it.isScripted) } })
                    line == "GET /v1/projects" -> ({ connection.projects() })
                    line.startsWith("GET /v1/projects/") -> ({ connection.project(project) })
                    else -> null
                }
                if (call == null) continue
                tried++
                server.enqueue(MockResponse(status, body = response.toString()))
                val problem = runBlocking { runCatching { call() }.exceptionOrNull() }
                assertEquals(line, status >= 400, problem is BuilderProblem)

                val request = server.takeRequest()
                assertEquals(line, request.requestLine.removeSuffix(" HTTP/1.1"))
                if (sent == null) continue
                val really = ContractJson.parseToJsonElement(request.body!!.utf8()).jsonObject
                assertFits(body.getValue("is").jsonPrimitive.content, really)
                // The example's photo is a different one.
                assertEquals(JsonObject(sent - "photos"), JsonObject(really - "photos"))
            }
            assertTrue("Only $tried examples were tried", tried >= 14)
        }
    }

    @Test
    fun `the example stream is read`() {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                    .body(examples.getValue("stream").jsonPrimitive.content).build(),
            )
            val connection = server.startSecurely(newCertificate()).let { (door, known) -> door.connect { known } }
            val event = runBlocking { connection.events("p_1", 5).first() }
            assertEquals(6, event.id)
            assertTrue(event is BuilderEvent.Progress)
        }
    }
}
