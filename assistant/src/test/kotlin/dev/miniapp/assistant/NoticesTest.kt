package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorNotice
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NoticesTest {
    private val door = FakeDoor()
    private var atLeast: (Long) -> Long? = { it }
    private val added = DoorNotice("Added Entry", "to Log", deletes = false, undoes = "r1")
    private val deleted = DoorNotice("Deleted 3 Days", "from Mood Year", deletes = true, undoes = "r2")

    private fun TestScope.notices() = Notices(
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        { door }, { atLeast(it) },
    )

    @Test fun `an addition goes after ten seconds and a deletion stays`() = runTest {
        val notices = notices()
        notices.show(added)
        advanceTimeBy(9_999)
        assertEquals("Added Entry", notices.shown.value?.title)
        advanceTimeBy(2)
        assertNull(notices.shown.value)
        notices.show(deleted)
        advanceTimeBy(3_600_000)
        assertEquals("Deleted 3 Days", notices.shown.value?.title)
        notices.dismiss()
        assertNull(notices.shown.value)
    }

    @Test fun `a newer notice gets its own full time`() = runTest {
        val notices = notices()
        notices.show(added)
        advanceTimeBy(8_000)
        notices.show(added.copy(title = "Added 2 Entries"))
        advanceTimeBy(8_000)
        assertEquals("Added 2 Entries", notices.shown.value?.title)
    }

    @Test fun `it stays while a finger is on it, and as long as Android asks for`() = runTest {
        val notices = notices()
        notices.show(added)
        notices.hold(true)
        advanceTimeBy(60_000)
        assertEquals("Added Entry", notices.shown.value?.title)
        notices.hold(false)
        advanceTimeBy(10_001)
        assertNull(notices.shown.value)

        atLeast = { 120_000 }
        notices.show(added)
        advanceTimeBy(110_000)
        assertEquals("Added Entry", notices.shown.value?.title)
        atLeast = { null }
        notices.show(added)
        advanceTimeBy(3_600_000)
        assertEquals("Added Entry", notices.shown.value?.title)
    }

    @Test fun `undo asks for the request on the notice and shows what came back`() = runTest {
        val notices = notices()
        door.answer = DoorResult(DoorStatus.DONE, notice = DoorNotice("3 Days are back", "in Mood Year", false))
        notices.show(deleted)
        notices.undo()
        assertEquals(listOf("r2 undo shown"), door.calls)
        assertTrue(door.closed)
        assertEquals(Notice("3 Days are back", "in Mood Year", Notice.Kind.UNDONE), notices.shown.value)
        // There is nothing left to undo on it.
        notices.undo()
        assertEquals(1, door.calls.size)
        advanceTimeBy(4_001)
        assertNull(notices.shown.value)
    }

    @Test fun `lifting the finger from Undo does not start the clock while it works`() = runTest {
        val notices = notices()
        door.slow = CompletableDeferred()
        door.answer = DoorResult(DoorStatus.DONE, notice = DoorNotice("Entry is gone again", "in Log", false))
        notices.show(added)
        notices.hold(true)
        notices.undo()
        notices.hold(false)
        advanceTimeBy(20_000)
        assertEquals("Added Entry", notices.shown.value?.title)
        door.slow!!.complete(Unit)
        advanceTimeBy(1)
        assertEquals("Entry is gone again", notices.shown.value?.title)
        assertEquals(1, door.calls.size)
    }

    @Test fun `a newer change that comes during an undo keeps its own notice and time`() = runTest {
        val notices = notices()
        door.slow = CompletableDeferred()
        door.answer = DoorResult(DoorStatus.DONE, notice = DoorNotice("3 Days are back", "in Mood Year", false))
        notices.show(deleted)
        notices.undo()
        notices.show(added)
        door.slow!!.complete(Unit)
        advanceTimeBy(9_000)
        assertEquals("Added Entry", notices.shown.value?.title)
        advanceTimeBy(1_100)
        assertNull(notices.shown.value)
    }

    @Test fun `a refusal is seen even if the person has asked for something else`() = runTest {
        val notices = notices()
        door.slow = CompletableDeferred()
        door.answer = DoorResult(DoorStatus.REFUSED, message = "It has changed since.")
        notices.show(deleted)
        notices.undo()
        notices.newTask()
        assertNull(notices.shown.value)
        assertTrue("the window has to wait", notices.undoing.value)
        door.slow!!.complete(Unit)
        assertEquals("It has changed since.", notices.shown.value?.place)
        assertFalse(notices.undoing.value)

        // What the new task saved can be undone at once, and the refusal comes back after it.
        notices.show(added)
        assertEquals("Added Entry", notices.shown.value?.title)
        advanceTimeBy(10_001)
        assertEquals("Couldn't undo", notices.shown.value?.title)
        advanceTimeBy(10_001)
        assertNull(notices.shown.value)
    }

    @Test fun `a refusal waits for a newer notice, and nothing is left after the end`() = runTest {
        val notices = notices()
        door.slow = CompletableDeferred()
        door.answer = DoorResult(DoorStatus.REFUSED, message = "It has changed since.")
        notices.show(deleted)
        notices.undo()
        notices.show(added)
        door.slow!!.complete(Unit)
        assertEquals("Added Entry", notices.shown.value?.title)
        notices.dismiss()
        assertEquals("Couldn't undo", notices.shown.value?.title)
        notices.show(added)
        notices.clear()
        assertNull(notices.shown.value)
    }

    @Test fun `an undo that worked says nothing after the person went on`() = runTest {
        val notices = notices()
        door.slow = CompletableDeferred()
        door.answer = DoorResult(DoorStatus.DONE, notice = DoorNotice("3 Days are back", "in Mood Year", false))
        notices.show(deleted)
        notices.undo()
        notices.newTask()
        door.slow!!.complete(Unit)
        assertNull(notices.shown.value)
    }

    @Test fun `a refusal says why`() = runTest {
        val notices = notices()
        door.answer = DoorResult(DoorStatus.REFUSED, message = "The Day has changed since.")
        notices.show(deleted)
        notices.undo()
        assertEquals(Notice("Couldn't undo", "The Day has changed since.", Notice.Kind.NOT_UNDONE), notices.shown.value)
    }

    @Test fun `without an answer it never says that nothing was undone`() = runTest {
        val notices = notices()
        door.missing = DoorClosed.Why.STOPPED
        notices.show(deleted)
        notices.undo()
        assertTrue("shows whether" in notices.shown.value!!.place)
    }
}
