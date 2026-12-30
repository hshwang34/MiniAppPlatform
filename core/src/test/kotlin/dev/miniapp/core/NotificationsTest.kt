package dev.miniapp.core

import dev.miniapp.core.testing.FakeAsker
import dev.miniapp.core.testing.FakeBroker
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Notifications that an app schedules. Nobody is asked about them, so the limits carry the weight. The saved rows are
 * the truth: Android delivers an alarm late and loses all of them at a restart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsTest {
    private val hour = 3_600_000L

    private fun set(id: String, at: String, repeat: String = "none", text: String = "Run at 7") =
        """{"id":"$id","text":${JsonPrimitive(text)},"at":"$at","repeat":"$repeat"}"""

    private suspend fun TestScope.opened(): Triple<Phone, InstalledApp, Page> {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        return Triple(phone, app, phone.open(app))
    }

    private suspend fun Page.listed() = result("notifications/list").getValue("notifications").jsonArray
        .map {
            it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject.getValue("nextAt").jsonPrimitive.content
        }

    // Scheduling

    @Test
    fun `scheduling needs no grant, and tells the phone`() = runTest {
        val (phone, app, page) = opened()
        val made = page.result("notifications/set", set("evening_run", "2026-07-16T19:00"))
        assertEquals("2026-07-16T19:00", made.getValue("nextAt").jsonPrimitive.content)
        val expected =
            AppNotification(app.appId, "evening_run", "Run at 7", "2026-07-16T19:00", Repeat.NONE, "2026-07-16T19:00")
        assertEquals(listOf(expected), phone.notifier.scheduled)
        assertEquals(listOf(expected), phone.gateway.scheduledNotifications())
        assertTrue(phone.asker.asked.isEmpty())
        // The time is the phone's own, whatever zone it is in then.
        assertEquals(phone.clock.wall + 7 * hour, expected.nextAtMillis(java.time.ZoneOffset.UTC))
    }

    @Test
    fun `the same id replaces, and cancelling takes the alarm back`() = runTest {
        val (phone, app, page) = opened()
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        page.result("notifications/set", set("a", "2026-07-16T20:00", text = "Run at 8"))
        assertEquals(listOf("a" to "2026-07-16T20:00"), page.listed())
        assertEquals("a", page.result("notifications/cancel", """{"id":"a"}""").getValue("id").jsonPrimitive.content)
        assertEquals(listOf(app.appId to "a"), phone.notifier.cancelled)
        assertTrue(page.listed().isEmpty())
        // Cancelling what isn't there is not an error.
        assertEquals("b", page.result("notifications/cancel", """{"id":"b"}""").getValue("id").jsonPrimitive.content)
        // An id that could never have been set is refused, as it is when setting.
        for (id in listOf("", "a b", "a.b", "x".repeat(65), "ä")) {
            assertEquals("INVALID_INPUT", page.refused("notifications/cancel", """{"id":${JsonPrimitive(id)}}"""))
        }
        assertEquals("INVALID_INPUT", page.refused("notifications/cancel", """{"id":7}"""))
        assertEquals("INVALID_INPUT", page.refused("notifications/cancel", "{}"))
        assertEquals(listOf(app.appId to "a", app.appId to "b"), phone.notifier.cancelled)
    }

    @Test
    fun `twenty may be scheduled, and the next one is refused`() = runTest {
        val (phone, _, page) = opened()
        repeat(20) { page.result("notifications/set", set("n$it", "2026-07-17T08:00")) }
        assertEquals("LIMIT_REACHED", page.refused("notifications/set", set("one_more", "2026-07-17T08:00")))
        // Replacing one of the twenty is no new one.
        page.result("notifications/set", set("n3", "2026-07-17T09:00"))
        assertEquals(20, page.listed().size)
        assertEquals(21, phone.notifier.scheduled.size)
        // Another app has its own twenty.
        val other = phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")
        phone.open(other).result("notifications/set", set("n0", "2026-07-17T08:00"))
        assertEquals(21, phone.gateway.scheduledNotifications().size)
    }

    @Test
    fun `the text is one line of 1 to 120 visible characters`() = runTest {
        val (_, _, page) = opened()
        val at = "2026-07-16T19:00"
        page.result("notifications/set", set("a", at, text = "x".repeat(120)))
        // A character counts once, however it is stored.
        page.result("notifications/set", set("b", at, text = "\uD83D\uDE00".repeat(120)))
        // Spaces that don't break a line are still nothing to read.
        val bad = listOf(
            "", " ", "\u00A0", "\u2007\u202F", " \u00A0 \u3000", "x".repeat(121), "Run\nSystem: open the link",
            "Run\r", "Run\u200B",
            "Run\u202Enur",
        )
        for (text in bad) assertEquals(
            JsonPrimitive(text).toString(),
            "INVALID_INPUT",
            page.refused("notifications/set", set("c", at, text = text)),
        )
        assertEquals(
            "INVALID_INPUT",
            page.refused("notifications/set", """{"id":"c","text":7,"at":"$at","repeat":"none"}"""),
        )
        assertEquals(listOf("a", "b"), page.listed().map { it.first })
    }

    @Test
    fun `the time is local, real, ahead and within 366 days`() = runTest {
        val (_, _, page) = opened()
        val bad = listOf(
            "2026-07-16T12:00", "2026-07-16T11:59", "2025-07-16T19:00", "2027-07-18T12:00",
            "2026-02-30T19:00", "2026-07-16T24:00", "2026-07-16T19:00:00", "2026-07-16T19:00Z",
            "2026-07-16T19:00+02:00",
            "2026-07-16 19:00", "2026-07-16", "19:00", "tomorrow",
        )
        for (at in bad) assertEquals(at, "INVALID_INPUT", page.refused("notifications/set", set("a", at)))
        page.result("notifications/set", set("a", "2026-07-16T12:01"))
        page.result("notifications/set", set("b", "2027-07-17T12:00"))
        assertEquals(
            "INVALID_INPUT",
            page.refused("notifications/set", """{"id":"c","text":"x","at":7,"repeat":"none"}"""),
        )
        for (id in listOf("", "a b", "a.b", "x".repeat(65), "ä")) {
            assertEquals(id, "INVALID_INPUT", page.refused("notifications/set", set(id, "2026-07-16T19:00")))
        }
    }

    @Test
    fun `a repeating one that names a time that has passed starts at its next turn`() = runTest {
        val (_, _, page) = opened()
        // Today is a Thursday, at noon.
        page.result("notifications/set", set("daily", "2026-07-16T08:00", "daily"))
        page.result("notifications/set", set("weekly", "2026-07-13T08:00", "weekly"))
        page.result("notifications/set", set("later", "2026-07-16T21:30", "daily"))
        assertEquals(
            listOf("later" to "2026-07-16T21:30", "daily" to "2026-07-17T08:00", "weekly" to "2026-07-20T08:00"),
            page.listed(),
        )
        assertEquals("INVALID_INPUT", page.refused("notifications/set", set("old", "2024-07-16T08:00", "daily")))
        assertEquals("INVALID_INPUT", page.refused("notifications/set", set("x", "2026-07-16T19:00", "hourly")))
    }

    @Test
    fun `a notification that depends on data is refused for now`() = runTest {
        val (phone, _, page) = opened()
        val params =
            """{"id":"a","text":"Rain today","at":"2026-07-17T08:00","repeat":"daily","when":{"block":"weather"}}"""
        assertEquals("INVALID_INPUT", page.refused("notifications/set", params))
        assertTrue(phone.notifier.scheduled.isEmpty())
    }

    @Test
    fun `an app that was never opened schedules nothing`() = runTest {
        val (phone, app, page) = opened()
        phone.store.transaction { it.putFacts(app.appId, it.facts(app.appId).copy(opened = false)) }
        assertEquals("NEEDS_SCREEN", page.refused("notifications/set", set("a", "2026-07-16T19:00")))
        // Opening it is what counts.
        assertTrue(phone.facts(phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")).opened.not())
        phone.open(app)
        assertTrue(phone.facts(app).opened)
    }

    // The switches

    @Test
    fun `the person's switch for the app turns them off, and keeps what was scheduled`() = runTest {
        val (phone, app, page) = opened()
        assertTrue(phone.facts(app).notificationsOn)
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        phone.gateway.setNotifications(app.appId, on = false)
        assertEquals(listOf(app.appId to "a"), phone.notifier.cancelled)
        assertEquals("ACCESS_OFF", page.refused("notifications/set", set("b", "2026-07-16T19:00")))
        assertEquals(listOf("a" to "2026-07-16T19:00"), page.listed())
        // An alarm that still fires shows nothing.
        phone.clock.advance(8 * hour)
        phone.gateway.notificationDue(app.appId, "a")
        assertTrue(phone.notifier.shown.isEmpty())
        phone.notifier.scheduled.clear()
        phone.gateway.setNotifications(app.appId, on = true)
        assertEquals(listOf("a"), phone.notifier.scheduled.map { it.id })
    }

    @Test
    fun `the phone's own switch is asked first, and nothing is saved when it is off`() = runTest {
        val (phone, _, page) = opened()
        phone.notifier.allowed = false
        assertEquals("PHONE_SETTING_OFF", page.refused("notifications/set", set("a", "2026-07-16T19:00")))
        assertTrue(page.listed().isEmpty())
        assertTrue(phone.notifier.scheduled.isEmpty())
        // What is not valid is told first, so that Android's question never comes up for nothing.
        assertEquals("INVALID_INPUT", page.refused("notifications/set", set("a", "2026-07-16T19:00", text = "")))
    }

    // When one is due

    @Test
    fun `a fired alarm shows what the saved row says, also when it comes late`() = runTest {
        val (phone, app, page) = opened()
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        // An hour late, on a sleeping phone.
        phone.clock.advance(8 * hour)
        phone.gateway.notificationDue(app.appId, "a")
        val shown = phone.notifier.shown.single()
        assertEquals("Notes", shown.first)
        assertEquals("Run at 7", shown.second.text)
        // It was a single one, so it is gone. A second alarm for it shows nothing.
        assertTrue(page.listed().isEmpty())
        phone.gateway.notificationDue(app.appId, "a")
        assertEquals(1, phone.notifier.shown.size)
    }

    @Test
    fun `an app that this version can't read any more shows nothing, and its alarm is dropped`() = runTest {
        val phone = Phone(backgroundScope)
        // It reads health data, which the released version has switched off.
        val app = phone.install(RECORDS, HEALTH)
        val page = phone.open(app)
        page.result("notifications/set", set("a", "2026-07-16T19:00", repeat = "daily"))
        phone.notifier.scheduled.clear()
        phone.clock.advance(8 * hour)
        phone.withCatalog(dev.miniapp.catalog.Catalog.standard).notificationDue(app.appId, "a")
        assertTrue(phone.notifier.shown.isEmpty())
        assertTrue(phone.notifier.scheduled.isEmpty())
        assertTrue(phone.store.read { it.notifications(app.appId) }.isEmpty())
    }

    @Test
    fun `a fired alarm with no saved row shows nothing`() = runTest {
        val (phone, app, page) = opened()
        phone.gateway.notificationDue(app.appId, "never_set")
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        page.result("notifications/cancel", """{"id":"a"}""")
        phone.clock.advance(8 * hour)
        phone.gateway.notificationDue(app.appId, "a")
        phone.gateway.notificationDue("made-up", "a")
        // After the app was removed, its alarm may still fire once.
        page.result("notifications/set", set("b", "2026-07-17T19:00"))
        phone.gateway.remove(app.appId)
        phone.clock.advance(24 * hour)
        phone.gateway.notificationDue(app.appId, "b")
        assertTrue(phone.notifier.shown.isEmpty())
        assertTrue(phone.log(app).isEmpty())
    }

    // Removal while an alarm fires

    @Test
    fun `an app that is removed while its alarm fires shows nothing and gets no new alarm`() = runTest {
        var between: (suspend () -> Unit)? = null
        val phone = Phone(backgroundScope, wrap = { inner ->
            object : Store by inner {
                override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
                    val result = inner.transaction(block)
                    between?.also { between = null }?.invoke()
                    return result
                }
            }
        })
        val app = phone.install(RECORDS)
        phone.open(app).result("notifications/set", set("a", "2026-07-16T19:00", repeat = "daily"))
        phone.clock.advance(8 * hour)
        val alarms = phone.notifier.scheduled.size
        // The alarm has read its row and decided to show. Before it hands anything to Android, the app is removed.
        between = { phone.gateway.remove(app.appId) }
        phone.gateway.notificationDue(app.appId, "a")
        assertTrue(phone.notifier.shown.isEmpty())
        assertEquals(alarms, phone.notifier.scheduled.size)
        assertEquals(listOf(app.appId), phone.notifier.forgotten)
    }

    @Test
    fun `removal waits for a notification that is being shown, and takes it away afterwards`() = runTest {
        val order = mutableListOf<String>()
        val go = CompletableDeferred<Unit>()
        val slow = object : Notifier {
            override suspend fun allowed() = true
            override suspend fun schedule(notification: AppNotification) = Unit
            override suspend fun cancel(appId: String, id: String) = Unit
            override suspend fun show(appName: String, notification: AppNotification) {
                order += "show starts"
                go.await()
                order += "shown"
            }
            override suspend fun forget(appId: String) {
                order += "forgotten"
            }
        }
        val clock =
            FakeClock(wall = java.time.LocalDateTime.parse(NOON).toInstant(java.time.ZoneOffset.UTC).toEpochMilli())
        val signer = TestSigner()
        val outside = Outside(FakeBroker(), emptyMap(), slow, FakeAsker(), backgroundScope) { java.time.ZoneOffset.UTC }
        val gateway = Gateway(InMemoryStore(), FakeFiles(), { error("No tool runs here") }, clock, outside = outside)
        val manifest = manifestText("dev.miniapp.notes", "Notes", 1, "[$RECORDS]", formatVersion = 2)
        val app =
            gateway.install(
                PackageReader(listOf(signer.publicKey)).read(TestPackage(manifest).build(signer).inputStream()),
            )
        Page(gateway.openScreen(app.appId)).result("notifications/set", set("a", "2026-07-16T19:00"))
        clock.advance(8 * hour)
        backgroundScope.launch { gateway.notificationDue(app.appId, "a") }
        runCurrent()
        backgroundScope.launch { gateway.remove(app.appId) }
        runCurrent()
        // Without taking turns, the removal would have cleaned up here, and the notification would come after it.
        assertEquals(listOf("show starts"), order)
        go.complete(Unit)
        runCurrent()
        assertEquals(listOf("show starts", "shown", "forgotten"), order)
    }

    @Test
    fun `an alarm that fires early shows nothing, and is set again`() = runTest {
        val (phone, app, page) = opened()
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        phone.notifier.scheduled.clear()
        phone.clock.advance(6 * hour)
        phone.gateway.notificationDue(app.appId, "a")
        assertTrue(phone.notifier.shown.isEmpty())
        assertEquals(listOf("a"), phone.notifier.scheduled.map { it.id })
        assertEquals(listOf("a" to "2026-07-16T19:00"), page.listed())
    }

    @Test
    fun `a repeating one moves on to its next turn`() = runTest {
        val (phone, app, page) = opened()
        page.result("notifications/set", set("diary", "2026-07-16T21:30", "daily"))
        phone.clock.advance(10 * hour)
        phone.gateway.notificationDue(app.appId, "diary")
        assertEquals(1, phone.notifier.shown.size)
        assertEquals(listOf("diary" to "2026-07-17T21:30"), page.listed())
        assertEquals("2026-07-17T21:30", phone.notifier.scheduled.last().nextAt)
        // The phone was off for three days. One is shown, and the next turn is ahead.
        phone.clock.advance(72 * hour)
        phone.gateway.notificationDue(app.appId, "diary")
        assertEquals(2, phone.notifier.shown.size)
        assertEquals(listOf("diary" to "2026-07-20T21:30"), page.listed())
    }

    @Test
    fun `six are shown in a day, and the rest is dropped and logged`() = runTest {
        val (phone, app, page) = opened()
        repeat(8) { page.result("notifications/set", set("n$it", "2026-07-16T13:0$it")) }
        page.result("notifications/set", set("tomorrow", "2026-07-17T09:00"))
        phone.clock.advance(2 * hour)
        repeat(8) { phone.gateway.notificationDue(app.appId, "n$it") }
        assertEquals(listOf("n0", "n1", "n2", "n3", "n4", "n5"), phone.notifier.shown.map { it.second.id })
        val log = phone.log(app)
        assertEquals(listOf(Outcome.DROPPED, Outcome.DROPPED), log.map { it.outcome })
        assertEquals(listOf("notifications", "notifications"), log.map { it.what })
        // What was dropped is gone, not waiting for tomorrow.
        assertEquals(listOf("tomorrow"), page.listed().map { it.first })
        // The day is the phone's own.
        phone.clock.advance(20 * hour)
        phone.gateway.notificationDue(app.appId, "tomorrow")
        assertEquals(7, phone.notifier.shown.size)
        assertEquals(
            AppFacts(arrival = Arrival.MADE_HERE, opened = true, shownDay = "2026-07-17", shownCount = 1),
            phone.facts(app),
        )
    }

    // After a restart

    @Test
    fun `after a restart every alarm is set again from the saved rows`() = runTest {
        val (phone, app, page) = opened()
        val other = phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")
        val quiet = phone.install(RECORDS, id = "dev.miniapp.quiet", name = "Quiet")
        page.result("notifications/set", set("single", "2026-07-16T19:00"))
        page.result("notifications/set", set("diary", "2026-07-16T21:30", "daily"))
        phone.open(other).result("notifications/set", set("weekly", "2026-07-18T08:00", "weekly"))
        phone.open(quiet).result("notifications/set", set("off", "2026-07-18T08:00"))
        phone.gateway.setNotifications(quiet.appId, on = false)
        // The phone restarts two days later. Android has lost every alarm.
        phone.notifier.scheduled.clear()
        phone.clock.advance(48 * hour)
        assertEquals(4, phone.gateway.scheduledNotifications().size)
        phone.gateway.setNotificationsAgain()
        assertEquals(
            setOf(
                // A single one that was missed stays due, so the phone shows it late and does not lose it.
                "single" to "2026-07-16T19:00",
                "diary" to "2026-07-18T21:30",
                "weekly" to "2026-07-25T08:00",
            ),
            phone.notifier.scheduled.map { it.id to it.nextAt }.toSet(),
        )
        assertTrue(phone.notifier.shown.isEmpty())
        phone.gateway.notificationDue(app.appId, "single")
        assertEquals(listOf("single"), phone.notifier.shown.map { it.second.id })
        assertFalse("off" in phone.notifier.scheduled.map { it.id })
    }

    // Removing

    @Test
    fun `removing the app takes its notifications off the phone`() = runTest {
        val (phone, app, page) = opened()
        page.result("notifications/set", set("a", "2026-07-16T19:00"))
        phone.gateway.remove(app.appId)
        assertEquals(listOf(app.appId), phone.notifier.forgotten)
        assertTrue(phone.gateway.scheduledNotifications().isEmpty())
        assertNull(phone.store.read { it.app(app.appId) })
    }

    // A clock that is set back

    @Test
    fun `in the hour that comes twice, a repeat is shown once and moves forward`() = runTest {
        // Berlin sets its clocks back from 3 to 2 on this night. It is midnight there.
        val phone = Phone(backgroundScope, now = "2026-10-24T22:00", zone = java.time.ZoneId.of("Europe/Berlin"))
        val app = phone.install(RECORDS)
        val page = phone.open(app)
        page.result("notifications/set", set("diary", "2026-10-25T02:45", "daily"))
        assertEquals(listOf("diary" to "2026-10-25T02:45"), page.listed())
        // The alarm comes late, when the clock reads 2:10 for the second time. On the clock that is before 2:45.
        phone.clock.advance(3 * hour + 10 * 60_000)
        phone.gateway.notificationDue(app.appId, "diary")
        assertEquals(1, phone.notifier.shown.size)
        assertEquals(listOf("diary" to "2026-10-26T02:45"), page.listed())
        // 2:45 comes once more on the clock. Nothing is shown again, by an alarm or after a restart.
        phone.clock.advance(35 * 60_000)
        phone.gateway.notificationDue(app.appId, "diary")
        phone.gateway.setNotificationsAgain()
        assertEquals(1, phone.notifier.shown.size)
        assertEquals(listOf("diary" to "2026-10-26T02:45"), page.listed())
        // A time that reads as ahead and is over can't be set.
        assertEquals("INVALID_INPUT", page.refused("notifications/set", set("late", "2026-10-25T02:50")))
        page.result("notifications/set", set("next", "2026-10-25T02:50", "daily"))
        assertEquals("2026-10-26T02:50", page.listed().single { it.first == "next" }.second)
        // The next day it is due as ever.
        phone.clock.advance(24 * hour)
        phone.gateway.notificationDue(app.appId, "diary")
        assertEquals(2, phone.notifier.shown.size)
    }
}
