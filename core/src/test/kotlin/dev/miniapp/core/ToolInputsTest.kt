package dev.miniapp.core

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ToolInputsTest {
    private val tool = Manifest.parse(
        manifestText(
            tools = "[" + toolText(
                "add",
                readOnly = false,
                schema = """{"type":"object","required":["note"],"properties":{
                    "note":{"type":"string","title":"Note"},"value":{"type":"number"},"count":{"type":"integer"}}}""",
            ) + "]",
        ),
    ).tool("add")!!

    @Test
    fun `turns typed text into arguments`() {
        val arguments = tool.argumentsFrom(mapOf("note" to "12", "value" to " 1.5 ", "count" to ""))
        assertEquals(mapOf("note" to JsonPrimitive("12"), "value" to JsonPrimitive(1.5)), arguments.toMap())
        assertEquals("whole numbers stay whole", "45", "${tool.argumentsFrom(mapOf("value" to "45"))["value"]}")
    }

    @Test
    fun `explains a wrong value`() {
        val refusal = assertThrows(Refusal::class.java) { tool.argumentsFrom(mapOf("count" to "two")) }
        assertEquals("\"count\" must be a whole number.", refusal.message)
    }
}
