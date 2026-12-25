package dev.miniapp.platform

import dev.miniapp.catalog.Catalog
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.room3.useReaderConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.catalog.StandIn
import dev.miniapp.core.Answer
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Gateway
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Outside
import dev.miniapp.core.Question
import dev.miniapp.core.Reply
import dev.miniapp.core.testing.FakeBroker
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.install.Remover
import dev.miniapp.platform.notify.Alarms
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.notify.DueReceiver
import dev.miniapp.platform.notify.NotificationPermission
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Blocks and notifications with the real gateway, database, page and notifier. Only the companion is a fake, because
 * this app has no internet and the tests must not need any. The questions are answered here as the sheet would. How the
 * sheet guards its buttons is in [QuestionSheetTest].
 */
@RunWith(AndroidJUnit4::class)
class BlocksTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val broker = FakeBroker()
    private val asker = PlatformAsker(Catalog.standard.withEverythingReleased())
    private val clock = FakeClock(wall = System.currentTimeMillis())
    private val notifier = AppNotifier(context, NotificationPermission(context), Alarms(context), ZoneId::systemDefault)
    private val outside = Outside(broker, emptyMap(), notifier, asker, scope)
    private val platform = TestPlatform(outside = outside, clock = clock)
    private val gateway = platform.gateway
    private val fixtures = Json.parseToJsonElement("""{"fixtures":[]}""")

    /** The made-up answer that is packed with the catalog. The gateway refuses one that doesn't fit the catalog. */
    private val madeUp: suspend (String, String, JsonObject) -> Reply = { block, operation, _ ->
        Reply.Ok(StandIn.of(block, operation)!!.case(StandIn.OK, java.time.Clock.systemDefaultZone())!!.data!!)
    }

    init {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun close() {
        runBlocking { for (app in gateway.apps()) notifier.forget(app.appId) }
        scope.cancel()
        platform.close()
    }

    private suspend fun install(vararg access: String, name: String = "Run planner") =
        platform.install(manifest(name, *access), PAGE)

    /** Waits for the platform's question, as the sheet shows it. */
    private suspend fun question() = withTimeout(TIMEOUT) {
        while (asker.open.value == null) delay(20)
        asker.open.value!!
    }

    /** What the page was sent later, by a ticket. Waits until there are [count] such messages. */
    private suspend fun OpenPage.late(count: Int = 1): List<JsonObject> = withTimeout(TIMEOUT) {
        var all: List<JsonObject>
        do {
            delay(20)
            val text = Json.decodeFromString<String>(run("JSON.stringify(window.late)"))
            all = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }
        } while (all.size < count)
        all
    }

    private suspend fun OpenPage.ready() = withTimeout(TIMEOUT) { while (run("window.ready === true") != "true") delay(20) }

    private suspend fun OpenPage.send(method: String, params: String) {
        run("send('$method', $params)")
    }

    private fun JsonObject.reason() =
        getValue("params").jsonObject["error"]?.jsonObject?.get("data")?.jsonObject?.get("reason")?.toString()?.trim('"')

    private fun JsonObject.hasResult() = "result" in getValue("params").jsonObject

    private suspend fun state(app: InstalledApp, block: String) = platform.store.read { it.grant(app.appId, block) }?.state

    // The question

    @Test
    fun allowingABlockAnswersTheCallThatAsked() = runBlocking<Unit> {
        broker.call = madeUp
        val app = install(WEATHER)
        val page = platform.open(app).also { it.ready() }
        page.send("blocks/call", FORECAST)
        val open = question()
        assertEquals("Let Run planner use Weather?", open.words.title)
        // Nothing is asked of the service before the yes.
        assertTrue(broker.calls.isEmpty())
        open.answer(Answer(allowed = true))
        assertTrue(page.late().single().hasResult())
        assertEquals("weather" to "forecast", broker.calls.single().let { it.first to it.second })
        assertEquals(GrantState.ALLOWED, state(app, "weather"))
        // The next call asks nobody.
        page.send("blocks/call", PAST_DAYS)
        assertTrue(page.late(2).last().hasResult())
        assertNull(asker.open.value)
        page.close()
    }

    @Test
    fun notNowStaysAndTheAppCantBringTheQuestionBack() = runBlocking<Unit> {
        broker.call = madeUp
        val app = install(WEATHER)
        val page = platform.open(app).also { it.ready() }
        page.send("blocks/call", FORECAST)
        // Closing the sheet is the same as "Not now".
        question().close()
        assertEquals("ACCESS_OFF", page.late().single().reason())
        repeat(3) { page.send("blocks/call", FORECAST) }
        delay(500)
        assertNull("it asked again", asker.open.value)
        assertTrue(broker.calls.isEmpty())
        assertEquals(GrantState.OFF, state(app, "weather"))
        // Only the person can turn it on, on the access screen.
        gateway.setBlockAccess(app.appId, "weather", on = true)
        page.send("blocks/call", PAST_DAYS)
        withTimeout(TIMEOUT) { while (broker.calls.isEmpty()) delay(20) }
        page.close()
    }

    @Test
    fun switchingOffTakesEffectAtTheNextCall() = runBlocking<Unit> {
        broker.call = madeUp
        val app = install(WEATHER)
        gateway.setBlockAccess(app.appId, "weather", on = true)
        val page = platform.open(app).also { it.ready() }
        page.send("blocks/call", FORECAST)
        assertTrue(page.late().single().hasResult())
        gateway.setBlockAccess(app.appId, "weather", on = false)
        // Also for what it had asked before and was kept: off is off.
        page.send("blocks/call", FORECAST)
        page.send("blocks/call", PAST_DAYS)
        delay(500)
        assertEquals(1, broker.calls.size)
        assertNull(asker.open.value)
        val all = page.run("JSON.stringify(window.got) + JSON.stringify(window.late)")
        assertTrue(all, "ACCESS_OFF" in all)
        page.close()
    }

    @Test
    fun anOwnAddressIsAskedAboutInItsOwnWordsAndStrongerOnesForSomeoneElsesApp() = runBlocking<Unit> {
        broker.get = { Reply.Ok(fixtures) }
        val mine = install(WEB, name = "Club board")
        val page = platform.open(mine).also { it.ready() }
        page.send("web/get", """{"url":"${ADDRESS}fixtures"}""")
        val asked = question()
        assertEquals("Let Club board connect to this address?", asked.words.title)
        assertEquals(listOf(ADDRESS), asked.words.addresses)
        assertFalse((asked.question as Question.UseAddress).chosenBySomeoneElse)
        asked.answer(Answer(allowed = true))
        assertTrue(page.late().single().hasResult())
        assertEquals(listOf("${ADDRESS}fixtures"), broker.urls)
        page.close()

        val theirs = platform.install(manifest("Club runs", WEB, id = "dev.miniapp.fixture.theirs"), PAGE, dev.miniapp.core.Arrival.FILE)
        val other = platform.open(theirs).also { it.ready() }
        other.send("web/get", """{"url":"${ADDRESS}fixtures"}""")
        val stronger = question()
        assertEquals("Someone else chose this address.", stronger.words.lines.last())
        stronger.close()
        assertEquals("ACCESS_OFF", other.late().single().reason())
        assertEquals(1, broker.urls.size)
        other.close()
    }

    @Test
    fun theQuestionGoesAwayWhenThePageCloses() = runBlocking<Unit> {
        val app = install(WEATHER)
        val page = platform.open(app).also { it.ready() }
        page.send("blocks/call", FORECAST)
        val open = question()
        page.close()
        withTimeout(TIMEOUT) { while (asker.open.value != null) delay(20) }
        // A tap that was under way finds nothing to answer.
        open.answer(Answer(allowed = true))
        delay(200)
        assertTrue(state(app, "weather") != GrantState.ALLOWED)
        assertTrue(broker.calls.isEmpty())
    }

    // The companion

    @Test
    fun withoutANetworkOrWithABusyServiceTheAppIsToldWhich() = runBlocking<Unit> {
        val app = install(WEATHER)
        gateway.setBlockAccess(app.appId, "weather", on = true)
        val page = platform.open(app).also { it.ready() }
        broker.call = { _, _, _ -> Reply.Offline }
        page.send("blocks/call", FORECAST)
        assertEquals("OFFLINE", page.late().single().reason())
        broker.call = { _, _, _ -> Reply.Limited(30) }
        page.send("blocks/call", PAST_DAYS)
        val limited = page.late(2).last()
        assertEquals("LIMIT_REACHED", limited.reason())
        assertTrue(limited.toString(), "\"retryAfterSeconds\":30" in limited.toString())
        // The log says what happened, without the answer.
        val log = gateway.appAccess(app.appId).log
        assertEquals(2, log.size)
        page.close()
    }

    @Test
    fun aMissingCompanionIsSaidInThePlatformsWords() = runBlocking<Unit> {
        val app = install(WEATHER)
        gateway.setBlockAccess(app.appId, "weather", on = true)
        val page = platform.open(app).also { it.ready() }
        broker.call = { _, _, _ -> Reply.Unavailable("This needs the MiniApps Assistant app, which isn't on this phone.") }
        page.send("blocks/call", FORECAST)
        val late = page.late().single()
        assertEquals("SERVICE_FAILED", late.reason())
        assertTrue(late.toString(), "needs the MiniApps Assistant app" in late.toString())
        page.close()
    }

    // A page that loads again

    @Test
    fun anAnswerForThePageBeforeAReloadNeverReachesThePageAfterIt() = runBlocking<Unit> {
        val answer = CompletableDeferred<Reply>()
        val asked = CompletableDeferred<Unit>()
        broker.call = { _, _, _ ->
            asked.complete(Unit)
            answer.await()
        }
        val app = install(WEATHER)
        gateway.setBlockAccess(app.appId, "weather", on = true)
        val page = platform.open(app).also { it.ready() }
        page.send("blocks/call", FORECAST)
        withTimeout(TIMEOUT) { asked.await() }
        assertTrue("it got a ticket", "ticket" in page.run("JSON.stringify(window.got)"))

        page.run("window.old = true; 0")
        withContext(Dispatchers.Main) { page.page.view.reload() }
        withTimeout(TIMEOUT) { while (page.run("window.old === undefined && window.ready === true") != "true") delay(20) }
        // The new page counts its requests from 1 again, so only where an answer goes can keep the two apart.
        broker.call = { _, _, _ -> Reply.Offline }
        page.send("blocks/call", PAST_DAYS)
        val own = page.late().single()
        assertEquals("OFFLINE", own.reason())

        // The answer to the page that is gone comes now.
        answer.complete(madeUp("weather", "forecast", JsonObject(emptyMap())))
        delay(1_000)
        val all = page.late()
        assertEquals("only its own answer: $all", 1, all.size)
        assertFalse(all.single().hasResult())
        page.close()
    }

    // Notifications

    private fun inAnHour() = LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.MINUTES).toString()

    private fun alarmSet(app: InstalledApp, id: String) = listOf("awake", "asleep").all { kind ->
        PendingIntent.getBroadcast(
            context, 0, Intent(context, DueReceiver::class.java).setData(Alarms.address(app.appId, id, kind)),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) != null
    }

    private fun shown(app: InstalledApp) = context.getSystemService(NotificationManager::class.java).activeNotifications
        .filter { it.id == AppNotifier.NOTICE_ID && it.tag?.startsWith(app.appId + "/") == true }

    private suspend fun schedule(app: InstalledApp, id: String = "rain", repeat: String = "none") {
        val page = platform.open(app).also { it.ready() }
        page.send("notifications/set", """{"id":"$id","text":"Rain today","at":"${inAnHour()}","repeat":"$repeat"}""")
        withTimeout(TIMEOUT) { while (gateway.scheduledNotifications().none { it.id == id }) delay(20) }
        withTimeout(TIMEOUT) { while (!alarmSet(app, id)) delay(20) }
        page.close()
    }

    @Test
    fun aNotificationIsSetFromTheOpenAppAndShownQuietlyWhenItIsDue() = runBlocking<Unit> {
        val app = install(RECORDS)
        schedule(app)
        // Too early: Android may deliver an alarm before its time. The saved time decides.
        gateway.notificationDue(app.appId, "rain")
        delay(SETTLE_MILLIS)
        assertTrue("a notification was shown before its saved time", shown(app).isEmpty())
        clock.wall += 2 * 60 * 60 * 1000
        gateway.notificationDue(app.appId, "rain")
        // Android lists a notification a moment after it was handed over.
        withTimeout(TIMEOUT) { while (shown(app).isEmpty()) delay(20) }
        val notice = shown(app).single()
        assertEquals(AppNotifier.tag(app.appId, "rain"), notice.tag)
        assertEquals("Run planner", notice.notification.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals("Rain today", notice.notification.extras.getString(android.app.Notification.EXTRA_TEXT))
        // Quiet: no sound, and it doesn't pop up over what the person is doing.
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(AppNotifier.channel(app.appId))
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals("Run planner", channel.name.toString())
        // A locked phone that hides private notifications shows no line of the app.
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, notice.notification.visibility)
        assertNull(notice.notification.publicVersion.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertNotNull(notice.notification.contentIntent)
        // It was for one time, so nothing is left to come.
        assertTrue("a notification for one time was still scheduled after it was shown", gateway.scheduledNotifications().isEmpty())
        // A second alarm for the same time shows nothing more.
        context.getSystemService(NotificationManager::class.java).cancel(notice.tag, notice.id)
        // Android also takes a notification off its list a moment after it was cancelled.
        withTimeout(TIMEOUT) { while (shown(app).isNotEmpty()) delay(20) }
        gateway.notificationDue(app.appId, "rain")
        // The same moment that the first one needed to appear.
        delay(SETTLE_MILLIS)
        assertTrue("a second alarm for the same time showed a notification again", shown(app).isEmpty())
    }

    @Test
    fun aNotificationOfAnAppWhoseSwitchIsOffIsNotShown() = runBlocking<Unit> {
        val app = install(RECORDS)
        schedule(app, repeat = "daily")
        gateway.setNotifications(app.appId, false)
        clock.wall += 2 * 60 * 60 * 1000
        gateway.notificationDue(app.appId, "rain")
        assertTrue(shown(app).isEmpty())
    }

    @Test
    fun afterARestartTheAlarmsAreSetAgainFromWhatIsSaved() = runBlocking<Unit> {
        val app = install(RECORDS)
        schedule(app, "rain", repeat = "daily")
        schedule(app, "walk")
        // What a restart of the phone does: Android forgets every alarm, and the process is new.
        for (id in listOf("rain", "walk")) Alarms(context).cancel(app.appId, id)
        assertFalse(alarmSet(app, "rain") || alarmSet(app, "walk"))
        val restarted = Gateway(
            platform.store, dev.miniapp.platform.data.DiskAppFiles(context.filesDir.resolve("test-miniapps")),
            { error("No tool runs here") }, clock,
            outside = Outside(broker, emptyMap(), AppNotifier(context, NotificationPermission(context), Alarms(context), ZoneId::systemDefault), asker, scope),
        )
        restarted.setNotificationsAgain()
        assertTrue(alarmSet(app, "rain") && alarmSet(app, "walk"))
        assertEquals(setOf("rain", "walk"), restarted.scheduledNotifications().map(AppNotification::id).toSet())
    }

    // Removal

    @Test
    fun removingAnAppLeavesNothingOfItsBlocksAndNotifications() = runBlocking<Unit> {
        broker.call = madeUp
        val app = install(RECORDS, WEATHER, WEB)
        val kept = install(RECORDS, WEATHER, name = "Other")
        for (each in listOf(app, kept)) {
            gateway.setBlockAccess(each.appId, "weather", on = true)
            val page = platform.open(each).also { it.ready() }
            page.send("blocks/call", FORECAST)
            assertTrue(page.late().single().hasResult())
            page.close()
            schedule(each, repeat = "daily")
        }
        gateway.setBlockAccess(app.appId, Grant.WEB, on = true)
        // One of them is on the screen already.
        clock.wall += 2 * 60 * 60 * 1000
        gateway.notificationDue(app.appId, "rain")
        gateway.notificationDue(kept.appId, "rain")
        // Android lists a notification a moment after it was handed over.
        withTimeout(TIMEOUT) { while (shown(app).isEmpty() || shown(kept).isEmpty()) delay(20) }
        assertEquals(1, shown(app).size)
        assertTrue(alarmSet(app, "rain"))

        Remover(gateway, listOf(notifier)).remove(app.appId)

        for (table in listOf("grants", "facts", "cached", "request_log", "request_times", "notifications")) {
            assertEquals(table, 0, rows(table, app.appId))
        }
        assertFalse(alarmSet(app, "rain"))
        assertTrue(shown(app).isEmpty())
        val manager = context.getSystemService(NotificationManager::class.java)
        assertNull(manager.getNotificationChannel(AppNotifier.channel(app.appId)))
        assertFalse(app.appId in notifier.appIds())
        // An alarm that was already on its way finds no row, and shows nothing.
        gateway.notificationDue(app.appId, "rain")
        assertTrue(shown(app).isEmpty())

        // The other app keeps all of its own.
        assertEquals(GrantState.ALLOWED, state(kept, "weather"))
        assertTrue(rows("cached", kept.appId) > 0 && rows("request_log", kept.appId) > 0)
        assertTrue(alarmSet(kept, "rain"))
        assertEquals(1, shown(kept).size)
        assertNotNull(manager.getNotificationChannel(AppNotifier.channel(kept.appId)))
    }

    private suspend fun rows(table: String, appId: String): Int = platform.database.useReaderConnection { connection ->
        connection.usePrepared("SELECT COUNT(*) FROM $table WHERE appId = '$appId'") { it.step(); it.getInt(0) }
    }

    companion object {
        const val TIMEOUT = 20_000L
        /** Longer than Android takes to list a notification on the emulator. */
        const val SETTLE_MILLIS = 500L
        const val RECORDS = """{"capability":"records","reason":"Keeps your runs."}"""
        const val WEATHER =
            """{"capability":"block","name":"weather","operations":["forecast","past_days"],"reason":"Shows the weather."}"""
        const val ADDRESS = "https://api.example.org/v1/"
        const val WEB = """{"capability":"web","addresses":["$ADDRESS"],"reason":"Loads the fixtures."}"""
        const val FORECAST = """{"block":"weather","operation":"forecast","params":{"latitude":52.52,"longitude":13.4,"days":2}}"""
        const val PAST_DAYS = """{"block":"weather","operation":"past_days","params":{"latitude":52.52,"longitude":13.4,"days":2}}"""

        fun manifest(name: String, vararg access: String, id: String = "dev.miniapp.fixture." + name.lowercase().filter { it.isLetter() }) = """
            {"formatVersion": 2, "id": "$id", "name": "$name", "version": "1.0", "versionCode": 1,
             "access": ${access.joinToString(",", "[", "]")}, "dataTypes": [], "tools": []}
        """

        /** A page that sends what the test tells it to, and keeps what it is answered at once and later. */
        val PAGE = mapOf(
            "index.html" to """<!doctype html><meta charset="utf-8"><title>Fixture</title><script src="app.js"></script>""",
            "app.js" to """
                window.got = [];
                window.late = [];
                let nextId = 1;
                const post = (message) => miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
                miniappHost.onmessage = ({ data }) => {
                  const message = JSON.parse(data);
                  (message.id === undefined ? window.late : window.got).push(message);
                };
                window.send = (method, params) => { post({ id: nextId++, method, params }); };
                post({ method: 'notifications/initialized' });
                window.ready = true;
            """.trimIndent(),
        )
    }
}
