package dev.miniapp.core

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxTest {
    private val inbox = Inbox<Unit>()

    @Test
    fun `refuses one message that is too long`() {
        assertTrue(inbox.offer("x".repeat(ScreenBridge.MAX_MESSAGE_CHARS), Unit))
        assertFalse(inbox.offer("x".repeat(ScreenBridge.MAX_MESSAGE_CHARS + 1), Unit))
    }

    @Test
    fun `refuses too many characters in total`() {
        val large = "x".repeat(ScreenBridge.MAX_MESSAGE_CHARS)
        repeat(4) { assertTrue(inbox.offer(large, Unit)) }
        assertFalse(inbox.offer("x", Unit))
    }

    @Test
    fun `refuses too many messages`() {
        repeat(Inbox.MAX_MESSAGES) { assertTrue(inbox.offer("", Unit)) }
        assertFalse(inbox.offer("", Unit))
    }

    @Test
    fun `handling messages makes room again, in order`() = runTest {
        val large = "x".repeat(ScreenBridge.MAX_MESSAGE_CHARS)
        val handled = mutableListOf<String>()
        val job = launch { inbox.handleEach { text, _ -> handled += text.take(1) + text.length } }
        repeat(20) {
            assertTrue(inbox.offer(large, Unit))
            assertTrue(inbox.offer("$it", Unit))
            yield()
        }
        inbox.close()
        job.join()
        assertEquals(40, handled.size)
        assertTrue(handled[0].endsWith("${large.length}"))
    }
}
