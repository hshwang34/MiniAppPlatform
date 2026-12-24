package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorNotice
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.assistant.door.PhoneAnswers
import dev.miniapp.assistant.door.PhoneEvent
import dev.miniapp.assistant.door.PhoneState
import dev.miniapp.assistant.door.PhoneStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

internal class FakeDoor : PhoneDoor {
    var apps = listOf(DoorApp("a1", "Quick Log", canRead = true, canChange = true))
    var missing: DoorClosed.Why? = null
    var answer = DoorResult(DoorStatus.DONE, changed = listOf(buildJsonObject { put("summary", "Added Entry to Quick Log") }))
    val calls = mutableListOf<String>()
    var closed = false
    var slow: CompletableDeferred<Unit>? = null

    override suspend fun apps(): DoorApps {
        missing?.let { throw DoorClosed(it) }
        return DoorApps(apps, others = 3)
    }
    override suspend fun tools(appId: String) = DoorTools(JsonArray(emptyList()))
    override suspend fun call(requestId: String, appId: String, tool: String, arguments: String): DoorResult {
        calls += "$requestId $appId $tool $arguments"
        missing?.let { throw DoorClosed(it) }
        return answer
    }
    override suspend fun undoLast(requestId: String): DoorResult {
        calls += "$requestId undo"
        return answer
    }
    override suspend fun undoShown(requestId: String): DoorResult {
        calls += "$requestId undo shown"
        slow?.await()
        missing?.let { throw DoorClosed(it) }
        return answer
    }
    var phone = PhoneAnswers.MISSING
    var newConversations = 0
    /** What the assistant on this phone tells for each request. */
    var onPhone: suspend FlowCollector<PhoneEvent>.(String) -> Unit = {}
    var stopped = 0
    override suspend fun phoneState(): PhoneState {
        missing?.let { throw DoorClosed(it) }
        return PhoneState(phone)
    }
    override suspend fun newPhoneConversation() { newConversations++ }
    override fun askPhone(words: String) = flow { onPhone(words) }.onCompletion { if (it is CancellationException) stopped++ }
    override fun close() { closed = true }
}

private class FakeLine(val ask: suspend (String, String) -> String) : VoiceLine {
    val happens = Channel<LineEvent>(Channel.UNLIMITED)
    val agentArrives = CompletableDeferred<Unit>()
    var microphone: Boolean? = null
    val typed = mutableListOf<String>()
    var closed = false
    override val events = happens.receiveAsFlow()
    override suspend fun open(pass: Pass, microphone: Boolean) {
        this.microphone = microphone
        agentArrives.await()
    }
    override suspend fun type(text: String) { typed += text }
    override fun close() { closed = true }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTest {
    private val door = FakeDoor()
    private val line get() = lines.last()
    private val lines = mutableListOf<FakeLine>()
    private var passes: suspend () -> Pass = { Pass("ws://x", "t", hears) }
    private lateinit var notices: Notices
    private var quiet = 0
    private var hears = true

    // Runs at once, like Dispatchers.Main.immediate in the app.
    private fun TestScope.conversation(): Conversation {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        notices = Notices(scope, { door }, { it })
        return Conversation(
            scope, { door }, { FakeLine(it).also(lines::add) }, { passes() }, notices, { quiet++ },
            { LocalDate.of(2026, 1, 5) },
        )
    }

    private fun TestScope.talking(microphone: Boolean = true) = conversation().also {
        it.start(Start(microphone, locked = false, setUp = true))
        line.agentArrives.complete(Unit)
        runCurrent()
    }

    private suspend fun change() =
        line.ask("miniapps.call", """{"requestId":"r1","appId":"a1","tool":"add-entry","arguments":{"note":"tea"}}""")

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

    @Test fun `a change is saved at once and the agent hears what was saved`() = runTest {
        val talk = talking()
        val saved = """{"status":"done","changed":[{"summary":"Added Entry to Quick Log"}]}"""
        assertEquals(saved, change())
        assertEquals(Stage.LISTENING, talk.state.value.stage)
        assertEquals(saved, line.ask("miniapps.undo", """{"requestId":"r2"}"""))
        assertEquals(listOf("""r1 a1 add-entry {"note":"tea"}""", "r2 undo"), door.calls)
    }

    @Test fun `the notice goes to the person and not to the agent, and a new task takes it away`() = runTest {
        val talk = talking()
        door.answer = door.answer.copy(notice = DoorNotice("Deleted 3 Days", "from Mood Year", true, "r1"))
        assertFalse("Mood Year" in change())
        assertEquals("Deleted 3 Days", notices.shown.value?.title)
        talk.type("Something else")
        assertNull(notices.shown.value)

        change()
        line.happens.send(LineEvent.Said("s1", mine = true, "And", settled = false))
        runCurrent()
        assertNull(notices.shown.value)
        // It is still there when the panel has closed.
        change()
        talk.close()
        assertEquals("r1", notices.shown.value?.undoes)
    }

    @Test fun `the agent can ask for nothing but the list, the tools, a call and undo`() = runTest {
        talking()
        assertEquals("""{"today":"2026-01-05","apps":[{"appId":"a1","name":"Quick Log"}]}""", line.ask("miniapps.list", "{}"))
        for (method in listOf("miniapps.confirm", "miniapps.undoShown", "miniapps.access", "miniapps.install", "miniapps.decision")) {
            assertTrue(runCatching { line.ask(method, """{"requestId":"r1"}""") }.isFailure)
        }
    }

    @Test fun `the platform stopping never sounds like nothing was saved`() = runTest {
        talking()
        door.missing = DoorClosed.Why.STOPPED
        val answer = change()
        assertTrue(answer, "refused" in answer && "may or may not be saved" in answer)
    }

    @Test fun `closing ends everything and forgets it`() = runTest {
        val talk = talking()
        line.happens.send(LineEvent.Said("1", mine = false, "Something private", settled = true))
        val line = line
        talk.close()
        assertTrue(line.closed && door.closed)
        assertEquals(PanelState(), talk.state.value)
        assertTrue(runCatching { line.ask("miniapps.list", "{}") }.isFailure)
    }

    @Test fun `asking for the panel again keeps the conversation`() = runTest {
        val ready = Start(microphone = true, locked = false, setUp = true)
        val talk = conversation()
        talk.shown(ready)
        talk.shown(ready)
        assertEquals("not twice while it still connects", 1, lines.size)
        line.agentArrives.complete(Unit)
        line.happens.send(LineEvent.Said("1", mine = true, "Add tea", settled = true))
        talk.shown(ready)
        assertEquals("Add tea", talk.state.value.words.single().text)
        assertEquals(1, lines.size)
        assertFalse(door.closed)
    }

    @Test fun `asking again after the agent was lost starts anew`() = runTest {
        val ready = Start(microphone = true, locked = false, setUp = true)
        val talk = talking()
        line.happens.send(LineEvent.Lost)
        assertEquals(Problem.CONNECTION_LOST, talk.state.value.problem)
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
        change()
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

    @Test fun `only a change or an undo is called done`() = runTest {
        hears = false
        val talk = talking()
        suspend fun ends(ask: suspend () -> Unit): Stage {
            talk.type("Something")
            ask()
            line.happens.send(LineEvent.Agent(AgentState.LISTENING))
            return talk.state.value.stage
        }
        assertEquals(Stage.DONE, ends { change() })
        assertEquals("a question or an answer", Stage.LISTENING, ends { })
        assertEquals(Stage.DONE, ends { line.ask("miniapps.undo", """{"requestId":"r2"}""") })
        val saved = door.answer
        door.answer = saved.copy(changed = null)
        assertEquals("only read", Stage.LISTENING, ends { change() })
        door.answer = DoorResult(DoorStatus.REFUSED, message = "No.")
        assertEquals("refused", Stage.LISTENING, ends { change() })
    }

    @Test fun `http is added to an address without it`() {
        assertEquals("http://10.0.2.2:8791", completeAddress(" 10.0.2.2:8791/ "))
        assertEquals("http://10.0.2.2:8791", completeAddress("http://10.0.2.2:8791"))
        assertEquals("https://agent.example", completeAddress("https://agent.example/"))
        assertEquals("", completeAddress(" "))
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

    // The assistant on this phone

    private val noComputer = Start(microphone = true, locked = false, setUp = false)

    private fun TestScope.onPhone(start: Start = noComputer) = conversation().also {
        door.phone = PhoneAnswers.READY
        it.start(start)
        runCurrent()
    }

    @Test fun `with a model on the phone no computer is needed, and none is asked`() = runTest {
        passes = { throw AssertionError("The computer was asked") }
        val talk = onPhone()
        assertEquals(PanelState(Stage.LISTENING, microphone = true, who = WhoAnswers.PHONE), talk.state.value)
        assertEquals(1, door.newConversations)
        assertTrue(lines.isEmpty())
    }

    @Test fun `who answers is what the person chose, and otherwise the phone if it can`() = runTest {
        val computer = noComputer.copy(setUp = true)
        fun who(start: Start, state: PhoneAnswers): Pair<WhoAnswers?, Problem?> {
            door.phone = state
            return conversation().also { it.start(start) }.state.value.let { it.who to it.problem }
        }
        assertEquals(WhoAnswers.PHONE to null, who(computer, PhoneAnswers.READY))
        assertEquals(WhoAnswers.PHONE to null, who(computer, PhoneAnswers.LOADING))
        assertEquals(WhoAnswers.COMPUTER to null, who(computer, PhoneAnswers.MISSING))
        assertEquals(WhoAnswers.COMPUTER to Problem.NOT_SET_UP, who(noComputer, PhoneAnswers.DAMAGED))
        assertEquals(WhoAnswers.COMPUTER to null, who(computer.copy(chosen = WhoAnswers.COMPUTER), PhoneAnswers.READY))
        assertEquals(WhoAnswers.COMPUTER to Problem.NOT_SET_UP, who(noComputer.copy(chosen = WhoAnswers.COMPUTER), PhoneAnswers.READY))
        // Never the computer instead, because then the person's words would leave the phone.
        assertEquals(WhoAnswers.PHONE to Problem.NO_MODEL, who(computer.copy(chosen = WhoAnswers.PHONE), PhoneAnswers.MISSING))
    }

    @Test fun `the phone's steps, notice and answer are shown`() = runTest {
        val go = Channel<Unit>()
        door.onPhone = {
            emit(PhoneEvent(PhoneStep.LOADING))
            go.receive()
            emit(PhoneEvent(PhoneStep.THINKING))
            go.receive()
            emit(PhoneEvent(PhoneStep.CHANGED, notice = DoorNotice("Added Entry", "to Quick Log", false, "r9")))
            emit(PhoneEvent(PhoneStep.ANSWERED, "Added Entry to $it.", changed = true))
        }
        val talk = onPhone()
        talk.type("Quick Log")
        assertEquals(Stage.LOADING, talk.state.value.stage)
        go.send(Unit)
        assertEquals(Stage.THINKING, talk.state.value.stage)
        // It can take longer than two minutes, and that isn't quiet.
        advanceTimeBy(Conversation.QUIET_MILLIS * 2)
        assertEquals(0, quiet)
        go.send(Unit)
        runCurrent()
        assertEquals(Stage.DONE, talk.state.value.stage)
        assertEquals(listOf("Quick Log", "Added Entry to Quick Log."), talk.state.value.words.map { it.text })
        assertEquals("r9", notices.shown.value?.undoes)
        advanceTimeBy(Conversation.QUIET_MILLIS + 1)
        assertEquals(1, quiet)
        assertTrue("the panel calls no tools for it", door.calls.isEmpty())
    }

    @Test fun `an answer that only tells something is not called done, and a failed one is named`() = runTest {
        door.onPhone = { emit(PhoneEvent(PhoneStep.ANSWERED, "Nothing.", failed = it == "Fail")) }
        val talk = onPhone()
        talk.type("What did I log?")
        assertEquals(Stage.LISTENING, talk.state.value.stage)
        talk.type("Fail")
        assertEquals(Stage.FAILED, talk.state.value.stage)
    }

    @Test fun `closing the panel stops the phone's assistant`() = runTest {
        door.onPhone = { CompletableDeferred<Unit>().await() }
        val talk = onPhone()
        talk.type("Add tea")
        assertEquals(0, door.stopped)
        talk.close()
        runCurrent()
        assertEquals(1, door.stopped)
        assertTrue(door.closed)
    }

    @Test fun `the platform stopping while it answers is a lost connection`() = runTest {
        door.onPhone = { throw DoorClosed(DoorClosed.Why.STOPPED) }
        val talk = onPhone()
        talk.type("Add tea")
        assertEquals(Problem.CONNECTION_LOST, talk.state.value.problem)
    }

    @Test fun `an interruption is shown and passes`() = runTest {
        val talk = talking()
        line.happens.send(LineEvent.Interrupted)
        assertEquals(Stage.CONNECTING, talk.state.value.stage)
        line.happens.send(LineEvent.Restored)
        assertEquals(Stage.LISTENING, talk.state.value.stage)
    }
}
