package dev.miniapp.companion.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.WebRequest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The test build's broker. With it no test on a phone can go live. */
class StandInBrokerTest {
    private val broker = StandInBroker(clock = Clock.fixed(Instant.parse("2026-07-16T10:00:00Z"), ZoneOffset.UTC))
    private val failed = ConnectionReply(ConnectionStatus.FAILED)

    private fun call(block: String, operation: String, params: String) =
        broker.call(BlockRequest(block, operation, Json.parseToJsonElement(params).jsonObject), Asking())

    @Test
    fun `every operation of a service is answered from its stand-in, with days counted from today`() {
        val services = Catalog.standard.blocks.filter { it.hosts.isNotEmpty() }
        for (block in services) for (operation in block.operations) {
            val values = if (operation.name == "find_place") """{"name":"Berlin"}"""
            else """{"latitude":52.52,"longitude":13.41,"days":7}"""
            val reply = call(block.name, operation.name, values)
            assertEquals("${block.name}.${operation.name}", ConnectionStatus.OK, reply.status)
            assertNull(operation.problemWithAnswer(reply.data!!))
        }
        val days =
            call("weather", "forecast", """{"latitude":52.52,"longitude":13.41,"days":7}""").data!!.jsonObject.getValue(
                "days",
            ).jsonArray
        assertEquals(JsonPrimitive("2026-07-16"), days[0].jsonObject["day"])
    }

    @Test
    fun `what the real broker would refuse fails here too`() {
        assertEquals(failed, call("weather", "forecast", """{"latitude":91,"longitude":13.41,"days":7}"""))
        assertEquals(failed, call("weather", "forecast", """{"latitude":52.52,"longitude":13.41,"days":7,"more":1}"""))
        assertEquals(failed, call("weather", "radar", """{"latitude":52.52,"longitude":13.41,"days":7}"""))
        assertEquals(failed, call("nothing", "forecast", "{}"))
        // A phone block is answered by the platform, never here.
        assertEquals(failed, call("health", "steps", """{"from":"2026-07-01","to":"2026-07-02"}"""))
        assertEquals(
            failed,
            broker.get(
                WebRequest("https://data.example.org/v1/items", listOf("https://data.example.org/v1/")),
                Asking(),
            ),
        )
    }

    @Test
    fun `this build holds no web client`() {
        for (name in listOf("GuardedClient", "LiveBroker", "WeatherConnector", "PublicOnly")) {
            assertThrows(ClassNotFoundException::class.java) {
                Class.forName("dev.miniapp.companion.connections.$name")
            }
        }
    }
}
