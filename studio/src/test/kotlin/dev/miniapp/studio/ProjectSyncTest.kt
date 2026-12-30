package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.Accepted
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

class ProjectSyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val limit: Timeout = Timeout.seconds(30)

    private val key = ProjectStore.newKey()
    private val builder by lazy {
        Builder(ScriptedBuilder(File(folder.root, "builder"), { "package $it".encodeToByteArray() }))
    }
    private lateinit var store: ProjectStore

    /** The scripted builder with a connection that can fail in chosen ways. */
    private class Builder(val real: ScriptedBuilder) : BuilderConnection by real {
        var losesReplies = 0

        /** Answers that it is there, and fails at everything it is asked to do. */
        var broken = false
        var unreachable = false
        var repeats = false
        var skips = 0
        val started = mutableListOf<String>()

        /** Answers nobody before this many have asked. */
        var together = 1
        private val asked = MutableStateFlow(0)

        /** Null when the service doesn't answer. */
        var agent: String? = "scripted"

        override suspend fun status() = BuilderStatus(agent ?: throw BuilderProblem.Unreachable("Test"))

        private suspend fun answer(call: suspend () -> Accepted): Accepted {
            if (unreachable) throw BuilderProblem.Unreachable("Test")
            if (broken) throw BuilderProblem.Unreachable("The builder answered with status 500")
            val accepted = call()
            if (losesReplies-- > 0) throw BuilderProblem.Unreachable("The reply was lost")
            return accepted
        }

        override suspend fun start(requestId: String, text: String, photos: List<Photo>): Accepted {
            started += requestId
            asked.update { it + 1 }
            asked.first { it >= together }
            return answer { real.start(requestId, text, photos) }
        }

        override suspend fun say(
            projectId: String,
            requestId: String,
            text: String,
            photos: List<Photo>,
            about: About?,
        ) = answer { real.say(projectId, requestId, text, photos, about) }

        val chosen = MutableStateFlow(0)

        override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String): Accepted {
            chosen.update { it + 1 }
            chosen.first { it >= together }
            return answer { real.choose(projectId, requestId, eventId, choice) }
        }

        override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = when {
            skips-- > 0 -> real.events(projectId, after + 1, onOpen)
            repeats -> real.events(projectId, 0, onOpen)
            else -> real.events(projectId, after, onOpen)
        }
    }

    private fun test(block: suspend TestScope.() -> Unit) = runTest {
        store = ProjectStore(File(folder.root, "projects"))
        block()
    }

    private suspend fun act(action: Action) {
        store.update(key) { it.copy(outbox = it.outbox + Outgoing(ProjectStore.newKey(), action)) }
    }

    private suspend fun waitFor(check: (Project) -> Boolean) = store.project(key).first(check)

    private suspend fun waitForChoice() = store.project(key).map { Conversation(it).open }.first { it != null }!!

    private suspend fun TestScope.whileSyncing(block: suspend CoroutineScope.(ProjectSync) -> Unit) {
        val sync = ProjectSync(store, builder, key)
        val job = launch { sync.run() }
        block(sync)
        job.cancelAndJoin()
    }

    private suspend fun assertComplete() {
        val project = store.read(key)
        assertEquals(builder.real.project(project.serverId!!).lastEventId, project.lastEventId)
        val ids = project.events.map { it.id }
        assertEquals(ids.distinct().sorted(), ids)
    }

    @Test
    fun `a lost reply does the work once`() = test {
        builder.losesReplies = 2
        act(Action.Say("My year"))
        whileSyncing { waitForChoice() }
        assertEquals(3, builder.started.size)
        assertEquals(1, builder.started.distinct().size)
        assertEquals(1, builder.real.projects().size)
        assertTrue(store.read(key).outbox.isEmpty())
        assertComplete()
    }

    @Test
    fun `continues after a lost connection`() = test {
        act(Action.Say("I am in a tunnel"))
        whileSyncing { sync ->
            val layouts = waitForChoice()
            act(Action.Choose(layouts.id, "columns"))
            sync.link.first { it == Link.LOST }
            assertTrue(waitForChoice() is BuilderEvent.Preview)
            assertEquals(Link.FINE, sync.link.value)
        }
        assertComplete()
    }

    @Test
    fun `repeated events are shown once and missing ones are asked for again`() = test {
        builder.repeats = true
        builder.skips = 1
        act(Action.Say("My year"))
        whileSyncing { waitForChoice() }
        assertComplete()
        assertEquals(1, Conversation(store.read(key)).items.count { it is ChatItem.FromPerson })
    }

    @Test
    fun `goes on in a new process, with what was not sent yet`() = test {
        builder.unreachable = true
        act(Action.Say("My year"))
        whileSyncing { sync -> sync.link.first { it == Link.LOST } }

        store = ProjectStore(File(folder.root, "projects"))
        assertEquals("Sending", Conversation(store.read(key)).working)
        builder.unreachable = false
        whileSyncing { waitForChoice() }
        val before = store.read(key)

        store = ProjectStore(File(folder.root, "projects"))
        assertEquals(before, store.read(key))
        assertTrue(Conversation(before).open is BuilderEvent.Layouts)
    }

    @Test
    fun `a refused message goes back to the field`() = test {
        act(Action.Say("My year"))
        whileSyncing { sync ->
            waitFor { it.serverId != null }
            act(Action.Say("Greener"))
            sync.notice.first { it == Notice.BUSY }
            assertEquals("Greener", waitFor { it.outbox.isEmpty() }.returned?.text)
        }
    }

    @Test
    fun `a choice that was made too late is dropped`() = test {
        act(Action.Say("My year"))
        whileSyncing { sync ->
            val layouts = waitForChoice()
            builder.real.cancel(store.read(key).serverId!!, "another-phone")
            act(Action.Choose(layouts.id, "columns"))
            sync.notice.first { it == Notice.TOO_LATE }
            waitFor { it.events.last() is BuilderEvent.Stopped }
        }
        assertTrue(store.read(key).outbox.isEmpty())
    }

    @Test
    fun `what was sent still goes out after leaving, and what comes back is kept`() = test {
        act(Action.Say("My year"))
        ProjectSync(store, builder, key).followRest()
        assertEquals(1, builder.real.projects().size)
        val project = store.read(key)
        assertTrue(project.outbox.isEmpty())
        assertTrue("the list can say what the app waits for", Conversation(project).open != null)
        assertComplete()
    }

    @Test
    fun `a message that a builder with an error of its own can't take comes back`() = test {
        builder.broken = true
        act(Action.Say("My year"))
        whileSyncing { sync ->
            sync.notice.first { it == Notice.NOT_TAKEN }
            assertEquals(Link.FINE, sync.link.value)
        }
        val project = store.read(key)
        assertTrue(project.outbox.isEmpty())
        assertEquals("My year", (project.returned?.text ?: project.draft.text))
        assertEquals(4, builder.started.size)
    }

    @Test
    fun `a message stays in line while the builder can't be reached at all`() = test {
        builder.unreachable = true
        builder.agent = null
        act(Action.Say("My year"))
        whileSyncing { sync ->
            sync.link.first { it == Link.LOST }
            repeat(8) {
                sync.retryNow()
                kotlinx.coroutines.yield()
            }
            assertEquals(1, store.read(key).outbox.size)
        }
    }

    @Test
    fun `two senders of the same message keep it once`() = test {
        // No events arrive, because they would tidy up.
        builder.agent = null
        builder.together = 2
        act(Action.Say("My year"))
        val senders = List(2) { launch { ProjectSync(store, builder, key).run() } }
        waitFor { it.serverId != null }
        // Each sender gets to the next one only when it is done with the first.
        act(Action.Choose(99, "columns"))
        builder.chosen.first { it == 2 }
        val sent = store.read(key).outbox.filter { it.action is Action.Say }
        senders.forEach { it.cancelAndJoin() }
        assertEquals(1, builder.started.distinct().size)
        assertEquals(1, sent.size)
    }

    @Test
    fun `it is known who answers, before anything is sent and after every new connection`() = test {
        builder.agent = null
        whileSyncing { sync ->
            sync.link.first { it == Link.LOST }
            assertNull(sync.scripted.value)
            builder.agent = "scripted"
            assertEquals(true, sync.scripted.first { it != null })
            assertEquals(Link.FINE, sync.link.first { it == Link.FINE })
        }
        act(Action.Say("My year"))
        whileSyncing { waitForChoice() }
        val before = store.read(key)
        assertTrue(before.scripted)
        assertEquals(before.lastEventId, before.scriptedUpTo)

        builder.agent = "claude"
        whileSyncing { waitFor { !it.scripted } }
        assertEquals(before.lastEventId, store.read(key).scriptedUpTo)
    }

    @Test
    fun `stopping stops`() = test {
        act(Action.Say("My year"))
        whileSyncing {
            waitFor { it.serverId != null }
            act(Action.Cancel)
            waitFor { it.events.lastOrNull() is BuilderEvent.Stopped && it.outbox.isEmpty() }
        }
        assertTrue(Conversation(store.read(key)).canWrite)
    }

    @Test
    fun `a project that the builder lost stays readable`() = test {
        act(Action.Say("My year"))
        whileSyncing { waitForChoice() }
        val other = ScriptedBuilder(File(folder.root, "empty"), { null })
        ProjectSync(store, other, key).let { sync -> launch { sync.run() } }.also { waitFor { it.gone } }
            .cancelAndJoin()
        val conversation = Conversation(store.read(key))
        assertTrue(conversation.items.isNotEmpty())
        assertNull(conversation.open)
        assertFalse(conversation.canWrite)
    }
}
