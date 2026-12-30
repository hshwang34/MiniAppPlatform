package dev.miniapp.connections.door

import dev.miniapp.assistant.door.Door
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ConnectionsDoorTest {
    @Test
    fun `a request for a block is the three fields the door names, and nothing about the app`() {
        val request = BlockRequest(
            "weather",
            "forecast",
            buildJsonObject {
                put("latitude", 52.52)
                put("days", 2)
            },
        )
        val text = Door.json.encodeToString(BlockRequest.serializer(), request)
        assertEquals(setOf("block", "operation", "params"), Door.json.parseToJsonElement(text).jsonObject.keys)
        assertEquals(request, Door.json.decodeFromString(BlockRequest.serializer(), text))
    }

    @Test
    fun `a request for an address is the two fields the door names, and nothing about the app`() {
        val request = WebRequest("https://api.example.org/v1/fixtures?team=7", listOf("https://api.example.org/v1/"))
        val text = Door.json.encodeToString(WebRequest.serializer(), request)
        assertEquals(setOf("url", "addresses"), Door.json.parseToJsonElement(text).jsonObject.keys)
        assertEquals(request, Door.json.decodeFromString(WebRequest.serializer(), text))
    }

    @Test
    fun `replies are written as the door says`() {
        val ok = ConnectionReply(ConnectionStatus.OK, JsonObject(mapOf("days" to JsonPrimitive(1))))
        assertEquals(
            """{"status":"ok","data":{"days":1}}""",
            Door.json.encodeToString(ConnectionReply.serializer(), ok),
        )
        val limited = ConnectionReply(ConnectionStatus.LIMITED, retryAfterSeconds = 60)
        assertEquals(
            """{"status":"limited","retryAfterSeconds":60}""",
            Door.json.encodeToString(ConnectionReply.serializer(), limited),
        )
        for (status in ConnectionStatus.entries) {
            val reply = ConnectionReply(status)
            val text = Door.json.encodeToString(ConnectionReply.serializer(), reply)
            assertEquals(reply, Door.json.decodeFromString(ConnectionReply.serializer(), text))
        }
    }

    @Test
    fun `a field from a newer app is ignored`() {
        val reply =
            Door.json.decodeFromString(ConnectionReply.serializer(), """{"status":"offline","since":12,"data":null}""")
        assertEquals(ConnectionStatus.OFFLINE, reply.status)
        assertNull(reply.data)
        val request = Door.json.decodeFromString(
            BlockRequest.serializer(),
            """{"block":"weather","operation":"forecast","params":{},"priority":"high"}""",
        )
        assertEquals("forecast", request.operation)
    }

    /** The platform then answers SERVICE_FAILED. A status it doesn't know must never count as an answer. */
    @Test
    fun `a status from a newer app is not read as another one`() {
        assertThrows(SerializationException::class.java) {
            Door.json.decodeFromString(ConnectionReply.serializer(), """{"status":"partial","data":{}}""")
        }
    }

    @Test
    fun `the limits are the ones both apps were told`() {
        assertEquals(65_536, ConnectionsDoor.MAX_CALL)
        assertEquals(100_000, ConnectionsDoor.MAX_GET_ANSWER)
    }
}
