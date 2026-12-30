package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Choice
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The conversation that shapes an app, before anything is built. */
class DesignTest {
    private val picture = Picture("f_" + "0".repeat(32), 824, 1830, "A shelf")
    private val said = BuilderEvent.Said(1, Step.DESIGNING, BuilderEvent.Speaker.PERSON, "A shelf for my books")
    private val proposal = BuilderEvent.Proposal(
        4,
        Step.DESIGNING,
        "v1",
        "Books",
        "A shelf",
        choices = listOf(Choice("build", "Build it"), Choice("not-yet", "Not yet")),
    )

    private fun draft(id: Int, version: Int) = BuilderEvent.Draft(
        id,
        Step.DESIGNING,
        "v$version",
        name = "Books",
        description = "",
        screens = listOf(BuilderEvent.DraftScreen("shelf", "My shelf", picture)),
    )

    private fun talk(vararg events: BuilderEvent) =
        Conversation(events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) })

    @Test
    fun `finishing is offered only while there is a drawing and nothing to decide`() {
        assertFalse(talk(said).canFinish)
        assertTrue(talk(said, draft(2, 1)).canFinish)
        assertFalse("the check is open", talk(said, draft(2, 1), proposal).canFinish)
        assertTrue(
            "not yet",
            talk(said, draft(2, 1), proposal, BuilderEvent.Answered(5, Step.DESIGNING, 4, "not-yet")).canFinish,
        )
        assertFalse(
            "building",
            talk(said, draft(2, 1), proposal, BuilderEvent.Answered(5, Step.BUILDING, 4, "build")).canFinish,
        )
    }

    @Test
    fun `the status of a drawing says whether an app from it is already on the phone`() {
        val drawn =
            listOf(said, draft(2, 1), draft(3, 2)).fold(Project("key", serverId = "p_1")) { project, event ->
                project.receive(event)
            }
        assertEquals("Drawing 2. Not built yet", drawn.status)
        assertEquals(
            "Installed. Drawing 2 isn't built yet",
            drawn.copy(installed = InstalledApp("a.b", "Books", 1)).status,
        )
    }

    @Test
    fun `a stop doesn't take the drawing away`() {
        val stopped =
            talk(
                said,
                draft(2, 1),
                BuilderEvent.Stopped(3, Step.STOPPED, BuilderEvent.StopReason.CANCELLED, "You stopped this."),
            )
        assertTrue(stopped.canFinish)
        assertTrue(stopped.showsDraft)
        assertTrue(stopped.canWrite)
    }

    @Test
    fun `a drawing that is an app already can't be finished again`() {
        val ready =
            BuilderEvent.Ready(3, Step.READY, "Books", "a.b", 1, BuilderEvent.PackageFile("f_1", "a", 1, "00"), false)
        val stopped = BuilderEvent.Stopped(4, Step.STOPPED, BuilderEvent.StopReason.CANCELLED, "You stopped this.")
        assertFalse(talk(said, draft(2, 1), ready).canFinish)
        assertFalse(talk(said, draft(2, 1), ready, stopped).canFinish)
        assertTrue(talk(said, draft(2, 1), ready, stopped, draft(5, 2)).canFinish)
    }

    @Test
    fun `asking for the check is not shown as something the person said`() {
        val project =
            listOf(said, draft(2, 1)).fold(Project("key", serverId = "p_1")) { all, event -> all.receive(event) }
        val now = Conversation(project.copy(outbox = listOf(Outgoing("request-1", Action.AskToBuild("v1")))))
        assertEquals(1, now.items.count { it is ChatItem.FromPerson })
        assertEquals("Sending", now.working)
        assertFalse("a second tap does nothing", now.canFinish)
    }

    @Test
    fun `words about an older drawing say so`() {
        val project =
            listOf(said, draft(2, 1), draft(3, 2)).fold(Project("key", serverId = "p_1")) { all, event ->
                all.receive(event)
            }
        fun about(about: About): String? {
            val asked = project.copy(outbox = listOf(Outgoing("request-1", Action.Say("Bigger", about = about))))
            return (Conversation(asked).items.last() as ChatItem.FromPerson).about
        }
        assertNull(about(About("v2")))
        assertEquals("About drawing 1", about(About("v1")))
        assertEquals("About a part of My shelf in drawing 1", about(About("v1", "shelf", "p1")))
    }

    @Test
    fun `words from the platform are cleaned and cut`() {
        assertNull(handedWords("  \n "))
        assertEquals(500, handedWords("a".repeat(2_000))?.length)
        assertEquals(
            "a character that hides others is made visible",
            "Count my⟦U+202E⟧ tea",
            handedWords(" Count my\u202E tea "),
        )
    }

    @Test
    fun `an idea from the platform is put into a message field once`() {
        val installer = object : AppInstaller {
            override suspend fun installed(packageId: String): InstalledApp? = null
            override suspend fun install(app: FinishedApp): InstallOutcome = InstallOutcome.Declined
            override suspend fun open(packageId: String) = false
        }
        val studio = Studio(java.io.File("build/tmp/no-studio"), pairing = null, demo = null, installer)
        studio.suggest(" Count my water today. ")
        assertEquals("shown while it waits", "Count my water today.", studio.handed.value)
        assertEquals("Count my water today.", studio.takeHanded())
        assertNull("a second chat gets nothing", studio.takeHanded())
        assertNull(studio.handed.value)

        // It couldn't be kept where it was meant to go, so it waits again. Newer words are not replaced by it.
        studio.handBack("Count my water today.")
        assertEquals("Count my water today.", studio.handed.value)
        studio.suggest("My moods")
        studio.handBack("Count my water today.")
        assertEquals("My moods", studio.handed.value)

        // The person closed Studio without using it.
        studio.forgetSuggestion()
        assertNull(studio.takeHanded())
    }

    @Test
    fun `the demo knows which version it would build, and a real builder's is not guessed`() {
        val proposal =
            BuilderEvent.Proposal(
                3, Step.DESIGNING, "v1", "Practice year", "A year.",
                emptyList(), emptyList(), emptyList(), emptyList(),
            )
        val demo =
            listOf(said, draft(2, 1), proposal).fold(Project("key", serverId = "p_1", scripted = true)) { all, event ->
                all.receive(event)
            }
        assertEquals("the first build of a chat", 1, demoVersion(demo, proposal, onPhone = true))
        val ready =
            BuilderEvent.Ready(
                5,
                Step.READY,
                "Practice year",
                "a.b",
                1,
                BuilderEvent.PackageFile("f_1", "a", 1, "00"),
                false,
            )
        val again = proposal.copy(id = 6)
        assertEquals(
            "a change counts on from the version made here",
            2,
            demoVersion(demo.receive(ready).receive(again), again, onPhone = true),
        )
        assertNull("a computer's builder", demoVersion(demo, proposal, onPhone = false))
        assertNull(
            "real answers took over from the demo",
            demoVersion(demo.copy(scriptedUpTo = 2), proposal, onPhone = true),
        )
        // With version 1 on the phone, the first build would be refused as already there, and a change would not.
        val there = InstalledApp("a.b", "Practice year", 1)
        assertTrue(there.version >= demoVersion(demo, proposal, onPhone = true)!!)
        assertFalse(there.version >= demoVersion(demo.receive(ready).receive(again), again, onPhone = true)!!)
    }

    @Test
    fun `it is the person's turn only when the builder says so`() {
        val question =
            BuilderEvent.Ask(2, Step.DESIGNING, "What first?", listOf(Choice("a", "My books")), yourTurn = true)
        val picked = BuilderEvent.Answered(3, Step.DESIGNING, 2, "a")
        val words = BuilderEvent.Said(4, Step.DESIGNING, text = "Here is a first draft.")
        assertNull(talk(said, question).working)
        // Without the signal, the designer's own words or a drawing would look like the end of the answer.
        assertEquals("Thinking", talk(said, question, picked, words).working)
        assertEquals("Thinking", talk(said, question, picked, words, draft(5, 1)).working)
        assertFalse(talk(said, question, picked, words, draft(5, 1)).canFinish)
        val done = talk(said, question, picked, words, draft(5, 1).copy(yourTurn = true))
        assertTrue(done.canWrite && done.canFinish)
    }

    @Test
    fun `an answer that ends with something this phone doesn't know still ends`() {
        val first = said.copy(yourTurn = true)
        assertNull(
            talk(
                first,
                BuilderEvent.Progress(2, Step.BUILDING, "Working"),
                BuilderEvent.Unknown(3, Step.BUILDING, yourTurn = true),
            ).working,
        )
    }
}
