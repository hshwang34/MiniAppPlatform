package dev.miniapp.harness

import org.junit.Assert.assertEquals
import org.junit.Test

class ComparedTest {
    private fun search(vararg fields: Pair<String, String>) = AgentTool(
        "walks/find-walk",
        "Walks",
        "",
        json(
            """{"type": "object", "properties": {${
                fields.joinToString { (name, type) ->
                    listOf(name, "$name-min", "$name-max").joinToString { "\"$it\": {\"type\": \"$type\"}" }
                }}}}""",
        ),
        false,
    )
    private val oneNumber = search("km" to "integer")
    private val twoNumbers = search("km" to "number", "minutes" to "integer")

    private fun check(said: String, values: String, tool: AgentTool = oneNumber) = (
        Compared.check(
            Call(tool.name, json(values)),
            Situation(said, listOf(Turn.Person(said)), listOf(tool), emptyList()),
        ) as Checked.Fine
        ).call.values

    @Test fun `code reads the comparison`() {
        assertEquals(json("""{"km-min": 6}"""), check("Which walks were over 5 km?", """{"km": 5}"""))
        assertEquals(json("""{"km-min": 5}"""), check("Walks of at least five km", """{"km": 5}"""))
        assertEquals(json("""{"km-min": 5}"""), check("Walks of 5 or more", """{"km": 5}"""))
        assertEquals(json("""{"km-max": 4}"""), check("Walks shorter than 5 km", """{"km": 5}"""))
        assertEquals(json("""{"km-max": 5}"""), check("Walks of no more than 5 km", """{"km": 5}"""))
        assertEquals(json("""{"km-min": 3, "km-max": 8}"""), check("Walks between 3 and 8 km", """{"km": 3}"""))
    }

    @Test fun `a model that leaves the number out is helped only when one field can be meant`() {
        assertEquals(json("""{"km-min": 6}"""), check("Which walks were over 5 km?", "{}"))
        assertEquals(json("{}"), check("Which walks were over 5 km?", "{}", twoNumbers))
        assertEquals(
            json("""{"minutes-min": 31}"""),
            check("Walks longer than 30 minutes", """{"minutes": 30}""", twoNumbers),
        )
    }

    @Test fun `"a" is a number only when the model says so too`() {
        assertEquals(json("{}"), check("Show the walks from over a week ago", "{}"))
        assertEquals(json("{}"), check("Walks under a bridge", "{}"))
        assertEquals(json("""{"km-min": 2}"""), check("Walks longer than a km", """{"km": 1}"""))
    }

    @Test fun `a unit stays the one that the model gave`() {
        assertEquals(json("""{"km-min": 1.5}"""), check("Walks of at least 90 minutes", """{"km": 1.5}""", twoNumbers))
    }

    @Test fun `an exact number and a word that only looks like a comparison stay`() {
        assertEquals(json("""{"km": 5}"""), check("Which walk was 5 km?", """{"km": 5}"""))
        assertEquals(json("""{"km": 5}"""), check("The walk over the hill was 5 km", """{"km": 5}"""))
    }
}
