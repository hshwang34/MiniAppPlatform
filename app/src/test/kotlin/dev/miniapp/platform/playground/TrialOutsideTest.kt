package dev.miniapp.platform.playground

import dev.miniapp.core.GrantState
import dev.miniapp.core.testing.FakePageLoad
import dev.miniapp.platform.connections.FORECAST
import dev.miniapp.platform.connections.HEALTH
import dev.miniapp.platform.connections.RECORDS
import dev.miniapp.platform.connections.STEPS
import dev.miniapp.platform.connections.TestPhone
import dev.miniapp.platform.connections.WEATHER
import dev.miniapp.platform.connections.WEB
import dev.miniapp.platform.connections.everything
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A trial asks nothing, sends nothing, reads nothing real and schedules nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
class TrialOutsideTest {
    private fun trial(scope: kotlinx.coroutines.CoroutineScope) = TestPhone(scope) { trialOutside(it, everything) }

    @Test
    fun `blocks answer with made-up data, without a question`() = runTest {
        val phone = trial(backgroundScope)
        val app = phone.gateway.installForTrial(phone.pack(RECORDS, WEATHER, HEALTH))
        for (block in listOf("weather", "health")) {
            assertEquals(GrantState.ALLOWED, phone.store.read { it.grant(app.appId, block) }?.state)
        }
        for (request in listOf(FORECAST, STEPS)) {
            val load = FakePageLoad()
            val answer = phone.send(app, "blocks/call", request, load)
            assertNotNull(answer.toString(), answer["result"])
            runCurrent()
            val later = load.posted.single()
            assertTrue(later, "\"result\"" in later)
            assertFalse(later, "\"error\"" in later)
        }
        // Neither the online part nor the phone's own data were there to be asked.
        assertTrue(phone.broker.calls.isEmpty() && phone.health.requests.isEmpty())
        assertTrue(phone.asker.asked.isEmpty())
    }

    @Test
    fun `an own address stays off, and nobody is asked about it`() = runTest {
        val phone = trial(backgroundScope)
        val app = phone.gateway.installForTrial(phone.pack(RECORDS, HEALTH, WEB))
        val load = FakePageLoad()
        val answer = phone.send(app, "web/get", """{"url":"https://api.example.org/v1/fixtures"}""", load)
        runCurrent()
        val all = answer.toString() + load.posted.joinToString()
        assertTrue(all, "ACCESS_OFF" in all)
        assertTrue(phone.store.read { it.grant(app.appId, "web") }?.state != GrantState.ALLOWED)
        assertTrue(phone.broker.urls.isEmpty())
    }

    @Test
    fun `a notification is refused as switched off, and nothing is scheduled`() = runTest {
        val phone = trial(backgroundScope)
        val app = phone.gateway.installForTrial(phone.pack(RECORDS))
        val answer =
            phone.send(
                app,
                "notifications/set",
                """{"id":"a","text":"Rain today","at":"2026-07-18T08:00","repeat":"daily"}""",
            )
        val reason =
            answer.getValue("error").jsonObject.getValue("data").jsonObject.getValue("reason").jsonPrimitive.content
        assertEquals("ACCESS_OFF", reason)
        assertTrue(phone.store.read { it.notifications(app.appId) }.isEmpty())
        assertFalse(phone.store.read { it.facts(app.appId) }.notificationsOn)
    }
}
