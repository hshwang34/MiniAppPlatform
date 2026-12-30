package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Choice
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private val said = BuilderEvent.Said(1, Step.DESCRIBED, BuilderEvent.Speaker.PERSON, "My year\nas a picture")
    private val question = BuilderEvent.Question(
        3,
        Step.BUILDING,
        "Too small",
        "What now?",
        null,
        listOf(Choice("fix-1", "Try again")),
    )

    private fun project(vararg events: BuilderEvent) =
        events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) }

    private fun file(version: Int) = BuilderEvent.Ready(
        9 + version,
        Step.READY,
        "Year",
        "a.b",
        version,
        BuilderEvent.PackageFile("f_1", "a", 1, "00"),
        false,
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
    fun `an app like it waits for the person, and words answer it too`() {
        val similar = BuilderEvent.Similar(
            3,
            Step.DESIGNING,
            listOf(BuilderEvent.SimilarApp("a.b", "Year wall", "A year", "Same", "Different")),
            listOf(Choice(BuilderEvent.Similar.FRESH, "Start fresh")),
        )
        val waiting = project(said, similar)
        assertEquals(similar, Conversation(waiting).open)
        assertTrue(Conversation(waiting).canWrite)
        assertEquals("Found an app like yours", waiting.status)
        assertNull(Conversation(waiting.receive(BuilderEvent.Answered(4, Step.DESIGNING, 3, null))).open)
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

    private fun preview(id: Int, version: Int) = BuilderEvent.Preview(
        id, Step.PREVIEW, "Year", version, emptyList(), emptyList(), emptyList(), false, emptyList(),
    )

    @Test
    fun `only the draft that was approved on this phone can be installed`() {
        val project = project(said, preview(3, version = 2), file(2))
        // The builder saying that it is ready is not an approval.
        assertFalse(project.allows(file(2)))
        val approved = project.copy(approved = setOf(3))
        assertTrue(approved.allows(file(2)))
        assertFalse(approved.allows(file(3)))
        // The same version, shown again with other contents, or because signing failed.
        val again = project(said, preview(3, version = 2), preview(5, version = 2), file(2)).copy(approved = setOf(3))
        assertFalse(again.allows(file(2)))
        assertTrue(again.copy(approved = setOf(3, 5)).allows(file(2)))
        // A change to another app than the one from this conversation.
        val other = InstalledApp("c.d", "Other", 1)
        assertFalse(approved.copy(installed = other).allows(file(2)))
        assertTrue(approved.copy(installed = other.copy(packageId = "a.b")).allows(file(2)))
    }

    @Test
    fun `what is on the phone is what the platform says`() {
        val one = InstalledApp("a.b", "Year", 1)
        val project = project(said).copy(installed = one)
        assertEquals(one.copy(version = 2), project.withInstalled(mapOf("a.b" to one.copy(version = 2))).installed)
        assertNull(project.withInstalled(mapOf("a.b" to null)).installed)
        // Not asked about, so nothing is known.
        assertEquals(one, project.withInstalled(emptyMap()).installed)
        // An app from elsewhere is not this project's.
        assertNull(project(said).withInstalled(mapOf("a.b" to one)).installed)
    }

    @Test
    fun `an install that finished while Studio was gone is recognised, and only that one`() {
        val project = project(said).copy(handedOver = HandedOver("a.b", 2))
        val old = InstalledApp("a.b", "Year", 1)
        assertNull(project.withInstalled(mapOf("a.b" to old)).installed)
        val arrived = project.withInstalled(mapOf("a.b" to old.copy(version = 2)))
        assertEquals(2, arrived.installed?.version)
        assertNull(arrived.handedOver)
    }

    @Test
    fun `what a stand-in wrote stays marked after real AI takes over`() {
        val project = project().copy(scripted = true).receive(said).copy(scripted = false).receive(question)
        assertEquals(1, project.scriptedUpTo)
    }

    @Test
    fun `an older choice never opens again`() {
        val conversation = Conversation(
            project(said, question, question.copy(id = 4), BuilderEvent.Answered(5, Step.STOPPED, 4, null)),
        )
        assertNull(conversation.open)
    }

    @Test
    fun `a preview that opens again after failed signing says so`() {
        fun failed(choice: String?, version: Int) = Conversation(
            project(said, preview(3, 1), BuilderEvent.Answered(4, Step.APPROVED, 3, choice), preview(5, version)),
        ).items.filterIsInstance<ChatItem.FromBuilder>().map { it.signingFailed }
        assertEquals(listOf(false, true), failed("approve", 1))
        // Closed by a message, or a later version.
        assertEquals(listOf(false, false), failed(null, 1))
        assertEquals(listOf(false, false), failed("approve", 2))
    }

    @Test
    fun `a build shows the steps that were reported, in order, and nothing else`() {
        val answered = BuilderEvent.Answered(2, Step.BUILDING, 1, "build")
        val writing = BuilderEvent.Progress(3, Step.BUILDING, "Writing")
        val checking = BuilderEvent.Progress(4, Step.BUILDING, "Checking")
        val fixing = BuilderEvent.Progress(6, Step.BUILDING, "Fixing")

        val started = Conversation(project(said, answered))
        assertTrue(started.isBuilding)
        assertEquals("Working", started.working)
        assertEquals(emptyList<String>(), started.finished)

        val first = Conversation(project(said, answered, writing))
        assertEquals("Writing", first.working)
        assertEquals(emptyList<String>(), first.finished)

        // The same line twice is one step. What isn't progress leaves the list as it is.
        val later =
            project(
                said,
                answered,
                writing,
                writing.copy(id = 4),
                checking.copy(id = 5),
                BuilderEvent.Unknown(6, Step.BUILDING),
                fixing.copy(id = 7),
            )
        assertEquals(listOf("Writing", "Checking", "Fixing"), later.steps)
        assertEquals("Fixing", Conversation(later).working)
        assertEquals(listOf("Writing", "Checking"), Conversation(later).finished)

        // While it is being stopped, the step that was going on is not called finished.
        val stopping = Conversation(later.copy(outbox = listOf(Outgoing("request-1", Action.Cancel))))
        assertEquals("Stopping", stopping.working)
        assertEquals(listOf("Writing", "Checking"), stopping.finished)
    }

    @Test
    fun `the steps of one stretch of work never show in the next`() {
        val writing = BuilderEvent.Progress(2, Step.BUILDING, "Writing")
        val checking = BuilderEvent.Progress(3, Step.BUILDING, "Checking")
        val asked = project(said, writing, checking, question.copy(id = 4))
        assertEquals(emptyList<String>(), asked.steps)
        assertEquals(emptyList<String>(), Conversation(asked).finished)

        val goesOn =
            asked.receive(BuilderEvent.Answered(5, Step.BUILDING, 4, "fix-1")).receive(
                BuilderEvent.Progress(6, Step.BUILDING, "Fixing"),
            )
        assertEquals(listOf("Fixing"), goesOn.steps)
        assertEquals(emptyList<String>(), Conversation(goesOn).finished)

        val ends = listOf(preview(7, version = 1), file(1), BuilderEvent.Stopped(7, Step.STOPPED, text = "I stopped."))
        for (end in ends) {
            assertEquals(emptyList<String>(), goesOn.receive(end).steps)
        }
    }

    @Test
    fun `how long a build takes is known only for one that was asked for here, and only while it goes on`() {
        val building = project(said, BuilderEvent.Progress(2, Step.BUILDING, "Writing"))
        assertNull(Conversation(building).buildStarted)
        assertEquals(1_000L, Conversation(building.copy(buildStarted = 1_000)).buildStarted)
        // Not while something else is going on.
        assertNull(Conversation(project(said).copy(buildStarted = 1_000)).buildStarted)
        val ends = listOf(preview(3, version = 1), file(1), BuilderEvent.Stopped(3, Step.STOPPED, text = "I stopped."))
        for (end in ends) {
            assertNull(building.copy(buildStarted = 1_000).receive(end).buildStarted)
        }
    }

    @Test
    fun `signing can't be stopped`() {
        val signing =
            Conversation(project(said, preview(3, version = 1), BuilderEvent.Answered(4, Step.APPROVED, 3, "approve")))
        assertEquals("Working", signing.working)
        assertFalse(signing.canStop)
    }

    @Test
    fun `counts every photo of the conversation`() {
        val picture = Picture("f_1", 1, 1, "Photo 1")
        val project = project(said.copy(photos = listOf(picture, picture))).copy(
            draft = Draft("", listOf("a")),
            outbox = listOf(Outgoing("request-1", Action.Say("More", listOf("b", "c")))),
        )
        assertEquals(5, Conversation(project).photos)
        // Pictures from the builder take none of the person's places.
        val shown = said.copy(id = 99, from = BuilderEvent.Speaker.AGENT, photos = listOf(picture))
        assertEquals(5, Conversation(project.copy(events = project.events + shown)).photos)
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
        val installed = ready.copy(installed = InstalledApp("a.b", "Checked name", 1))
        assertEquals("Installed", installed.status)
        assertEquals("Checked name", installed.title)
    }

    @Test
    fun `a chat has one name, the app's as soon as it has one`() {
        assertEquals("New app", Project("key").title)
        val words = project(said).copy(firstWords = "A list of small habits that I can tick off every single evening")
        assertEquals("the first words, cut to one line", "A list of small habits that I can tick o…", words.title)
        // A drawing alone names nothing yet.
        val draft =
            BuilderEvent.Draft(2, Step.DESIGNING, "v1", name = "Habit year", description = "", screens = emptyList())
        assertEquals("My year", project(said, draft).copy(firstWords = "My year").title)
        val proposal =
            BuilderEvent.Proposal(
                3, Step.DESIGNING, "v1", "Habit\nyear", "A year of habits.",
                emptyList(), emptyList(), emptyList(), emptyList(),
            )
        assertEquals(
            "the name from the check before the build",
            "Habit year",
            project(said, draft, proposal).copy(firstWords = "My year").title,
        )
        val ready = project(said, file(1)).copy(firstWords = "My year")
        assertEquals("Year", ready.title)
        assertEquals(
            "the platform's checked name comes first",
            "Checked name",
            ready.copy(installed = InstalledApp("a.b", "Checked name", 1)).title,
        )
    }

    @Test
    fun `an app that is on the phone from somewhere else has nothing to install, in the list too`() {
        val ready = project(said, file(1))
        val same = ready.copy(elsewhere = InstalledApp("a.b", "Year", 1))
        assertEquals("Already on this phone", same.status)
        assertEquals(InstalledApp("a.b", "Year", 1), same.alreadyThere(file(1)))
        assertFalse("nothing waits for the person", same.isUnderWay)
        assertEquals("Already on this phone", ready.copy(elsewhere = InstalledApp("a.b", "Year", 3)).status)
        // An older one can be replaced, and another app is no reason at all.
        assertEquals("Ready to install", ready.copy(elsewhere = InstalledApp("a.b", "Year", 0)).status)
        assertEquals("Ready to install", ready.copy(elsewhere = InstalledApp("c.d", "Other", 1)).status)
        // What the platform says now counts: removed there, it can be installed from here again.
        assertEquals("Ready to install", same.withInstalled(mapOf("a.b" to null)).status)
        assertEquals(
            "the platform wasn't asked about it",
            "Already on this phone",
            same.withInstalled(emptyMap()).status,
        )
        val installed =
            same.copy(handedOver = HandedOver("a.b", 2)).withInstalled(mapOf("a.b" to InstalledApp("a.b", "Year", 2)))
        assertNull("this chat's own version arrived", installed.elsewhere)
    }

    @Test
    fun `home shows the newest app that was never finished`() {
        val making = project(said).copy(key = "making", firstWords = "Plant check")
        val ready = project(said, file(1)).copy(key = "ready", firstWords = "Removed from home later")
        val installed = making.copy(key = "installed", installed = InstalledApp("a.b", "Shelf", 1))
        assertEquals(
            Unfinished("making", "Plant check"),
            listOf(installed, ready, making, making.copy(key = "older")).unfinished(),
        )
        assertEquals(null, listOf(installed, ready).unfinished())
        assertEquals(null, emptyList<Project>().unfinished())
    }

    @Test
    fun `asking for Make again leaves a chat that is under way, and no other`() {
        assertTrue("nothing sent yet", Project("key").isUnderWay)
        assertTrue("being made", project(said).isUnderWay)
        assertTrue("waits for an answer", project(said, question).isUnderWay)
        val ready = project(said, file(1))
        assertTrue("waits for its install", ready.isUnderWay)
        val installed = ready.copy(installed = InstalledApp("a.b", "Checked name", 1))
        assertFalse("finished and installed", installed.isUnderWay)
        assertTrue("words for a change are written", installed.copy(draft = Draft("Larger squares")).isUnderWay)
        assertTrue("a change is being made", installed.receive(said.copy(id = 20)).isUnderWay)
        assertFalse("the computer no longer has it", project(said).copy(gone = true).isUnderWay)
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
