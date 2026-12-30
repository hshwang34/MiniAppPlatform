package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Choice
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Test

/** The message field says what the next words will be about. */
class HintTest {
    private val said = BuilderEvent.Said(1, Step.DESIGNING, BuilderEvent.Speaker.PERSON, "A year in days")
    private val drafts = listOf("v1", "v2").mapIndexed { i, version ->
        BuilderEvent.Draft(
            id = 2 + i,
            version = version,
            name = "Year",
            description = "A year in days.",
            screens = listOf(
                BuilderEvent.DraftScreen(
                    "year",
                    "Your year",
                    Picture("f_$version", 390, 844, "The year"),
                    listOf(BuilderEvent.DraftPart("p1", 10, 10, 100, 40)),
                ),
            ),
        )
    }

    private fun conversation(vararg events: BuilderEvent) =
        Conversation(events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) })

    @Test
    fun `an empty chat asks for an app`() = assertEquals(START_HINT, hintFor(conversation(), null))

    @Test
    fun `a part comes before the drawing it is in, and an older drawing is named`() {
        val chat = conversation(said, *drafts.toTypedArray())
        assertEquals("Say what to change about it", hintFor(chat, shown(drafts, "v1", "year", "p1")))
        assertEquals("Say what to change in drawing 1", hintFor(chat, shown(drafts, "v1", "year", null)))
    }

    @Test
    fun `a question can be answered in other words`() {
        val similar = BuilderEvent.Similar(
            3,
            Step.DESIGNING,
            listOf(BuilderEvent.SimilarApp("a.b", "Year wall", "A year", "Same", "Different")),
            listOf(Choice(BuilderEvent.Similar.FRESH, "Start fresh")),
        )
        assertEquals("Or say what yours should do", hintFor(conversation(said, similar), null))
    }
}
