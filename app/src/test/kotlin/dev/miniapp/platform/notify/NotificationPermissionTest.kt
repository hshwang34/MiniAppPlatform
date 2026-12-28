package dev.miniapp.platform.notify

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Android's question about notifications is asked once for the whole of MiniApps, and never again after any answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPermissionTest {
    /** What is kept on the phone, also when the app starts again. */
    private class Kept : NotificationPermission.AskedBefore {
        var asked = false
        override fun get() = asked
        override fun set() {
            asked = true
        }
    }

    private val kept = Kept()
    private var granted = false
    private fun permission() = NotificationPermission({ granted }, kept)

    /** A screen that shows Android's question whenever it is wanted, and counts how often. */
    private class Screen(val answer: Boolean?) {
        var shown = 0
    }

    private fun TestScope.screen(permission: NotificationPermission, answer: Boolean?): Screen {
        val screen = Screen(answer)
        backgroundScope.launch {
            permission.asking.collect { wanted: CompletableDeferred<Boolean>? ->
                if (wanted != null) {
                    screen.shown++
                    screen.answer?.let(wanted::complete)
                }
            }
        }
        runCurrent()
        return screen
    }

    @Test
    fun `a no is never asked about again, not even after the app started again`() = runTest {
        val first = permission()
        val screen = screen(first, answer = false)
        assertFalse(first.ask())
        assertEquals(1, screen.shown)
        // The same run of the app.
        repeat(3) { assertFalse(first.ask()) }
        assertEquals(1, screen.shown)
        assertNull(first.asking.value)
        // The app starts again. What was kept on the phone says it was asked.
        val second = permission()
        val later = screen(second, answer = true)
        repeat(3) { assertFalse(second.ask()) }
        assertEquals(0, later.shown)
    }

    @Test
    fun `a yes is the answer from then on, and nothing is shown again`() = runTest {
        val permission = permission()
        val screen = screen(permission, answer = true)
        assertTrue(permission.ask())
        // Android now says it is granted.
        granted = true
        repeat(3) { assertTrue(permission.ask()) }
        assertEquals(1, screen.shown)
        // Taken away again in Android's settings: that is a no, and the access screen says where to change it.
        granted = false
        assertFalse(permission.ask())
        assertEquals(1, screen.shown)
    }

    @Test
    fun `someone who allowed it in Android's settings is not asked at all`() = runTest {
        granted = true
        val permission = permission()
        val screen = screen(permission, answer = false)
        assertTrue(permission.ask())
        assertEquals(0, screen.shown)
        assertFalse("the one question is still unused", kept.asked)
    }

    @Test
    fun `with no screen to ask on, nothing is asked and the one question is kept for later`() = runTest {
        val permission = permission()
        assertFalse(permission.ask())
        assertFalse(kept.asked)
        assertNull(permission.asking.value)
        // Later a screen is there.
        val screen = screen(permission, answer = true)
        assertTrue(permission.ask())
        assertEquals(1, screen.shown)
    }

    @Test
    fun `a question that got no answer was asked as well`() = runTest {
        val permission = permission()
        val screen = screen(permission, answer = null)
        val answer = async { permission.ask() }
        advanceUntilIdle()
        assertFalse(answer.await())
        assertTrue(testScheduler.currentTime >= NotificationPermission.WAIT_MILLIS)
        assertNull(permission.asking.value)
        assertFalse(permission.ask())
        assertEquals(1, screen.shown)
    }

    @Test
    fun `two apps that schedule at the same moment bring up one question`() = runTest {
        val permission = permission()
        val screen = screen(permission, answer = null)
        val first = async { permission.ask() }
        runCurrent()
        // The second finds the question open and is told no, without a second one.
        assertFalse(permission.ask())
        assertEquals(1, screen.shown)
        permission.asking.value!!.complete(true)
        assertTrue(first.await())
    }
}
