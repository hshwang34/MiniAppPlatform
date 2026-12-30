package dev.miniapp.studio.connection

import dev.miniapp.studio.connection.BuilderEvent.Answered
import dev.miniapp.studio.connection.BuilderEvent.Layouts
import dev.miniapp.studio.connection.BuilderEvent.Plan
import dev.miniapp.studio.connection.BuilderEvent.Preview
import dev.miniapp.studio.connection.BuilderEvent.Question
import dev.miniapp.studio.connection.BuilderEvent.Ready
import dev.miniapp.studio.connection.BuilderEvent.Stopped
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

class ScriptedBuilderTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val limit: Timeout = Timeout.seconds(20)

    private val packages = { version: Int -> "package $version".encodeToByteArray() }
    private val builder by lazy { ScriptedBuilder(folder.root, packages) }
    private var requests = 0

    private fun id() = "request-${++requests}"

    /** Events after [after], up to and including the first one that needs the person or ends the work. */
    private suspend fun ScriptedBuilder.untilPerson(project: String, after: Int) =
        events(project, after).transformWhile {
            emit(it)
            it !is BuilderEvent.OpensChoice && it !is Ready && it !is Stopped
        }.toList()

    private suspend fun choose(project: String, event: BuilderEvent, choice: String): BuilderEvent {
        val at = builder.choose(project, id(), event.id, choice).lastEventId
        return builder.untilPerson(project, at).last()
    }

    @Test
    fun `makes an app and then changes it`() = runTest {
        val project = builder.start(id(), "My year as one picture").projectId
        val first = builder.untilPerson(project, 0)
        assertEquals(1, first.filterIsInstance<Plan>().size)
        val preview = choose(project, first.last(), "columns") as Preview
        assertNull(builder.project(project).version)

        val ready = choose(project, preview, Preview.APPROVE) as Ready
        assertArrayEquals(packages(1), builder.file(ready.file.fileId, 1_000))

        val at = builder.say(project, id(), "Add a note").lastEventId
        val second = builder.untilPerson(project, at).last() as Preview
        assertEquals(2, second.version)
        assertEquals(2, (choose(project, second, Preview.APPROVE) as Ready).version)

        val all = builder.untilLast(project)
        assertEquals(all.indices.map { it + 1 }, all.map { it.id })
    }

    private suspend fun ScriptedBuilder.untilLast(project: String): List<BuilderEvent> {
        val last = project(project).lastEventId
        return events(project, 0).transformWhile {
            emit(it)
            it.id < last
        }.toList()
    }

    @Test
    fun `an impossible request offers the closest version`() = runTest {
        val project = builder.start(id(), "Use the camera to find the colour").projectId
        val question = builder.untilPerson(project, 0).last() as Question
        assertTrue(choose(project, question, "closest") is Layouts)
    }

    @Test
    fun `refusing the closest version makes nothing`() = runTest {
        val project = builder.start(id(), "Use the camera").projectId
        val question = builder.untilPerson(project, 0).last()
        val stopped = choose(project, question, "stop") as Stopped
        assertEquals(BuilderEvent.StopReason.DECLINED, stopped.reason)
    }

    @Test
    fun `a failed check asks one question and its answer leads to a preview`() = runTest {
        val project = builder.start(id(), "Use tiny squares").projectId
        val question = choose(project, builder.untilPerson(project, 0).last(), "columns") as Question
        assertEquals(2, question.choices.size)
        assertTrue(choose(project, question, "fix-1") is Preview)
    }

    @Test
    fun `work goes on while the connection is lost`() = runTest {
        val project = builder.start(id(), "I am in a tunnel").projectId
        val layouts = builder.untilPerson(project, 0).last()
        val at = builder.choose(project, id(), layouts.id, "columns").lastEventId
        try {
            builder.events(project, at).toList()
            fail("Expected a lost connection")
        } catch (_: BuilderProblem.Unreachable) {
        }
        assertTrue(builder.project(project).lastEventId > at)
        val rest = builder.untilPerson(project, at)
        assertEquals(at + 1, rest.first().id)
        assertTrue(rest.last() is Preview)
    }

    @Test
    fun `cancelling stops the work and closes the choice`() = runTest {
        val project = builder.start(id(), "My year").projectId
        val layouts = builder.untilPerson(project, 0).last()
        builder.choose(project, id(), layouts.id, "columns")
        builder.cancel(project, id())
        assertTrue(builder.untilLast(project).last() is Stopped)
        val last = builder.project(project).lastEventId
        // With nothing running it does nothing.
        assertEquals(last, builder.cancel(project, id()).lastEventId)
    }

    @Test
    fun `cancelling leaves a preview open and never interrupts signing`() = runTest {
        val project = builder.start(id(), "My year").projectId
        val preview = choose(project, builder.untilPerson(project, 0).last(), "columns") as Preview
        assertEquals(preview.id, builder.cancel(project, id()).lastEventId)
        val at = builder.choose(project, id(), preview.id, Preview.APPROVE).lastEventId
        assertEquals(at, builder.cancel(project, id()).lastEventId)
        assertTrue(builder.untilPerson(project, at).last() is Ready)
    }

    @Test
    fun `a message asks for layouts until one is picked`() = runTest {
        val project = builder.start(id(), "My year").projectId
        builder.untilPerson(project, 0)
        builder.cancel(project, id())
        val asked = builder.say(project, id(), "Larger squares").lastEventId
        val layouts = builder.untilPerson(project, asked).last() as Layouts

        builder.choose(project, id(), layouts.id, layouts.choices.first().id)
        builder.cancel(project, id())
        // The picked layout stays.
        val again = builder.say(project, id(), "Go on").lastEventId
        assertTrue(builder.untilPerson(project, again).last() is Preview)
    }

    @Test
    fun `when signing fails the same preview opens again`() = runTest {
        val unsigned = ScriptedBuilder(folder.root, { null })
        val project = unsigned.start(id(), "My year").projectId
        val layouts = unsigned.untilPerson(project, 0).last()
        val built = unsigned.choose(project, id(), layouts.id, "columns").lastEventId
        val first = unsigned.untilPerson(project, built).last() as Preview
        val approved = unsigned.choose(project, id(), first.id, Preview.APPROVE).lastEventId
        val second = unsigned.untilPerson(project, approved).last() as Preview
        assertEquals(first.copy(id = second.id), second)
        assertTrue(second.id > first.id)
    }

    @Test
    fun `the same request does its work once`() = runTest {
        val first = builder.start("request-same", "My year")
        assertEquals(first, builder.start("request-same", "My year"))
        assertEquals(1, builder.projects().size)
        assertRefused(RefusedCode.REQUEST_REUSED) { builder.start("request-same", "Something else") }
    }

    @Test
    fun `refuses a message while it works and a choice that is closed`() = runTest {
        val project = builder.start(id(), "My year").projectId
        assertRefused(RefusedCode.BUSY) { builder.say(project, id(), "Greener") }
        val layouts = builder.untilPerson(project, 0).last()
        val at = builder.say(project, id(), "Something else").lastEventId
        assertRefused(RefusedCode.CHOICE_CLOSED) { builder.choose(project, id(), layouts.id, "columns") }
        val answered = builder.events(project, layouts.id).first() as Answered
        assertNull(answered.choice)
        assertEquals(2, (builder.untilPerson(project, at).last() as Layouts).layouts.size)
    }

    @Test
    fun `continues after a restart`() = runTest {
        val project = builder.start(id(), "My year").projectId
        val again = ScriptedBuilder(folder.root, packages)
        assertTrue(again.untilPerson(project, 1).last() is Layouts)
    }

    @Test
    fun `its pictures are images`() = runTest {
        val project = builder.start(id(), "My year").projectId
        for (layout in (builder.untilPerson(project, 0).last() as Layouts).layouts) {
            val image = javax.imageio.ImageIO.read(builder.file(layout.picture.fileId, 100_000).inputStream())
            assertEquals(layout.picture.width, image.width)
            assertEquals(layout.picture.height, image.height)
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
    throw AssertionError("Expected $code")
}
