package dev.miniapp.platform

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.AccessState
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Arrival
import dev.miniapp.core.Grant
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Repeat
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.connections.TouchGuard
import dev.miniapp.platform.install.InstallPlan
import dev.miniapp.platform.install.InstallSheet
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.ui.app.AppViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The screens of the real app that say what a mini-app can reach, and its switches. The apps are installed by the
 * test. Nothing here needs the online part: no request is made.
 */
@RunWith(AndroidJUnit4::class)
class ConnectionsScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixtures = TestPlatform()
    private val context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val gateway = app.gateway()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        firstLaunchIsDone(context, true)
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            android.Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    @After
    fun close() {
        scenario?.close()
        runBlocking { for (id in app.notifier().appIds()) app.notifier().forget(id) }
        fixtures.close()
    }

    private suspend fun install(
        name: String,
        vararg access: String,
        arrival: Arrival = Arrival.MADE_HERE,
    ): InstalledApp = fixtures.install(BlocksTest.manifest(name, *access), BlocksTest.PAGE, arrival, into = gateway)

    /** As Android's settings open it for one app's notifications. It leads to that app's access screen. */
    private fun openAccess(of: InstalledApp) {
        scenario = ActivityScenario.launch(
            Intent(context, MainActivity::class.java).addCategory(Notification.INTENT_CATEGORY_NOTIFICATION_PREFERENCES)
                .putExtra(Notification.EXTRA_CHANNEL_ID, AppNotifier.channel(of.appId)),
        )
        waitFor("What ${of.name} can use")
    }

    private fun count(text: String, substring: Boolean = false) =
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun waitFor(text: String) = compose.waitUntil(TIMEOUT) { count(text) > 0 }

    private fun toggle(title: String) {
        val switch = hasText(title) and isToggleable()
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(switch).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNode(switch).performScrollTo().performClick()
    }

    /** Waits for the platform's question, lets it stand still by the phone's own clock, and taps one of its buttons. */
    private fun answer(question: String, button: String) {
        waitFor(question)
        val wanted = hasText(button) and isEnabled()
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(wanted).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        Thread.sleep(2 * TouchGuard.SETTLE_MILLIS)
        // A real tap. One from the test's own clock looks to the question like a touch from before it was shown.
        val at = compose.onNode(wanted).fetchSemanticsNode().boundsInWindow.center
        tapInFront(at.x, at.y)
        compose.waitUntil(TIMEOUT) { count(question) == 0 }
    }

    private suspend fun state(of: InstalledApp, block: String) =
        gateway.appAccess(of.appId).blocks.single { it.name == block }.state

    private suspend fun until(condition: suspend () -> Boolean) =
        withTimeout(TIMEOUT) { while (!condition()) delay(50) }

    // The sentence about the internet

    @Test
    fun theAccessScreenNamesWhatAnAppCanReachAndNeverSaysItHasNoInternet() = runBlocking<Unit> {
        val planner =
            install("Run planner", BlocksTest.RECORDS, BlocksTest.WEATHER, BlocksTest.WEB, arrival = Arrival.FILE)
        openAccess(planner)
        val nothingElse = "It can't reach anything else on the internet, your files or other apps."
        waitFor("It can reach only Weather (Open-Meteo). $nothingElse")
        waitFor("It also asks to reach ${BlocksTest.ADDRESS}, and can't until you allow it.")
        assertEquals(0, count("can't use the internet", substring = true))
        // The address in full, and where the weather comes from.
        assertTrue(count(BlocksTest.ADDRESS) > 0)
        waitFor("Weather data by Open-Meteo.com")
        waitFor("Open open-meteo.com")
        waitFor("Nothing yet.")

        // Nobody was asked yet, so everything is off. The switch shows the question that the app would bring up,
        // with what it says about an address that someone else chose. "Not now" there changes nothing.
        assertEquals(AccessState.NOT_ASKED, state(planner, Grant.WEB))
        toggle("Its own address")
        waitFor("Let Run planner connect to this address?")
        waitFor("Anything you save in this app can be sent there. We don't know who runs it or what they do with it.")
        waitFor("Someone else chose this address.")
        answer("Let Run planner connect to this address?", "Not now")
        delay(300)
        assertEquals(AccessState.NOT_ASKED, state(planner, Grant.WEB))
        // With a yes the address goes on, and the sentence follows.
        toggle("Its own address")
        answer("Let Run planner connect to this address?", "Connect")
        until { state(planner, Grant.WEB) == AccessState.ALLOWED }
        waitFor("It can also reach ${BlocksTest.ADDRESS}, which you approved.")
        assertEquals(0, count("can't use the internet", substring = true))
    }

    @Test
    fun anAppWithoutAServiceOrAnAddressStillCantUseTheInternet() = runBlocking<Unit> {
        val notes = install("Notes", BlocksTest.RECORDS)
        openAccess(notes)
        waitFor("It can't use the internet, your files or other apps.")
        assertEquals(0, count("It can reach", substring = true))
    }

    @Test
    fun theInstallQuestionSaysTheSame() {
        val pkg =
            fixtures.read(BlocksTest.manifest("Run planner", BlocksTest.RECORDS, BlocksTest.WEATHER, BlocksTest.WEB))
        val plain = fixtures.read(BlocksTest.manifest("Notes", BlocksTest.RECORDS))
        ActivityScenario.launch(MainActivity::class.java).use { shown ->
            shown.onActivity {
                it.setContent {
                    PlatformTheme {
                        InstallSheet(InstallPlan(pkg, null, turnsAccessOff = false), "a file", fixtures.catalog, {}, {})
                    }
                }
            }
            waitFor("Install Run planner?")
            waitFor("Weather (Open-Meteo). The app says: Shows the weather.")
            waitFor("${BlocksTest.ADDRESS}, if you allow it. The app says: Loads the fixtures.")
            waitFor(
                "It can reach only Weather (Open-Meteo). It can't reach anything else on the internet, your files or other apps.",
            )
            waitFor("It also asks to reach ${BlocksTest.ADDRESS}, and can't until you allow it.")
            assertEquals(0, count("can't use the internet", substring = true))
        }
        ActivityScenario.launch(MainActivity::class.java).use { shown ->
            shown.onActivity {
                it.setContent {
                    PlatformTheme {
                        InstallSheet(
                            InstallPlan(plain, null, turnsAccessOff = false),
                            "a file",
                            fixtures.catalog,
                            {},
                            {},
                        )
                    }
                }
            }
            waitFor("Install Notes?")
            waitFor("It can't use the internet, your files or other apps.")
        }
    }

    // The switches

    @Test
    fun aBlockAndNotificationsAreSwitchedOnTheAccessScreen() = runBlocking<Unit> {
        val planner = install("Run planner", BlocksTest.RECORDS, BlocksTest.WEATHER)
        openAccess(planner)
        toggle("Weather (Open-Meteo)")
        waitFor("Open-Meteo also sees your internet address.")
        answer("Let Run planner use Weather?", "Allow")
        until { state(planner, "weather") == AccessState.ALLOWED }
        // Off needs no question.
        toggle("Weather (Open-Meteo)")
        until { state(planner, "weather") == AccessState.OFF }
        assertTrue(app.asker().open.value == null)
        assertTrue(gateway.appAccess(planner.appId).facts.notificationsOn)
        toggle("Can notify you")
        until { !gateway.appAccess(planner.appId).facts.notificationsOn }
    }

    @Test
    fun healthBesideAnApprovedAddressIsAskedAboutAndKeepingApartLeavesItOff() = runBlocking<Unit> {
        val health =
            """{"capability":"block","name":"health","operations":["steps","sleep"],"days":30,"reason":"Shows your steps."}"""
        val runs = install("Club runs", BlocksTest.RECORDS, health, BlocksTest.WEB)
        openAccess(runs)
        toggle("Its own address")
        answer("Let Club runs connect to this address?", "Connect")
        until { state(runs, Grant.WEB) == AccessState.ALLOWED }
        // Each type has its own switch, and its question says how far back it reads.
        toggle("Steps")
        waitFor("It gets a summary for each day: the last 30 days, and new days when you open the app.")
        answer("Let Club runs read your health data?", "Allow")
        answer("Let Club runs send your health data to this address?", "Keep them apart")
        delay(300)
        assertTrue(state(runs, "health") != AccessState.ALLOWED)
        assertEquals(AccessState.ALLOWED, state(runs, Grant.WEB))
        assertTrue(app.asker().open.value == null)
    }

    // Notifications

    @Test
    fun aTapOnANotificationOpensItsApp() = runBlocking<Unit> {
        val planner = install("Run planner", BlocksTest.RECORDS)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        app.notifier().show(
            planner.name,
            AppNotification(planner.appId, "rain", "Rain today", "2026-07-17T08:00", Repeat.NONE, "2026-07-17T08:00"),
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        val notice = withTimeout(TIMEOUT) {
            var found = manager.activeNotifications.find { it.tag == AppNotifier.tag(planner.appId, "rain") }
            while (found == null) {
                delay(50)
                found = manager.activeNotifications.find { it.tag == AppNotifier.tag(planner.appId, "rain") }
            }
            found
        }
        // The screen has drawn whatever it was going to draw.
        compose.waitForIdle()
        assertFalse("no code of the app ran yet", pageOpen())
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        notice.notification.contentIntent.send(context, 0, null, null, null, null, options.toBundle())
        page()
    }

    // A screen that the person can't see

    /**
     * The page of the app that is open. Waits through the test's own clock for the screen: the screen draws and
     * starts its work only while the test asks it to, so waiting beside it would wait for nothing.
     */
    private fun page(): WebView {
        var page: WebView? = null
        try {
            compose.waitUntil(TIMEOUT) {
                scenario!!.onActivity { page = it.window.decorView.findWebView() }
                page != null
            }
        } catch (_: ComposeTimeoutException) {
            throw AssertionError("No page was opened. The screen shows: ${onScreen()}")
        }
        return page!!
    }

    /** Every text on the screen, for a failure that has to say what was there instead. */
    private fun onScreen(): List<String> = compose.onAllNodes(hasText("", substring = true))
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }

    private suspend fun WebView.ready() =
        withTimeout(TIMEOUT) { while (run("window.ready === true") != "true") delay(20) }

    /** Asks for something that only a screen the person can see gets, and returns the answer as the page got it. */
    private suspend fun WebView.asks(): String = withTimeout(TIMEOUT) {
        val before = run("window.got.length").toInt()
        run("send('notifications/list', {})")
        while (run("window.got.length").toInt() == before) delay(20)
        run("JSON.stringify(window.got[window.got.length - 1])")
    }

    @Test
    fun aPageOfAScreenThatIsCoveredIsRefusedUntilThePersonIsBack() = runBlocking<Unit> {
        val planner = install("Run planner", BlocksTest.RECORDS)
        scenario = ActivityScenario.launch(Shortcuts.intent(context, planner.appId))
        val page = page().also { it.ready() }
        assertTrue(page.asks(), "result" in page.asks())
        // Stopped: another activity lies over it, or the person went to the home screen.
        scenario!!.moveToState(Lifecycle.State.CREATED)
        val hidden = page.asks()
        assertTrue(hidden, "NEEDS_SCREEN" in hidden)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        val back = page.asks()
        assertTrue(back, "result" in back && "NEEDS_SCREEN" !in back)
    }

    @Test
    fun aPageThatFinishesOpeningAfterItsScreenWasCoveredStartsHidden() = runBlocking<Unit> {
        val planner = install("Run planner", BlocksTest.RECORDS)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        lateinit var model: AppViewModel
        // The screen is covered first, and only then the page finishes opening. No event comes after that.
        scenario!!.onActivity {
            model = ViewModelProvider(it)[AppViewModel::class.java]
            model.shown(false)
            model.open(planner.appId, it)
        }
        try {
            val open = withTimeout(TIMEOUT) { model.open.filterNotNull().first() }
            val page = open.page.view.also { it.ready() }
            val hidden = page.asks()
            assertTrue(hidden, "NEEDS_SCREEN" in hidden)
            scenario!!.onActivity { model.shown(true) }
            val back = page.asks()
            assertTrue(back, "result" in back && "NEEDS_SCREEN" !in back)
            // And a page that is opened again while hidden is hidden again.
            scenario!!.onActivity {
                model.shown(false)
                model.open(planner.appId, it)
            }
            val again = withTimeout(TIMEOUT) { model.open.filterNotNull().first { it !== open } }
            val second = again.page.view.also { it.ready() }.asks()
            assertTrue(second, "NEEDS_SCREEN" in second)
        } finally {
            scenario!!.onActivity { model.close() }
        }
    }

    private fun pageOpen(): Boolean {
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        return page != null
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
