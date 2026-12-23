package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Choice
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private val said = BuilderEvent.Said(1, Step.DESCRIBED, BuilderEvent.Speaker.PERSON, "My year\nas a picture")
    private val question = BuilderEvent.Question(
        3, Step.BUILDING, "Too small", "What now?", null, listOf(Choice("fix-1", "Try again")),
    )

    private fun project(vararg events: BuilderEvent) =
        events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) }

    private fun file(version: Int) = BuilderEvent.Ready(
        9 + version, Step.READY, "Year", "a.b", version,
        BuilderEvent.PackageFile("f_1", "a", 1, "00"), false,
    )

    @Test
    fun `only the newest progress is kept, and only while it matters`() {
        val one = BuilderEvent.Progress(2, Step.BUILDING, "Writing")
        val two = BuilderEvent.Progress(3, Step.BUILDING, "Checking")
        val working = Conversation(project(said, one, two))
        assertEquals("Checking", working.working)
        assertTrue(working.canStop)
        assertFalse(working.canWrite)
        assertEquals(1, working.items.size)
    }

    @Test
    fun `an open question waits for the person`() {
        val waiting = Conversation(project(said, question))
        assertEquals(question, waiting.open)
        assertNull(waiting.working)
        assertTrue(waiting.canWrite)
    }

    @Test
    fun `a choice closes at once, before the builder confirms it`() {
        val project = project(said, question)
        val sent = project.copy(outbox = listOf(Outgoing("request-1", Action.Choose(3, "fix-1"))))
        val sending = Conversation(sent)
        assertNull(sending.open)
        assertEquals("Sending", sending.working)
        assertEquals("fix-1", (sending.items.last() as ChatItem.FromBuilder).chosen)

        val confirmed = Conversation(project.receive(BuilderEvent.Answered(4, Step.BUILDING, 3, "fix-1")))
        assertNull(confirmed.open)
        assertEquals("Working", confirmed.working)
    }

    @Test
    fun `an app from elsewhere is known as such until the person installs over it`() {
        val project = project(said)
        assertTrue(project.isFromElsewhere(checked(1, replaces = "app-1")))
        assertFalse(project.isFromElsewhere(checked(1)))
        assertFalse(project.copy(installTapped = true).isFromElsewhere(checked(1, replaces = "app-1")))
    }

    private fun preview(id: Int, version: Int) = BuilderEvent.Preview(
        id, Step.PREVIEW, "Year", version, emptyList(), emptyList(), emptyList(), false, emptyList(),
    )

    private fun checked(version: Int, replaces: String? = null, id: String = "a.b") =
        CheckedApp(id, "Year", version, emptyList(), emptyList(), replaces) { error("Not in this test") }

    @Test
    fun `only the version that was approved on this phone can be installed`() {
        val project = project(said, preview(3, version = 2), file(2))
        // The builder saying that it is ready is not an approval.
        assertFalse(project.allows(checked(2), file(2)))
        val approved = project.copy(approved = setOf(3))
        assertTrue(approved.allows(checked(2), file(2)))
        assertFalse(approved.allows(checked(3), file(3)))
        assertFalse(approved.allows(checked(3), file(2)))
        assertFalse(approved.allows(checked(2, id = "c.d"), file(2)))
        // The same version, shown again with other contents.
        val again = project(said, preview(3, version = 2), preview(5, version = 2), file(2)).copy(approved = setOf(3))
        assertFalse(again.allows(checked(2), file(2)))
        assertTrue(again.copy(approved = setOf(3, 5)).allows(checked(2), file(2)))
    }

    @Test
    fun `a change can only replace the app from the same conversation`() {
        val project = project(said, preview(3, version = 2)).copy(approved = setOf(3), installed = Installed("app-1", "Year", 1))
        assertTrue(project.allows(checked(2, replaces = "app-1"), file(2)))
        assertFalse(project.allows(checked(2, replaces = "app-2"), file(2)))
        // Removed from the phone since, so there is nothing to replace.
        assertTrue(project.allows(checked(2), file(2)))
    }

    @Test
    fun `an older choice never opens again`() {
        val conversation = Conversation(
            project(said, question, question.copy(id = 4), BuilderEvent.Answered(5, Step.STOPPED, 4, null)),
        )
        assertNull(conversation.open)
    }

    @Test
    fun `a sent message is not shown twice`() {
        val item = Outgoing("request-1", Action.Say("My year"), shownBy = 1)
        val project = Project("key", serverId = "p_1", outbox = listOf(item))
        assertTrue((Conversation(project).items.single() as ChatItem.FromPerson).sending)
        assertFalse((Conversation(project.receive(said)).items.single() as ChatItem.FromPerson).sending)
    }

    @Test
    fun `only the newest version can be installed`() {
        val ready = Conversation(project(said, file(1), file(2))).items.filterIsInstance<ChatItem.FromBuilder>()
        assertEquals(listOf(false, true), ready.map { it.newest })
    }

    @Test
    fun `the status says what comes next`() {
        assertEquals("Has a question for you", project(said, question).status)
        val ready = project(said, file(1))
        assertEquals("Ready to install", ready.status)
        val installed = ready.copy(installed = Installed("id", "Checked name", 1))
        assertEquals("Installed. Open to change it", installed.status)
        assertEquals("Checked name", installed.title)
        assertEquals("My year", project(said).copy(firstWords = "My year").title)
        // The builder's name for a draft never stands in the title.
        assertEquals("New app", ready.title)
    }

    @Test
    fun `text from the builder hides nothing`() {
        assertEquals("Pay⟦U+202E⟧now", plain("Pay\u202Enow"))
        assertEquals("<b>One</b>\nTwo", plain("<b>One</b>\r\nTwo  \n"))
        assertEquals("One Two", plainLine("One\n\nTwo"))
        assertEquals("aaa…", plain("a".repeat(10), 3))
        assertTrue(plain("a\n".repeat(500)).lines().size <= 61)
    }
}
