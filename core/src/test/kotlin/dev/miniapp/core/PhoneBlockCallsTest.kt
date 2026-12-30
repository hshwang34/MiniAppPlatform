package dev.miniapp.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One call to a phone block, with the catalog's own location block: what the phone asks the person itself comes after
 * the platform's yes and has its own time, and nothing of the phone is read for a screen that is covered.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneBlockCallsTest {
    private val where =
        """{"capability":"block","name":"location","operations":["current"],"reason":"Finds the forecast."}"""
    private val current = """{"block":"location","operation":"current","params":{}}"""

    private suspend fun TestScope.opened(allowed: Boolean = true): Triple<Phone, InstalledApp, Page> {
        val phone = Phone(backgroundScope)
        val app = phone.install(where)
        if (allowed) phone.gateway.setBlockAccess(app.appId, "location", on = true)
        return Triple(phone, app, phone.open(app))
    }

    @Test
    fun `the phone's own question may take longer than a call, and the answer still comes`() = runTest {
        val (phone, _, page) = opened()
        val decided = CompletableDeferred<Unit>()
        phone.location.prepare = { decided.await() }
        val ticket = page.ticket(params = current)
        // Far longer than the ten seconds a call may take. The person is still reading Android's question.
        advanceTimeBy(45_000)
        runCurrent()
        assertTrue(page.later().isEmpty())
        assertTrue(phone.location.requests.isEmpty())
        decided.complete(Unit)
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertEquals(1, phone.location.requests.size)
    }

    @Test
    fun `the phone asks its own question only after the platform's yes`() = runTest {
        val (phone, _, page) = opened(allowed = false)
        val refused = page.ticket(params = current)
        runCurrent()
        assertEquals(0, phone.location.prepared)
        phone.asker.answer(Answer.NOT_NOW)
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(refused).reason)
        assertEquals(0, phone.location.prepared)
        assertTrue(phone.location.requests.isEmpty())
    }

    @Test
    fun `when Android keeps location off, the message says that it is location`() = runTest {
        val (phone, _, page) = opened()
        phone.location.answer = { Reply.SettingOff }
        val ticket = page.ticket(params = current)
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("PHONE_SETTING_OFF", late.reason)
        assertEquals(
            "Location is turned off in the phone's settings.",
            late.error?.get("message")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `covering the screen ends the phone's question and reads nothing`() = runTest {
        val (phone, _, page) = opened()
        var ended = false
        phone.location.prepare = {
            try {
                awaitCancellation()
            } finally {
                ended = true
            }
        }
        val ticket = page.ticket(params = current)
        runCurrent()
        page.session.hide()
        runCurrent()
        assertTrue(ended)
        assertEquals("NEEDS_SCREEN", page.answer(ticket).reason)
        assertTrue(phone.location.requests.isEmpty())
    }

    @Test
    fun `covering the screen ends a read of the phone that is going on, so nothing stays listening`() = runTest {
        val (phone, _, page) = opened()
        var ended = false
        phone.location.answer = {
            try {
                awaitCancellation()
            } finally {
                ended = true
            }
        }
        val ticket = page.ticket(params = current)
        runCurrent()
        assertEquals(1, phone.location.requests.size)
        page.session.hide()
        runCurrent()
        assertTrue("the block was told to stop", ended)
        assertEquals("NEEDS_SCREEN", page.answer(ticket).reason)
        // Back on the screen, nothing of the old call arrives.
        page.session.show()
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(page.later().isEmpty())
    }
}
