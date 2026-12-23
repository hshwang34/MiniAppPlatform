package dev.miniapp.harness

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptedModelTest {
    private val tools = listOf(addWalk, findWalk)
    private fun read(text: String) = CallReader.read(text, tools)

    private fun call(vararg values: Pair<String, String>) = "<tool_call>\n<function=walks__add-walk>\n" +
        values.joinToString("") { (name, value) -> "<parameter=$name>\n$value\n</parameter>\n" } + "</function>\n</tool_call>"

    @Test fun `a call gets values of the right type`() = assertEquals(
        listOf(Call("walks/add-walk", json("""{"km": 5, "alone": true, "note": "5 & 6"}"""))),
        read(call("km" to "5", "alone" to "True", "note" to "5 &amp; 6")).calls,
    )

    @Test fun `a value of the wrong type stays a text, for the checks`() {
        val values = read(call("km" to "five km", "minutes" to "ten")).calls.single().values
        assertEquals(JsonPrimitive("five km"), values["km"])
        assertEquals(JsonPrimitive("ten"), values["minutes"])
        assertEquals(JsonNull, read(call("km" to "null")).calls.single().values["km"])
    }

    @Test fun `words stay words, without the thinking`() {
        assertEquals(ModelReply("Which walk?", emptyList()), read("Hm, two walks.</think>\nWhich walk?"))
    }

    @Test fun `several calls keep their order`() =
        assertEquals(2, read(call("km" to "1") + "\n" + call("km" to "2")).calls.size)

    @Test fun `half a call can't run and isn't shown as words`() {
        val reply = read("<tool_call>\n<function=walks__add-walk>\n<parameter=km>\n5")
        assertEquals("", reply.text)
        val situation = Situation("5 km", listOf(Turn.Person("5 km")), tools, emptyList())
        assertTrue(Checks.knownTool.check(reply.calls.single(), situation) is Checked.Wrong)
    }

    @Test fun `with half a call nothing of the answer runs`() {
        val half = "<function=walks__add-walk>\n<parameter=km>\n5"
        for (text in listOf(call("km" to "1") + half, half + call("km" to "1")))
            assertEquals(listOf(""), read(text).calls.map { it.tool })
    }

    @Test fun `a call that was only thought about never runs`() {
        assertEquals(ModelReply("How far?", emptyList()), read(call("km" to "1") + "</think>How far?"))
        assertEquals(listOf(""), read("<think>" + call("km" to "1")).calls.map { it.tool })
        assertEquals(1, read(call("km" to "1") + "</think>" + call("km" to "2")).calls.size)
    }

    @Test fun `a correction is added to what the person said`() {
        val request = ModelRequest(listOf(Turn.Person("Walked 5 km")), tools, listOf("\"Sunday\" is 2025-03-09."), "km is wrong.")
        val prompt = Prompts.of(request, "Today is Wednesday.")
        assertTrue(prompt.system.endsWith("Today is Wednesday.\n\"Sunday\" is 2025-03-09."))
        assertEquals("Walked 5 km\n\n(Your last answer could not be used: km is wrong.)", (prompt.last.jsonObject["content"] as JsonPrimitive).content)
        assertEquals(0, prompt.messages.size)
    }
}
