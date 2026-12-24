package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private var now = 0L
    private val requests = mutableListOf<ModelRequest>()
    private val conversation = Conversation(
        Agent(
            model = { requests += it; ModelReply("Fine ${requests.size}.", emptyList()) },
            finder = { _, _ -> listOf(findWalk) }, runner = { _, _ -> error("Nothing runs") },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
        ),
        clock = { now }, exchanges = 2,
    )

    private fun said() = requests.last().talk.filterIsInstance<Turn.Person>().map { it.said }

    @Test fun `it remembers the last exchanges, oldest first out`() = runTest {
        for (text in listOf("One", "Two", "Three", "Four")) conversation.say(text)
        assertEquals(listOf("Two", "Three", "Four"), said())
        assertEquals("Fine 3.", (requests.last().talk[3] as Turn.Assistant).said)
    }

    @Test fun `it forgets after a pause`() = runTest {
        conversation.say("One")
        now += 10 * 60_000 - 1
        conversation.say("Two")
        assertEquals(listOf("One", "Two"), said())
        now += 10 * 60_000
        conversation.say("Three")
        assertEquals(listOf("Three"), said())
    }

    @Test fun `long conversations and results are cut to fit, newest last`() {
        val items = (1..40).joinToString(",") { """{"_id": "w$it", "_version": 1, "note": "${"x".repeat(50)}"}""" }
        val used = Turn.Used(Call("walks/find-walk", json("{}")), json("""{"found": 40, "items": [$items]}"""))
        val request = ModelRequest(listOf(Turn.Person("Old"), Turn.Assistant("y".repeat(3_000)), Turn.Person("New"), used), listOf(findWalk), emptyList(), null)
        val fitting = Room(4_000).fit(request)
        assertEquals(Turn.Person("New"), fitting.talk.first())
        val result = (fitting.talk.last() as Turn.Used).result!!
        assertTrue(result.getValue("items").jsonArray.size in 1..20)
        assertEquals("true", result.getValue("more").toString())
        assertEquals(request, Room(100_000).fit(request))
    }

    @Test fun `the model sees numbers, and code puts the ids back`() = runTest {
        val prompts = mutableListOf<Prompt>()
        val used = Turn.Used(Call("walks/find-walk", json("{}")), json(
            """{"items": [{"_id": "abc", "_version": 3, "km": 5}, {"_id": "def", "_version": 1, "km": 7}]}"""))
        fun model(item: String) = PromptedModel(
            { prompts += it; "<function=walks__change-walk><parameter=_item>$item</parameter><parameter=km>8</parameter></function>" }, { "Today" })
        val request = ModelRequest(listOf(Turn.Person("The 7 km one was 8"), used), listOf(changeWalk), emptyList(), null)
        assertEquals(json("""{"_id": "def", "_version": 1, "km": 8}"""), model("2").reply(request).calls.single().values)
        val prompt = prompts.single().let { "${it.tools} ${it.messages} ${it.last}" }
        assertFalse("def" in prompt || "_version" in prompt)
        // Made up: no such item, so the check for shown items stops it.
        val wrong = model("9").reply(request).calls.single()
        val situation = Situation("", request.talk, request.tools, emptyList())
        assertTrue(Checks.shownItem.check(wrong, situation) is Checked.Wrong)
    }

    @Test fun `a later version of an item counts`() {
        val old = Turn.Used(Call("walks/find-walk", json("{}")), json("""{"items": [{"_id": "abc", "_version": 1}]}"""))
        val new = Turn.Used(Call("walks/change-walk", json("{}")), json("""{"saved": [{"_id": "abc", "_version": 2}]}"""))
        val call = ItemNumbers(listOf(old, new)).fromModel(Call("walks/change-walk", json("""{"_item": 1}""")))
        assertEquals(json("""{"_id": "abc", "_version": 2}"""), call.values as JsonObject)
    }
}
