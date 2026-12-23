package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorOutcome
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.DoorTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private class FakeDoor : PhoneDoor {
    var apps = listOf(DoorApp("a1", "Quick Log", canRead = true, canChange = true))
    var missing: DoorClosed.Why? = null
    var answer = DoorResult(DoorStatus.WAITING, ticket = "secret-ticket", expiresInMillis = 60_000)
    var decide: ((DoorDecision) -> Unit)? = null
    val calls = mutableListOf<String>()
    var closed = false

    override suspend fun apps(): DoorApps {
        missing?.let { throw DoorClosed(it) }
        return DoorApps(apps, others = 3)
    }
    override suspend fun tools(appId: String) = DoorTools(JsonArray(emptyList()))
    override suspend fun call(appId: String, tool: String, arguments: String, onDecision: (DoorDecision) -> Unit): DoorResult {
        calls += "$appId $tool $arguments"
        decide = onDecision
        missing?.let { throw DoorClosed(it) }
        return answer
    }
    override fun close() { closed = true }
}

private class FakeLine(val ask: suspend (String, String) -> String) : VoiceLine {
    val happens = Channel<LineEvent>(Channel.UNLIMITED)
    val agentArrives = CompletableDeferred<Unit>()
    var microphone: Boolean? = null
    val typed = mutableListOf<String>()
    val told = mutableListOf<String>()
    var deaf = false
    var closed = false
    override val events = happens.receiveAsFlow()
    override suspend fun open(pass: Pass, microphone: Boolean) {
        this.microphone = microphone
        agentArrives.await()
    }
    override suspend fun type(text: String) { typed += text }
    override suspend fun tell(method: String, payload: String) {
        if (deaf) throw IllegalStateException()
        told += "$method $payload"
    }
    override fun close() { closed = true }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTest {
    private val door = FakeDoor()
    private val line get() = lines.last()
    private val lines = mutableListOf<FakeLine>()
    private var passes: suspend () -> Pass = { Pass("ws://x", "t", hears) }
    private var quiet = 0
    private var hears = true

    // Runs at once, like Dispatchers.Main.immediate in the app.
    private fun TestScope.conversation() = Conversation(
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        { door }, { FakeLine(it).also(lines::add) }, { passes() }, { quiet++ }, { LocalDate.of(2026, 1, 5) },
    )

    private fun TestScope.talking(microphone: Boolean = true) = conversation().also {
        it.start(Start(microphone, locked = false, setUp = true))
        line.agentArrives.complete(Unit)
        runCurrent()
    }

    private suspend fun propose() =
        line.ask("miniapps.call", """{"callId":"c1","appId":"a1","tool":"add-entry","arguments":{"note":"tea"}}""")

    @Test fun `shows what each side is doing and says`() = runTest {
        val talk = conversation()
        talk.start(Start(microphone = true, locked = false, setUp = true))
        assertEquals(Stage.CONNECTING, talk.state.value.stage)
        line.agentArrives.complete(Unit)
        assertEquals(Stage.LISTENING, talk.state.value.stage)
        line.happens.send(LineEvent.Said("1", mine = true, "What did", settled = false))
        line.happens.send(LineEvent.Said("1", mine = true, "What did I log last?", settled = true))
        line.happens.send(LineEvent.Agent(AgentState.THINKING))
        assertEquals(Stage.THINKING, talk.state.value.stage)
        line.happens.send(LineEvent.Agent(AgentState.SPEAKING))
        line.happens.send(LineEvent.Said("2", mine = false, "Coffee.", settled = true))
        assertEquals(Stage.SPEAKING, talk.state.value.stage)
        assertEquals(listOf("What did I log last?", "Coffee."), talk.state.value.words.map { it.text })
    }

    @Test fun `a change waits for the platform and the agent then hears the outcome`() = runTest {
        val talk = talking()
        val answer = propose()
        assertEquals("""{"status":"waiting","expiresInMillis":60000}""", answer)
        assertEquals(listOf("""a1 add-entry {"note":"tea"}"""), door.calls)
        assertEquals(Stage.WAITING, talk.state.value.stage)
        // Whatever the agent does, the approval screen keeps its room.
        line.happens.send(LineEvent.Agent(AgentState.SPEAKING))
        assertEquals(Stage.WAITING, talk.state.value.stage)
        door.decide!!(DoorDecision(DoorOutcome.APPROVED))
        assertEquals(listOf("""miniapps.decision {"callId":"c1","outcome":"approved"}"""), line.told)
        assertEquals(Stage.SPEAKING, talk.state.value.stage)
    }

    @Test fun `the agent can ask for nothing but the list, the tools and a call`() = runTest {
        talking()
        assertEquals("""{"today":"2026-01-05","apps":[{"appId":"a1","name":"Quick Log"}]}""", line.ask("miniapps.list", "{}"))
        for (method in listOf("miniapps.confirm", "miniapps.approve", "miniapps.outcome", "miniapps.decision")) {
            assertTrue(runCatching { line.ask(method, """{"callId":"c1"}""") }.isFailure)
        }
    }

    @Test fun `losing the agent keeps the approval in place and still shows the outcome`() = runTest {
        val talk = talking()
        propose()
        line.happens.send(LineEvent.Lost)
        assertEquals(Stage.WAITING, talk.state.value.stage)
        assertFalse(door.closed)
        door.decide!!(DoorDecision(DoorOutcome.APPROVED))
        assertEquals(Stage.STOPPED, talk.state.value.stage)
        assertEquals(Problem.CONNECTION_LOST, talk.state.value.problem)
        assertEquals("It was saved. You can undo it in Activity.", talk.state.value.words.last().text)
    }

    @Test fun `an outcome that the agent did not hear is shown`() = runTest {
        val talk = talking()
        propose()
        line.deaf = true
        door.decide!!(DoorDecision(DoorOutcome.NOT_SAVED))
        assertEquals("Nothing was saved.", talk.state.value.words.last().text)
    }

    @Test fun `the platform stopping is a refusal and not an error`() = runTest {
        talking()
        door.missing = DoorClosed.Why.STOPPED
        assertTrue("nothing was saved" in propose())
    }

    @Test fun `closing ends everything and forgets it`() = runTest {
        val talk = talking()
        line.happens.send(LineEvent.Said("1", mine = false, "Something private", settled = true))
        propose()
        val line = line
        talk.close()
        assertTrue(line.closed && door.closed)
        assertEquals(PanelState(), talk.state.value)
        // A late decision belongs to a conversation that is over.
        door.decide!!(DoorDecision(DoorOutcome.APPROVED))
        assertEquals(PanelState(), talk.state.value)
        assertTrue(line.told.isEmpty())
        assertTrue(runCatching { line.ask("miniapps.list", "{}") }.isFailure)
    }

    @Test fun `asking for the panel again keeps the conversation and an open approval`() = runTest {
        val ready = Start(microphone = true, locked = false, setUp = true)
        val talk = conversation()
        talk.shown(ready)
        talk.shown(ready)
        assertEquals("not twice while it still connects", 1, lines.size)
        line.agentArrives.complete(Unit)
        line.happens.send(LineEvent.Said("1", mine = true, "Add tea", settled = true))
        propose()
        talk.shown(ready)
        assertEquals(Stage.WAITING, talk.state.value.stage)
        assertEquals("Add tea", talk.state.value.words.single().text)
        door.decide!!(DoorDecision(DoorOutcome.APPROVED))
        assertEquals(listOf("""miniapps.decision {"callId":"c1","outcome":"approved"}"""), line.told)
        assertEquals(1, lines.size)
        assertFalse(door.closed)
    }

    @Test fun `asking again after the agent was lost waits for an open approval and then starts anew`() = runTest {
        val ready = Start(microphone = true, locked = false, setUp = true)
        val talk = talking()
        propose()
        line.happens.send(LineEvent.Lost)
        talk.shown(ready)
        assertEquals(Stage.WAITING, talk.state.value.stage)
        door.decide!!(DoorDecision(DoorOutcome.APPROVED))
        assertEquals("It was saved. You can undo it in Activity.", talk.state.value.words.last().text)
        talk.shown(ready)
        assertEquals(2, lines.size)
        assertNull(talk.state.value.problem)
    }

    @Test fun `a locked phone ends a conversation that is under way`() = runTest {
        val talk = talking()
        line.happens.send(LineEvent.Said("1", mine = false, "Something private", settled = true))
        talk.shown(Start(microphone = true, locked = true, setUp = true))
        assertTrue(line.closed && door.closed)
        assertEquals(PanelState(Stage.STOPPED, Problem.LOCKED, microphone = true), talk.state.value)
    }

    @Test fun `each thing that is missing is named and nothing connects`() = runTest {
        fun problem(start: Start = Start(microphone = true, locked = false, setUp = true)) =
            conversation().also { it.start(start) }.state.value.problem
        assertEquals(Problem.LOCKED, problem(Start(microphone = true, locked = true, setUp = true)))
        assertEquals(Problem.NOT_SET_UP, problem(Start(microphone = true, locked = false, setUp = false)))
        door.missing = DoorClosed.Why.MISSING
        assertEquals(Problem.PLATFORM_MISSING, problem())
        door.missing = DoorClosed.Why.OUTDATED
        assertEquals(Problem.OUTDATED, problem())
        door.missing = null
        door.apps = emptyList()
        assertEquals(Problem.NO_APPS, problem())
        assertTrue(lines.isEmpty())
    }

    @Test fun `no answer from the computer or no agent is no connection`() = runTest {
        passes = { throw java.io.IOException() }
        val talk = conversation()
        val start = Start(microphone = true, locked = false, setUp = true)
        talk.start(start)
        assertEquals(Problem.NO_CONNECTION, talk.state.value.problem)
        passes = { Pass("ws://x", "t", hears) }
        talk.start(start)
        assertNull(talk.state.value.problem)
        advanceTimeBy(Conversation.CONNECT_MILLIS + 1)
        assertEquals(Problem.NO_CONNECTION, talk.state.value.problem)
        assertTrue(line.closed)
    }

    @Test fun `typing works without the microphone`() = runTest {
        val talk = talking(microphone = false)
        assertEquals(false, line.microphone)
        talk.type("  Find coffee ")
        talk.type("  ")
        assertEquals(listOf("Find coffee"), line.typed)
        assertEquals("Find coffee", talk.state.value.words.single().text)
    }

    @Test fun `an agent that only reads never gets the microphone, even if it is allowed`() = runTest {
        hears = false
        val talk = talking(microphone = true)
        assertEquals(false, line.microphone)
        assertFalse(talk.state.value.hears)
        assertEquals(Stage.LISTENING, talk.state.value.stage)
    }

    @Test fun `a typed request shows thinking at once and then how it ended`() = runTest {
        hears = false
        val talk = talking()
        talk.type("Find coffee")
        assertEquals(Stage.THINKING, talk.state.value.stage)
        line.happens.send(LineEvent.Agent(AgentState.THINKING))
        line.happens.send(LineEvent.Failed(false))
        line.happens.send(LineEvent.Agent(AgentState.LISTENING))
        assertEquals(Stage.DONE, talk.state.value.stage)
        talk.type("Find tea")
        assertEquals(Stage.THINKING, talk.state.value.stage)
        line.happens.send(LineEvent.Failed(true))
        line.happens.send(LineEvent.Agent(AgentState.LISTENING))
        assertEquals(Stage.FAILED, talk.state.value.stage)
        talk.type("Find tea again")
        assertEquals(Stage.THINKING, talk.state.value.stage)
        assertEquals(3, talk.state.value.words.map { it.id }.distinct().size)
    }

    @Test fun `two quiet minutes end it, and anything said starts them again`() = runTest {
        talking()
        advanceTimeBy(Conversation.QUIET_MILLIS - 1)
        line.happens.send(LineEvent.Said("1", mine = true, "Wait", settled = true))
        runCurrent()
        advanceTimeBy(Conversation.QUIET_MILLIS - 1)
        assertEquals(0, quiet)
        advanceTimeBy(2)
        assertEquals(1, quiet)
    }

    @Test fun `an interruption is shown and passes`() = runTest {
        val talk = talking()
        line.happens.send(LineEvent.Interrupted)
        assertEquals(Stage.CONNECTING, talk.state.value.stage)
        line.happens.send(LineEvent.Restored)
        assertEquals(Stage.LISTENING, talk.state.value.stage)
    }
}
