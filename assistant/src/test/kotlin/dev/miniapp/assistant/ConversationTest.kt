package dev.miniapp.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class FakeDoor : PhoneDoor {
    var answers = PhoneAnswers.READY
    var allowed = true
    var broken = false
    var starting: CompletableDeferred<Unit>? = null
    var conversations = 0
    var ended = 0
    var stopped = 0
    val asked = mutableListOf<String>()

    /** What the assistant tells for each request. */
    var does: suspend FlowCollector<PhoneEvent>.(String) -> Unit = { emit(PhoneEvent(PhoneStep.ANSWERED, "Fine.")) }
    override suspend fun state(): PhoneAnswers {
        check(!broken)
        return answers
    }
    override suspend fun mayUseAnApp() = allowed
    override suspend fun newConversation() {
        conversations++
        starting?.await()
    }
    override fun ask(words: String) = flow {
        asked += words
        does(words)
    }.onCompletion { if (it is CancellationException) stopped++ }
    override fun endConversation() { ended++ }

    var answer = UndoAnswer()
    var slow: CompletableDeferred<Unit>? = null
    val undos = mutableListOf<String>()
    override suspend fun undoShown(requestId: String): UndoAnswer {
        undos += requestId
        slow?.await()
        check(!broken)
        return answer
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTest {
    private val door = FakeDoor()
    private lateinit var notices: Notices
    private var quiet = 0

    // Runs at once, like Dispatchers.Main.immediate in the app.
    private fun TestScope.conversation(): Conversation {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        notices = Notices(scope, door::undoShown, { it })
        return Conversation(scope, door, notices) { quiet++ }
    }

    private fun TestScope.open() = conversation().also { it.start(locked = false) }

    @Test fun `it can be asked as soon as the assistant is ready`() = runTest {
        door.starting = CompletableDeferred()
        val talk = open()
        assertEquals(Stage.STARTING, talk.state.value.stage)
        talk.type("Too early")
        door.starting!!.complete(Unit)
        assertEquals(PanelState(Stage.READY), talk.state.value)
        talk.type("  Find coffee ")
        talk.type("  ")
        assertEquals(listOf("Find coffee"), door.asked)
        assertEquals(1, door.conversations)
    }

    @Test fun `each thing that is missing is named and nothing starts`() = runTest {
        assertEquals(Problem.LOCKED, conversation().also { it.start(locked = true) }.state.value.problem)
        for (state in listOf(PhoneAnswers.MISSING, PhoneAnswers.DAMAGED)) {
            door.answers = state
            assertEquals(Problem.NO_MODEL, open().state.value.problem)
        }
        door.answers = PhoneAnswers.LOADING
        door.allowed = false
        assertEquals(Problem.NO_APPS, open().state.value.problem)
        door.broken = true
        assertEquals(Problem.BROKEN, open().state.value.problem)
        assertEquals(0, door.conversations)
    }

    @Test fun `the steps, the notice and the answer are shown`() = runTest {
        val go = Channel<Unit>()
        door.does = {
            emit(PhoneEvent(PhoneStep.LOADING))
            go.receive()
            emit(PhoneEvent(PhoneStep.THINKING))
            go.receive()
            emit(PhoneEvent(PhoneStep.CHANGED, notice = DoorNotice("Added Entry", "to Quick Log", false, "r9")))
            emit(PhoneEvent(PhoneStep.ANSWERED, "Added Entry to $it.", changed = true))
        }
        val talk = open()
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
        assertEquals(
            listOf("Quick Log" to true, "Added Entry to Quick Log." to false),
            talk.state.value.words.map { it.text to it.mine },
        )
        assertEquals("r9", notices.shown.value?.undoes)
        // It is still there when the panel has closed, and a new task takes it away.
        talk.close()
        assertEquals("r9", notices.shown.value?.undoes)
        talk.start(locked = false)
        door.does = { emit(PhoneEvent(PhoneStep.THINKING)) }
        talk.type("Something else")
        assertNull(notices.shown.value)
    }

    @Test fun `only a change is called done, and a failure is named`() = runTest {
        door.does = { emit(PhoneEvent(PhoneStep.ANSWERED, "Well.", changed = it == "Add", failed = it == "Fail")) }
        val talk = open()
        for ((words, stage) in listOf("Add" to Stage.DONE, "Fail" to Stage.FAILED, "What did I log?" to Stage.READY)) {
            talk.type(words)
            assertEquals(words, stage, talk.state.value.stage)
        }
        assertEquals(6, talk.state.value.words.map { it.id }.distinct().size)
    }

    @Test fun `closing stops the assistant and forgets everything`() = runTest {
        door.does = { CompletableDeferred<Unit>().await() }
        val talk = open()
        talk.type("Add tea")
        assertEquals(0, door.stopped)
        talk.close()
        runCurrent()
        assertEquals(1, door.stopped)
        assertEquals(1, door.ended)
        assertEquals(PanelState(), talk.state.value)
        talk.close()
        assertEquals("only once", 1, door.ended)
    }

    @Test fun `asking for the panel again keeps the conversation`() = runTest {
        val talk = conversation()
        talk.shown(locked = false)
        talk.type("Add tea")
        talk.shown(locked = false)
        assertEquals(1, door.conversations)
        assertEquals("Add tea", talk.state.value.words.first().text)
        talk.shown(locked = true)
        assertEquals("a locked phone ends it", PanelState(Stage.STOPPED, Problem.LOCKED), talk.state.value)
        assertEquals(1, door.ended)
    }

    @Test fun `when something breaks it says so, and opening it again starts anew`() = runTest {
        door.does = { error("broken") }
        val talk = open()
        talk.type("Add tea")
        assertEquals(Problem.BROKEN, talk.state.value.problem)
        talk.type("Again")
        assertEquals(listOf("Add tea"), door.asked)
        talk.shown(locked = false)
        assertEquals(PanelState(Stage.READY), talk.state.value)
        assertEquals(2, door.conversations)
    }

    @Test fun `two quiet minutes end it, and anything said starts them again`() = runTest {
        val talk = open()
        advanceTimeBy(Conversation.QUIET_MILLIS - 1)
        talk.type("Wait")
        advanceTimeBy(Conversation.QUIET_MILLIS - 1)
        assertEquals(0, quiet)
        advanceTimeBy(2)
        assertEquals(1, quiet)
    }
}
