package dev.miniapp.platform

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Answer
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Outside
import dev.miniapp.core.Reply
import dev.miniapp.core.testing.FakeBroker
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.connections.AndroidLocation
import dev.miniapp.platform.connections.LOCATION
import dev.miniapp.platform.connections.LocationBlock
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.connections.TouchGuard
import dev.miniapp.platform.connections.awaitOnce
import dev.miniapp.platform.notify.Alarms
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.notify.NotificationPermission
import dev.miniapp.platform.ui.question.Asking
import dev.miniapp.platform.ui.question.AskingViewModel
import dev.miniapp.platform.ui.question.QuestionSheet
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * The location block with the real gateway, database, page and Android's own location service. The position is one
 * that the test gives Android, as a developer's phone allows.
 *
 * Android gives a position only to an app that is on the screen, so the tests that read one keep the main screen open,
 * as it is when a person uses a mini-app.
 *
 * The tests run by name. Those without Android's permission come first: taking a permission away again would end the
 * test's own process, so it is only ever given here. Whoever runs the tests takes it away before they start, or
 * installs the app anew, and a test that needs it missing fails when it is there, so that it can't pass unseen.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LocationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val manager = context.getSystemService(LocationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val everything = Catalog.standard.withEverythingReleased()
    private val asker = PlatformAsker(everything)
    private val broker = FakeBroker()
    private val notifier = AppNotifier(context, NotificationPermission(context), Alarms(context), ZoneId::systemDefault)
    private val phone = AndroidLocation(context)

    private val permission = LocationPermission(::granted)
    private val platform = TestPlatform(
        outside = Outside(broker, mapOf(LOCATION to LocationBlock(phone, permission)), notifier, asker, scope),
        clock = FakeClock(wall = System.currentTimeMillis()),
    )
    private var mocked: String? = null
    private val fed = AtomicInteger()
    @Volatile private var notFed: Exception? = null

    private fun granted() =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
    }

    @After
    fun close() {
        mocked?.let { source ->
            runCatching { manager.removeTestProvider(source) }
            shell("appops set ${context.packageName} android:mock_location default")
        }
        scope.cancel()
        platform.close()
    }

    private suspend fun install(vararg access: String): InstalledApp =
        platform.install(BlocksTest.manifest("Run planner", *access), BlocksTest.PAGE)

    private suspend fun question() = withTimeout(TIMEOUT) {
        while (asker.open.value == null) delay(20)
        asker.open.value!!
    }

    private suspend fun OpenPage.ready() =
        withTimeout(TIMEOUT) { while (run("window.ready === true") != "true") delay(20) }

    private suspend fun OpenPage.late(count: Int = 1): List<JsonObject> = withTimeout(TIMEOUT) {
        var all: List<JsonObject>
        do {
            delay(20)
            val text = Json.decodeFromString<String>(run("JSON.stringify(window.late)"))
            all = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }
        } while (all.size < count)
        all
    }

    private fun JsonObject.reason() = getValue("params").jsonObject["error"]?.jsonObject?.get("data")?.jsonObject
        ?.get("reason")?.jsonPrimitive?.content

    private fun JsonObject.data() =
        getValue("params").jsonObject.getValue("result").jsonObject.getValue("data").jsonObject

    /** Counts how often Android's own question would be put on the screen, and answers it with what Android says. */
    private fun screenForAndroidsQuestion(): AtomicInteger {
        val shown = AtomicInteger()
        scope.launch {
            permission.asking.collect { wanted ->
                if (wanted != null) {
                    shown.incrementAndGet()
                    permission.answered(granted())
                }
            }
        }
        runBlocking { withTimeout(TIMEOUT) { while (permission.asking.subscriptionCount.value == 0) delay(20) } }
        return shown
    }

    /**
     * Makes Android give [latitude] and [longitude] as the phone's position, from the source the block will use, until
     * the test ends. The test is skipped where a phone doesn't let a test do that.
     */
    private fun standAt(latitude: Double, longitude: Double): String {
        assumeTrue("Android's location switch is on", manager.isLocationEnabled)
        val source = LocationBlock.ORDER.firstOrNull { it in phone.sources() && phone.isOn(it) }
        assumeTrue("the phone has a source of positions that is on", source != null)
        try {
            shell("appops set ${context.packageName} android:mock_location allow")
            manager.addTestProvider(
                source!!,
                ProviderProperties.Builder().setAccuracy(ProviderProperties.ACCURACY_FINE)
                    .setPowerUsage(ProviderProperties.POWER_USAGE_LOW).build(),
            )
            mocked = source
            manager.setTestProviderEnabled(source, true)
        } catch (e: Exception) {
            assumeNoException("this phone lets a test give a position", e)
        }
        // Again and again, because Android hands a new position on only now and then.
        scope.launch {
            while (isActive) {
                try {
                    manager.setTestProviderLocation(
                        source!!,
                        Location(source).apply {
                            this.latitude = latitude
                            this.longitude = longitude
                            accuracy = 5f
                            time = System.currentTimeMillis()
                            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                        },
                    )
                    fed.incrementAndGet()
                } catch (e: Exception) {
                    // Kept for the test to fail on. A position that was never given must not look like "none yet".
                    notFed = e
                    return@launch
                }
                delay(300)
            }
        }
        return source!!
    }

    private fun allowAndroid() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        assertTrue(granted())
    }

    // Without Android's permission

    @Test
    fun a1_afterNotNowAndroidIsNotAskedAndNothingIsRead() = runBlocking<Unit> {
        assertFalse(MISSING, granted())
        val shown = screenForAndroidsQuestion()
        val app = install(WHERE)
        val page = platform.open(app).also { it.ready() }
        page.run("send('blocks/call', $CURRENT)")
        val open = question()
        assertEquals("Let Run planner use your location?", open.words.title)
        assertEquals(
            listOf(
                "It reads roughly where you are: your area, not your exact spot. Only while the app is open.",
                "This app has no way to send it anywhere.",
            ),
            open.words.lines,
        )
        assertEquals("Finds the forecast for where you are.", open.words.reason)
        assertEquals(0, shown.get())
        open.answer(Answer.NOT_NOW)
        assertEquals("ACCESS_OFF", page.late().single().reason())
        assertEquals(0, shown.get())
        assertEquals(GrantState.OFF, platform.store.read { it.grant(app.appId, LOCATION) }?.state)
        // It stays. The next call asks nobody.
        page.run("send('blocks/call', $CURRENT)")
        withTimeout(TIMEOUT) { while (!page.run("JSON.stringify(window.got)").contains("ACCESS_OFF")) delay(20) }
        assertNull(asker.open.value)
        assertEquals(0, shown.get())
        page.close()
    }

    @Test
    fun a2_androidIsAskedOnlyAfterTheYesAndItsNoIsThePhonesSetting() = runBlocking<Unit> {
        assertFalse(MISSING, granted())
        val shown = screenForAndroidsQuestion()
        val app = install(WHERE)
        val page = platform.open(app).also { it.ready() }
        page.run("send('blocks/call', $CURRENT)")
        val open = question()
        assertEquals(0, shown.get())
        open.answer(Answer(allowed = true))
        assertEquals("PHONE_SETTING_OFF", page.late().single().reason())
        assertEquals(1, shown.get())
        // The platform's yes stays. One no doesn't end it: Android is asked again with the next call, and decides
        // itself when it stops showing its question.
        assertEquals(GrantState.ALLOWED, platform.store.read { it.grant(app.appId, LOCATION) }?.state)
        page.run("send('blocks/call', $CURRENT)")
        assertEquals("PHONE_SETTING_OFF", page.late(2).last().reason())
        assertEquals(2, shown.get())
        assertNull(asker.open.value)
        page.close()
    }

    @Test
    fun a3_withNoScreenToAskOnNothingIsAskedOrRead() = runBlocking<Unit> {
        assertFalse(MISSING, granted())
        val app = install(WHERE)
        val page = platform.open(app).also { it.ready() }
        page.run("send('blocks/call', $CURRENT)")
        question().answer(Answer(allowed = true))
        assertEquals("PHONE_SETTING_OFF", page.late().single().reason())
        assertNull(permission.asking.value)
        page.close()
    }

    // Android's real question, on the app's real screen for questions

    /** What was in front when Android's question was looked for, for the message of a test that didn't find it. */
    @Volatile private var inFront = "nothing"

    private fun buttons(node: AccessibilityNodeInfo): List<String> =
        (if (node.isClickable) listOf("${node.viewIdResourceName} \"${node.text}\"") else emptyList()) +
            (0 until node.childCount).flatMap { index -> node.getChild(index)?.let(::buttons).orEmpty() }

    /** Taps a button of Android's own permission question, if it is in front. */
    private fun tapAndroids(id: String, vararg words: String): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        inFront = "${root.packageName}: " + buttons(root).joinToString()
        val button = root.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/$id").firstOrNull()
            ?: words.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByText(it).firstOrNull() }
            ?: return false
        return button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * A call for the position from a page, with the screen that the app itself shows questions on: the platform's
     * sheet, then Android's question through the real launcher. Returns what the page was sent.
     *
     * @param androids taps the answer on Android's question, and says whether it found it.
     */
    private fun askedOnTheRealScreen(androids: () -> Boolean): JsonObject {
        assertFalse(MISSING, granted())
        val app = runBlocking { install(WHERE) }
        val page = runBlocking { platform.open(app).also { it.ready() } }
        return ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                val model = AskingViewModel(asker, NotificationPermission(context), permission)
                it.setContent { PlatformTheme { Asking(model) } }
            }
            runBlocking { page.run("send('blocks/call', $CURRENT)") }
            // The platform's own question first.
            compose.waitUntil(TIMEOUT) {
                compose.onAllNodes(hasText("Allow") and isEnabled()).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithText("Let Run planner use your location?").assertIsDisplayed()
            assertNull("Android was asked before the platform's yes", permission.asking.value)
            Thread.sleep(2 * TouchGuard.SETTLE_MILLIS)
            val at = compose.onNodeWithText("Allow").fetchSemanticsNode().boundsInWindow.center
            tapInFront(at.x, at.y)
            // Then Android's, which the screen puts up by itself.
            try {
                compose.waitUntil(TIMEOUT) { androids() }
            } catch (e: Throwable) {
                throw AssertionError("Android's question was not found. In front: $inFront", e)
            }
            compose.waitUntil(TIMEOUT) { runBlocking { page.run("window.late.length") } != "0" }
            runBlocking { page.late().single().also { page.close() } }
        }
    }

    @Test
    fun a4_dontAllowOnAndroidsQuestionIsThePhonesSetting() {
        // Android stops asking after two refusals, and it also remembers those of an earlier run.
        shell(
            "pm clear-permission-flags ${context.packageName} ${Manifest.permission.ACCESS_COARSE_LOCATION} user-set user-fixed",
        )
        val late = askedOnTheRealScreen { tapAndroids("permission_deny_button", "Don’t allow", "Don't allow") }
        assertEquals("PHONE_SETTING_OFF", late.reason())
        assertFalse(granted())
        assertNull(permission.asking.value)
    }

    @Test
    fun a5_allowOnAndroidsQuestionGivesThePositionToTheCallThatWaited() {
        // After the no of the test before, Android still shows its question: one no ends nothing.
        val late = askedOnTheRealScreen {
            // The position is given to Android only once its question was answered. A test that may give positions
            // is granted the permission by Android without any question.
            tapAndroids("permission_allow_foreground_only_button", "While using the app").also { tapped ->
                if (tapped) standAt(EXACT_LATITUDE, EXACT_LONGITUDE)
            }
        }
        assertNull(late.toString(), late.reason())
        val data = late.data()
        assertNull("Android took the test's position", notFed)
        assertEquals(data.toString(), setOf("latitude", "longitude", "accuracyMeters", "at"), data.keys)
        assertTrue(granted())
        assertNull(permission.asking.value)
    }

    // With it

    /** With the app on the screen, as Android wants it before it gives a position. */
    private fun onScreen(test: suspend () -> Unit) =
        ActivityScenario.launch(MainActivity::class.java).use { runBlocking { test() } }

    @Test
    fun b1_aPositionComesRoundedWithItsTimeAndFromOneSource() = onScreen {
        allowAndroid()
        val source = standAt(EXACT_LATITUDE, EXACT_LONGITUDE)
        val shown = screenForAndroidsQuestion()
        val app = install(WHERE)
        val page = platform.open(app).also { it.ready() }
        page.run("send('blocks/call', $CURRENT)")
        question().answer(Answer(allowed = true))
        val data = page.late().single().data()
        assertNull("Android took the test's position", notFed)
        assertTrue("the test gave Android a position", fed.get() > 0)
        // Android was not asked again: it had said yes.
        assertEquals(0, shown.get())
        // The test gave Android an exact spot, to five metres. The page gets the area.
        assertEquals(data.toString(), setOf("latitude", "longitude", "accuracyMeters", "at"), data.keys)
        val latitude = data.getValue("latitude").jsonPrimitive.content.toBigDecimal()
        val longitude = data.getValue("longitude").jsonPrimitive.content.toBigDecimal()
        // Near where the test stands, and never the exact spot: two decimals at most, on top of Android's own blur.
        assertTrue("$latitude", (latitude.toDouble() - EXACT_LATITUDE).let { it > -0.1 && it < 0.1 })
        assertTrue("$longitude", (longitude.toDouble() - EXACT_LONGITUDE).let { it > -0.1 && it < 0.1 })
        assertTrue("$latitude", latitude.stripTrailingZeros().scale() <= 2)
        assertTrue("$longitude", longitude.stripTrailingZeros().scale() <= 2)
        assertFalse(data.toString(), "520008" in data.toString() || "404954" in data.toString())
        assertTrue(data.getValue("accuracyMeters").jsonPrimitive.content.toInt() >= 1000)
        assertTrue(Instant.parse(data.getValue("at").jsonPrimitive.content) <= Instant.now())
        // What the gateway keeps: the source for this app, the private mark, and no position.
        platform.store.read { tx ->
            assertEquals(source, tx.grant(app.appId, LOCATION)?.kept)
            assertEquals(setOf("location.current"), tx.facts(app.appId).privateKinds)
        }
        // A second call asks nobody.
        page.run("send('blocks/call', $CURRENT)")
        assertTrue("result" in page.late(2).last().getValue("params").jsonObject)
        assertNull(asker.open.value)
        page.close()
    }

    @Test
    fun b2_thePositionGoesToTheWeatherServiceOnlyAfterItsOwnQuestion() = onScreen {
        allowAndroid()
        standAt(EXACT_LATITUDE, EXACT_LONGITUDE)
        broker.call = { block, operation, _ ->
            Reply.Ok(
                dev.miniapp.catalog.StandIn.of(block, operation)!!.case(
                    dev.miniapp.catalog.StandIn.OK,
                    java.time.Clock.systemDefaultZone(),
                )!!.data!!,
            )
        }
        val app = install(WHERE, BlocksTest.WEATHER)
        val page = platform.open(app).also { it.ready() }
        page.run("send('blocks/call', $CURRENT)")
        val first = question()
        // The question about the position says where it can go.
        assertEquals(
            "This app also uses Weather (Open-Meteo). What it reads can be sent there.",
            first.words.lines.last(),
        )
        first.answer(Answer(allowed = true))
        // The app has a real position in hand now, and still nothing has left the phone.
        val position = page.late().single().data()
        assertEquals(position.toString(), setOf("latitude", "longitude", "accuracyMeters", "at"), position.keys)
        assertNull("Android took the test's position", notFed)
        assertTrue(broker.calls.isEmpty())
        // The app asks for the forecast of the place it was given.
        val latitude = position.getValue("latitude").jsonPrimitive.content
        val longitude = position.getValue("longitude").jsonPrimitive.content
        page.run(
            """send('blocks/call', {"block":"weather","operation":"forecast","params":{"latitude":$latitude,"longitude":$longitude,"days":2}})""",
        )
        val second = question()
        assertEquals("Let Run planner use Weather?", second.words.title)
        // The app has read the position by now, and the question about the service says that it can go there.
        assertEquals("This app also reads your location. It can be sent there.", second.words.lines.last())
        // Nothing left the phone before this yes.
        assertTrue(broker.calls.isEmpty())
        second.answer(Answer(allowed = true))
        assertTrue("result" in page.late(2).last().getValue("params").jsonObject)
        val sent = broker.calls.single()
        assertEquals("weather" to "forecast", sent.first to sent.second)
        // What the service gets is the rounded area and nothing of the exact spot the test stood at.
        assertEquals(
            latitude.toBigDecimal().stripTrailingZeros(),
            sent.third.getValue("latitude").jsonPrimitive.content.toBigDecimal().stripTrailingZeros(),
        )
        assertEquals(
            longitude.toBigDecimal().stripTrailingZeros(),
            sent.third.getValue("longitude").jsonPrimitive.content.toBigDecimal().stripTrailingZeros(),
        )
        assertTrue(
            sent.third.toString(),
            latitude.toBigDecimal().stripTrailingZeros().scale() <= 2 &&
                longitude.toBigDecimal().stripTrailingZeros().scale() <= 2,
        )
        assertFalse(sent.third.toString(), "520008" in sent.third.toString() || "404954" in sent.third.toString())
        page.close()
    }

    @Test
    fun b3_thePageGetsNoPositionFromTheBrowserItself() = onScreen {
        // Android has given MiniApps the permission. The page's own way to a position must stay shut all the same:
        // it would go past the platform's question, the rounding and the log.
        allowAndroid()
        standAt(EXACT_LATITUDE, EXACT_LONGITUDE)
        val app = install(WHERE)
        val page = platform.open(app).also { it.ready() }
        page.run(
            """
            window.geo = 'waiting';
            try {
              navigator.geolocation.getCurrentPosition(
                function (p) { window.geo = 'got ' + p.coords.latitude; },
                function (e) { window.geo = 'refused ' + e.code; },
                { timeout: 3000 });
            } catch (e) { window.geo = 'threw'; }
            """.trimIndent(),
        )
        delay(5_000)
        val geo = page.run("window.geo")
        assertFalse(geo, "got" in geo)
        page.close()
    }

    @Test
    fun b5_cancellingAWaitTellsAndroidToStopListening() = runBlocking<Unit> {
        val signals = CompletableDeferred<CancellationSignal>()
        val waiting = scope.launch { awaitOnce<Location>(60_000) { signal, _ -> signals.complete(signal) } }
        val signal = withTimeout(TIMEOUT) { signals.await() }
        assertFalse(signal.isCanceled)
        waiting.cancel()
        withTimeout(TIMEOUT) { while (!signal.isCanceled) delay(20) }
        // And when the time runs out without a position.
        val late = CompletableDeferred<CancellationSignal>()
        assertNull(awaitOnce<Location>(200) { again, _ -> late.complete(again) })
        assertTrue(late.await().isCanceled)
    }

    // The sheet

    @Test
    fun c1_theSheetAsksInThePlatformsWordsAndATapOnAllowIsTheYes() {
        val app = runBlocking { install(WHERE) }
        val page = runBlocking { platform.open(app).also { it.ready() } }
        runBlocking { page.run("send('blocks/call', $CURRENT)") }
        val open = runBlocking { question() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { PlatformTheme { QuestionSheet(open.words, open::answer, open::close) } }
            }
            compose.onNodeWithText("Let Run planner use your location?").assertIsDisplayed()
            compose.onNodeWithText(
                "It reads roughly where you are: your area, not your exact spot. Only while the app is open.",
            )
                .assertIsDisplayed()
            compose.onNodeWithText("This app has no way to send it anywhere.").assertIsDisplayed()
            // Approximate is all there is, so there is nothing to tick and nothing more precise to choose.
            assertTrue(open.words.ticks.isEmpty())
            assertEquals(
                0,
                compose.onAllNodes(hasText("Precise", substring = true, ignoreCase = true)).fetchSemanticsNodes().size,
            )
            compose.waitUntil(TIMEOUT) {
                compose.onAllNodes(hasText("Allow") and isEnabled()).fetchSemanticsNodes().size == 1
            }
            Thread.sleep(2 * TouchGuard.SETTLE_MILLIS)
            val at = compose.onNodeWithText("Allow").fetchSemanticsNode().boundsInWindow.center
            tapInFront(at.x, at.y)
            runBlocking {
                withTimeout(TIMEOUT) {
                    while (platform.store.read { it.grant(app.appId, LOCATION) }?.state != GrantState.ALLOWED) delay(20)
                }
            }
        }
        runBlocking { page.close() }
    }

    private companion object {
        const val TIMEOUT = 20_000L
        const val MISSING = "Android's permission for location must be missing when these tests start"
        const val EXACT_LATITUDE = 52.520008
        const val EXACT_LONGITUDE = 13.404954
        const val WHERE =
            """{"capability":"block","name":"location","operations":["current"],"reason":"Finds the forecast for where you are."}"""
        const val CURRENT = """{"block":"location","operation":"current","params":{}}"""
    }
}
