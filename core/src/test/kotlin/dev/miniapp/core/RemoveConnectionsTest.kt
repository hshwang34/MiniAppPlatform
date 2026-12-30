package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Removing an app takes its grants, its mark, what it kept, its log and its notifications with it. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoveConnectionsTest {
    private class Left(
        val grants: List<Grant>,
        val facts: AppFacts,
        val log: List<LoggedRequest>,
        val times: List<Long>,
        val notifications: List<AppNotification>,
        val app: InstalledApp?,
    )

    private suspend fun left(store: Store, appId: String) = store.read { tx ->
        Left(
            tx.grants(appId),
            tx.facts(appId),
            tx.requestLog(appId),
            tx.requestTimes(appId, "weather.forecast", 0) + tx.requestTimes(appId, Grant.WEB, 0),
            tx.notifications(appId),
            tx.app(appId),
        )
    }

    @Test
    fun `everything goes in the transaction that removes the app, and nothing of another app`() = runTest {
        // What the store holds right after each transaction that wrote.
        var watched: String? = null
        val after = mutableListOf<Left>()
        lateinit var inner: Store
        val phone = Phone(backgroundScope) { memory ->
            inner = memory
            object : Store by memory {
                override suspend fun <T> transaction(block: suspend (Transaction) -> T): T =
                    memory.transaction(block).also { watched?.let { id -> after += left(memory, id) } }
            }
        }
        phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
        val apps = listOf("notes" to "Notes", "other" to "Other").map { (id, name) ->
            val app = phone.install(RECORDS, WEATHER, HEALTH, WEB, id = "dev.miniapp.$id", name = name)
            phone.allow(app, "weather", "health")
            phone.allowSending(app)
            phone.allow(app, Grant.WEB)
            val page = phone.open(app)
            page.ticket()
            page.ticket("web/get", FIXTURES)
            page.result("notifications/set", """{"id":"a","text":"Run","at":"2026-07-16T19:00","repeat":"none"}""")
            runCurrent()
            assertEquals(2, page.later().count { it.data != null })
            app
        }
        val (notes, other) = apps
        val before = left(inner, other.appId)
        assertEquals(3, before.grants.size)
        assertEquals(2, before.log.size)
        assertEquals(2, before.times.size)
        assertEquals(1, before.notifications.size)

        watched = notes.appId
        phone.gateway.remove(notes.appId)
        // The first transaction of the removal already left nothing behind.
        val first = after.first()
        assertNull(first.app)
        assertTrue(
            first.grants.isEmpty() && first.log.isEmpty() && first.times.isEmpty() && first.notifications.isEmpty(),
        )
        assertEquals(AppFacts(), first.facts)

        val kept = left(inner, other.appId)
        assertNotNull(kept.app)
        assertEquals(before.grants, kept.grants)
        assertEquals(before.facts, kept.facts)
        assertEquals(before.log, kept.log)
        assertEquals(before.times, kept.times)
        assertEquals(before.notifications, kept.notifications)
        // The other app still gets its kept answer without a new request.
        val page = phone.open(other)
        val ticket = page.ticket()
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertEquals(2, phone.broker.calls.size)
    }

    @Test
    fun `an app that is installed again starts with nothing`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER)
        phone.allow(app, "weather")
        phone.open(app).ticket()
        runCurrent()
        phone.gateway.remove(app.appId)
        val again = phone.install(RECORDS, WEATHER)
        assertNull(phone.grant(again, "weather"))
        val page = phone.open(again)
        assertTrue("not_asked" in page.result("access/list").toString())
        assertTrue(phone.log(again).isEmpty())
    }
}
