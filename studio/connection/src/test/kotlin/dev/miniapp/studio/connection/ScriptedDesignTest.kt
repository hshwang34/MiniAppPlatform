package dev.miniapp.studio.connection

import dev.miniapp.studio.connection.BuilderEvent.Answered
import dev.miniapp.studio.connection.BuilderEvent.Ask
import dev.miniapp.studio.connection.BuilderEvent.Draft
import dev.miniapp.studio.connection.BuilderEvent.Layouts
import dev.miniapp.studio.connection.BuilderEvent.Notes
import dev.miniapp.studio.connection.BuilderEvent.Preview
import dev.miniapp.studio.connection.BuilderEvent.Proposal
import dev.miniapp.studio.connection.BuilderEvent.Ready
import dev.miniapp.studio.connection.BuilderEvent.Said
import dev.miniapp.studio.connection.BuilderEvent.Stopped
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

/** The conversation that shapes an app, up to the build. */
class ScriptedDesignTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val limit: Timeout = Timeout.seconds(20)

    private val builder by lazy {
        ScriptedBuilder(folder.root, { "package $it".encodeToByteArray() }, designs = true)
    }
    private var requests = 0

    private fun id() = "request-${++requests}"

    /** Everything after [after], up to where it is the person's turn. */
    private suspend fun turn(project: String, after: Int) = builder.events(project, after).transformWhile {
        emit(it)
        it !is BuilderEvent.OpensChoice && it !is Ready && it !is Stopped && it !is Draft
    }.toList()

    private suspend fun choose(project: String, event: BuilderEvent, choice: String) =
        turn(project, builder.choose(project, id(), event.id, choice).lastEventId)

    private suspend fun say(project: String, text: String, about: About? = null) =
        turn(project, builder.say(project, id(), text, about = about).lastEventId)

    /** To the first draft. */
    private suspend fun drawn(text: String = "My year"): Pair<String, Draft> {
        val project = builder.start(id(), text).projectId
        val ask = turn(project, 0).last() as Ask
        val ideas = choose(project, ask, ask.choices.first().id).last() as Layouts
        return project to choose(project, ideas, "months").last() as Draft
    }

    private suspend fun propose(project: String, version: String? = null): Proposal {
        val at = builder.ready(project, id(), version).lastEventId
        return turn(project, at - 1).last() as Proposal
    }

    @Test
    fun `it says that it designs`() = runTest {
        assertTrue(builder.status().designs)
        assertTrue(!ScriptedBuilder(folder.root, { null }).status().designs)
    }

    @Test
    fun `from a sentence through a question and an idea to a draft, and nothing is built`() = runTest {
        val project = builder.start(id(), "My year").projectId
        val ask = turn(project, 0).last() as Ask
        val offered = choose(project, ask, "evening")
        assertEquals("Every evening", offered.filterIsInstance<Notes>().single().notes[1].text)
        val ideas = offered.last() as Layouts
        assertEquals(Step.DESIGNING, ideas.step)
        val draft = choose(project, ideas, "months").last() as Draft
        assertEquals("v1", draft.version)
        // Its own parts keep to the rules.
        assertEquals(draft.screens.map { it.parts.toSet() }, draft.safe().screens.map { it.parts.toSet() })
        assertEquals("v1", builder.project(project).draft)
        val all = turnAll(project)
        assertTrue(all.all { it.step == Step.DESIGNING })
        assertNull(builder.project(project).version)
    }

    private suspend fun turnAll(project: String): List<BuilderEvent> {
        val last = builder.project(project).lastEventId
        return builder.events(project, 0).transformWhile {
            emit(it)
            it.id < last
        }.toList()
    }

    @Test
    fun `an answer in the person's own words counts too`() = runTest {
        val project = builder.start(id(), "My year").projectId
        turn(project, 0)
        val offered = say(project, "On Sundays")
        assertEquals("On Sundays", offered.filterIsInstance<Notes>().single().notes[1].text)
        assertTrue(offered.last() is Layouts)
        // And a message instead of a pick asks for other ideas.
        assertTrue(say(project, "Something else").last() is Layouts)
    }

    @Test
    fun `a message about an older draft goes back to it`() = runTest {
        val (project, first) = drawn()
        val second = say(project, "Clearer").last() as Draft
        val third = say(project, "More room").last() as Draft
        assertEquals(listOf("v1", "v2"), listOf(second.from, third.from))
        val about = About(first.version, "year", "today")
        val back = say(project, "Not like that", about)
        assertEquals("v1", (back.last() as Draft).from)
        assertEquals("v4", builder.project(project).draft)
        // The first change again, so the same picture as before.
        assertEquals(second.screens.first().picture, (back.last() as Draft).screens.first().picture)
        assertNotEquals(third.screens.first().picture, second.screens.first().picture)
        assertEquals(about, turnAll(project).filterIsInstance<Said>().last().about)
        assertRefused(RefusedCode.BAD_REQUEST) { builder.say(project, id(), "x", about = About("v9")) }
    }

    @Test
    fun `saying ready builds nothing, and only build does`() = runTest {
        val (project, _) = drawn()
        val proposal = propose(project)
        assertEquals("v1", proposal.version)
        val at = builder.choose(project, id(), proposal.id, Proposal.NOT_YET).lastEventId
        assertEquals(at, builder.project(project).lastEventId)
        assertEquals(false, builder.project(project).running)

        val again = propose(project, "v1")
        val built = choose(project, again, Proposal.BUILD)
        assertEquals(setOf(Step.BUILDING, Step.PREVIEW), built.map { it.step }.toSet())
        val ready = choose(project, built.last(), Preview.APPROVE).last() as Ready
        assertEquals(1, ready.version)

        // A finished app is changed in the same way, and stays as it is meanwhile.
        val next = say(project, "Add a note").last() as Draft
        assertEquals("v2", next.version)
        assertEquals(1, builder.project(project).version)
        assertEquals(1, propose(project).changes.size)
    }

    @Test
    fun `without a draft it says why there is nothing to build`() = runTest {
        val project = builder.start(id(), "My year").projectId
        turn(project, 0)
        builder.ready(project, id())
        assertTrue(turnAll(project).last() is Said)
        assertTrue(turnAll(project).none { it is Proposal })
    }

    @Test
    fun `a message closes the check, and cancelling keeps the drafts`() = runTest {
        val (project, _) = drawn()
        val proposal = propose(project)
        val at = builder.say(project, id(), "Wait, larger").lastEventId
        assertRefused(RefusedCode.CHOICE_CLOSED) { builder.choose(project, id(), proposal.id, Proposal.BUILD) }
        assertNull(turnAll(project).filterIsInstance<Answered>().last().choice)
        builder.cancel(project, id())
        assertEquals("v1", builder.project(project).draft)
        assertTrue(say(project, "Go on").last() is Draft)
        assertTrue(at > proposal.id)
    }

    @Test
    fun `an impossible request offers the closest version`() = runTest {
        val project = builder.start(id(), "Use the camera to find the color").projectId
        val ask = turn(project, 0).last() as Ask
        assertTrue(choose(project, ask, "closest").last() is Ask)
        val other = builder.start(id(), "Use the camera").projectId
        assertTrue(choose(other, turn(other, 0).last(), "stop").last() is Stopped)
    }

    @Test
    fun `every picture of a draft is what it says`() = runTest {
        for (idea in listOf("columns", "months", "list")) {
            val project = builder.start(id(), "My year").projectId
            val ideas = say(project.also { turn(it, 0) }, "Daily").last() as Layouts
            var draft = choose(project, ideas, idea).last() as Draft
            repeat(5) {
                for (screen in draft.screens) {
                    val bytes = builder.file(screen.picture.fileId, PictureLimits.BYTES)
                    assertTrue(screen.picture.fits(bytes))
                    assertEquals(screen.picture.width, javax.imageio.ImageIO.read(bytes.inputStream()).width)
                }
                draft = say(project, "More").last() as Draft
            }
        }
    }

    private suspend fun assertRefused(code: RefusedCode, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: BuilderProblem.Refused) {
            assertEquals(code, e.code)
            return
        }
        fail("Expected $code")
    }
}
