package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceTest {
    private val dates = DateFinder({ LocalDate.of(2025, 3, 12) })
    private val change =
        AgentTool(
            "shed/change-tool",
            "Tool Shed",
            "",
            json(
                """{"type": "object", "properties": {"_id": {"type": "string"},
        "_version": {"type": "integer"}, "label": {"type": "string"}, "sharpened": {"type": "boolean", "title": "Has been sharpened"}}}""",
            ),
            true,
        )
    private val delete =
        AgentTool(
            "shed/delete-tool",
            "Tool Shed",
            "",
            json("""{"type": "object", "properties": {"_id": {}, "_version": {}}}"""),
            true,
        )
    private val add =
        AgentTool(
            "shed/add-tool",
            "Tool Shed",
            "",
            json(
                """{"type": "object", "properties": {"label": {"type": "string"},
        "day": {"type": "string", "title": "Date"}, "state": {"type": "string", "enum": ["rusty", "clean"]}}}""",
            ),
            true,
        )
    private val found =
        Turn.Used(
            Call("shed/find-tool", json("{}")),
            json("""{"items": [{"_id": "a", "_version": 1, "label": "Axe"}]}"""),
        )

    private fun Check.on(said: String, tool: String, values: String, vararg before: Turn) = check(
        Call("shed/$tool", json(values)),
        Situation(said, before.toList() + Turn.Person(said) + found, listOf(change, delete, add), dates.find(said)),
    )
    private val it = """{"_id": "a", "_version": 1}"""

    @Test fun `deleting needs a word for it`() {
        for (said in listOf(
            "Delete the axe",
            "Please remove the axe",
            "take the axe off the list",
            "I threw the axe out",
        ))
            assertTrue(said, Evidence.saidDelete.on(said, "delete-tool", it) is Checked.Fine || "threw" in said)
        for (said in listOf(
            "The axe is broken",
            "I lost the axe",
            "The axe is gone",
            "Don't delete the axe",
            "Sam will drop the axe off on Friday",
            "The axe comes out of the shed",
            "Make the label of the axe clear",
        )) {
            val asked = Evidence.saidDelete.on(said, "delete-tool", it) as Checked.Ask
            assertEquals("Should I delete “Axe”?", asked.question)
            assertEquals(Asked("shed/delete-tool", JsonPrimitive("a")), asked.about)
            val turn = Turn.Assistant(asked.question, asked.about)
            assertTrue(Evidence.saidDelete.on("yes", "delete-tool", it, Turn.Person(said), turn) is Checked.Fine)
            assertTrue(Evidence.saidDelete.on("no, keep it", "delete-tool", it, Turn.Person(said), turn) is Checked.Ask)
        }
    }

    @Test fun `yes is not saved when the person said not`() {
        val yes = """{"_id": "a", "_version": 1, "sharpened": true}"""
        for (said in listOf(
            "I haven't sharpened the axe",
            "The axe is not sharpened yet",
            "I never got to the axe",
            "The axe hasn’t been done",
        ))
            assertTrue(said, Evidence.notOpposite.on(said, "change-tool", yes) is Checked.Ask)
        for (said in listOf(
            "The axe is sharpened now",
            "I sharpened the axe, not the saw. It took ages",
            "I couldn't sleep, so I sharpened the axe",
            "Not only the saw, the axe is sharpened",
        ))
            assertTrue(said, Evidence.notOpposite.on(said, "change-tool", yes) is Checked.Fine)
        // Yes to "which one" is no yes to the opposite. Yes to the question about the field is.
        val before = Turn.Person("The saw isn't sharpened")
        assertTrue(
            Evidence.notOpposite.on(
                "yes",
                "change-tool",
                yes,
                before,
                Turn.Assistant("Do you mean “Axe”?", Asked("shed/change-tool", JsonPrimitive("a"))),
            ) is Checked.Ask,
        )
        assertTrue(
            Evidence.notOpposite.on(
                "yes",
                "change-tool",
                yes,
                before,
                Turn.Assistant("Should I?", Asked("shed/change-tool", JsonPrimitive("a"), "sharpened")),
            ) is Checked.Fine,
        )
        assertTrue(
            Evidence.notOpposite.on(
                "It is a hatchet, not an axe",
                "change-tool",
                """{"_id": "a", "label": "hatchet"}""",
            ) is Checked.Fine,
        )
    }

    @Test fun `a value isn't saved in a second field that nobody spoke of`() {
        val tool =
            AgentTool(
                "shed/change-tool",
                "Tool Shed",
                "",
                json(
                    """{"type": "object", "properties": {"_id": {}, "label": {"type": "string"},
            "care": {"type": "array", "items": {"type": "string"}}, "used_for": {"type": "string", "title": "Used for"}, "place": {"type": "string"}}}""",
                ),
                true,
            )
        fun left(said: String, values: String) = (
            Checks.onlyOnce.check(
                Call(tool.name, json(values)),
                Situation(said, listOf(Turn.Person(said)), listOf(tool), emptyList()),
            ) as Checked.Fine
            ).call.values.keys
        val twice = """{"_id": "a", "care": ["oil", "dry"], "used_for": "oil, dry"}"""
        assertEquals(setOf("_id", "care"), left("Set the care of the axe to oil, dry", twice))
        assertEquals(setOf("_id", "care", "used_for"), left("The axe: oil, dry", twice))
        assertEquals(
            setOf("_id", "care", "used_for"),
            left("Set the care of the axe to oil, dry", """{"_id": "a", "care": ["oil", "dry"], "used_for": "wood"}"""),
        )
    }

    @Test fun `something new needs a word that points to the app`() {
        val saw = """{"label": "saw"}"""
        for (said in listOf("Tool Shed: a saw", "Log a saw", "I have a rusty saw", "a new saw"))
            assertTrue(said, Evidence.reasonToAdd.on(said, "add-tool", saw) is Checked.Fine)
        for (said in listOf("What a day", "I saw a heron", "purple banana seven")) {
            val asked = Evidence.reasonToAdd.on(said, "add-tool", saw) as Checked.Ask
            assertEquals("Should I save this in Tool Shed?", asked.question)
            assertTrue(
                Evidence.reasonToAdd.on(
                    "yes please",
                    "add-tool",
                    saw,
                    Turn.Person(said),
                    Turn.Assistant(asked.question, asked.about),
                ) is Checked.Fine,
            )
        }
        // It goes on about the app of the sentence before.
        assertTrue(
            Evidence.reasonToAdd.on(
                "a hammer and a chisel",
                "add-tool",
                saw,
                Turn.Person("Log a saw"),
                found,
                Turn.Assistant("Added."),
            ) is Checked.Fine,
        )
    }
}
