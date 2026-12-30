package dev.miniapp.harness

import org.junit.Assert.assertEquals
import org.junit.Test

class YesOrNoTest {
    private val inputs =
        json(
            """{"properties": {"name": {"type": "string"}, "sail_colour": {"type": "string"}, "sold": {"type": "boolean"}, "wooden": {"type": "boolean"}},
        "required": ["name"]}""",
        )
    private fun checked(tool: String, said: String, values: String): Pair<String, Int> {
        val fine = Checks.yesOrNo.check(
            Call("boats/$tool", json(values)),
            Situation(
                said,
                listOf(Turn.Person(said)),
                listOf(AgentTool("boats/$tool", "Boats", "", inputs, true)),
                emptyList(),
            ),
        ) as Checked.Fine
        return fine.call.values.toString() to fine.repairs.size
    }

    @Test fun `the name of a yes or no field in a field for text becomes a yes`() {
        assertEquals(
            """{"_id":"a","sold":true}""" to 1,
            checked("change-boat", "Mark the Heron as sold", """{"_id": "a", "sail_colour": "sold"}"""),
        )
        // The person speaks of that field, or the value is an ordinary one.
        assertEquals(
            0,
            checked(
                "change-boat",
                "Set the sail colour of the Heron to sold",
                """{"_id": "a", "sail_colour": "sold"}""",
            ).second,
        )
        assertEquals(0, checked("change-boat", "The Heron is red now", """{"_id": "a", "sail_colour": "red"}""").second)
        assertEquals(
            "a name isn't lost",
            0,
            checked("add-boat", "Add the boat Wooden", """{"name": "wooden"}""").second,
        )
    }

    @Test fun `a no that nobody said is left out of something new`() {
        assertEquals(
            """{"name":"Heron"}""" to 1,
            checked("add-boat", "Add the boat Heron", """{"name": "Heron", "sold": false}"""),
        )
        assertEquals(
            0,
            checked("add-boat", "Add the boat Heron, not sold", """{"name": "Heron", "sold": false}""").second,
        )
        assertEquals(
            "a change may say no",
            0,
            checked("change-boat", "The sale of the Heron fell through", """{"_id": "a", "sold": false}""").second,
        )
    }
}
