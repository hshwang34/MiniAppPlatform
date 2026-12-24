package dev.miniapp.companion

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.assistant.door.Door
import dev.miniapp.studio.door.InstallResult
import dev.miniapp.studio.door.StudioAnswer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The companion hands packages to the platform. Both are test builds with names of their own, so the real library
 * is never touched. Run `./gradlew :app:installIsolation` first, then `./gradlew :companion:connectedIsolationAndroidTest`.
 * In one command the tests can start before the platform is there, and are then skipped.
 */
@RunWith(AndroidJUnit4::class)
class HandOverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val link = (context.applicationContext as CompanionApp).platform
    private lateinit var studio: ActivityScenario<StudioActivity>
    private val run = asset("run.txt").decodeToString()

    @Before
    fun open() {
        // The real library holds what a person saved.
        assertEquals("dev.miniapp.platform.isolation", Door.PLATFORM_PACKAGE)
        studio = ActivityScenario.launch(StudioActivity::class.java)
        runBlocking { assumeTrue("Install the platform's test build first", link.problem() == null) }
    }

    @After
    fun close() = studio.close()

    @Test
    fun anAppIsInstalledAndUpdatedOnlyByATapInThePlatform() = test("update") { app ->
        val first = handOver(app, 1)
        waitFor("Install Test update $run?")
        assertNull("not before the tap", link.installed(app))
        tap("Install Test update $run")
        assertEquals(InstallResult.INSTALLED, first.await().result)
        assertEquals(1, link.installed(app)!!.version)
        assertEquals("the handed-over file is gone", 0, handedOver().size)

        val update = handOver(app, 3)
        waitFor("From version 1.0 to 3.0. What you saved stays.")
        tap("Update Test update $run")
        assertEquals(3, update.await().app!!.version)

        val older = handOver(app, 2).await()
        assertEquals(InstallResult.REFUSED, older.result)
        assertTrue(older.message, "newer version" in older.message!!)
        assertEquals(3, link.installed(app)!!.version)
    }

    @Test
    fun sayingNoOrLeavingInstallsNothing() = test("leave") { app ->
        for (leave in listOf<suspend () -> Unit>(
            { tap("Don't install") },
            { shell("input keyevent KEYCODE_BACK") },
            { shell("input keyevent KEYCODE_HOME") },
        )) {
            val answer = handOver(app, 1)
            waitFor("Install Test leave $run?")
            leave()
            // After Home, Android passes the answer on once Studio is on the screen again. Coming back at once
            // would close the platform's screen before it could answer.
            delay(2_000)
            context.startActivity(Intent(context, StudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertEquals(InstallResult.DECLINED, answer.await().result)
            assertNull(link.installed(app))
        }
    }

    @Test
    fun aFileSwappedOrRemovedAfterTheCheckChangesNothing() = test("swap") { app ->
        val first = handOver(app, 1)
        waitFor("Install Test swap $run?")
        handedOver().single().writeBytes(asset("swap-2.miniapp"))
        tap("Install Test swap $run")
        assertEquals(1, first.await().app!!.version)

        val second = handOver(app, 2)
        waitFor("Update Test swap $run?")
        handedOver().single().delete()
        tap("Update Test swap $run")
        assertEquals(2, second.await().app!!.version)
    }

    @Test
    fun thePlatformStoppingMidwayIsNotTakenForAnAnswer() = test("stop") { app ->
        val answer = handOver(app, 1)
        waitFor("Install Test stop $run?")
        shell("am force-stop ${Door.PLATFORM_PACKAGE}")
        try {
            answer.await()
            fail("There was no answer")
        } catch (e: PlatformAway) {
            assertEquals(PlatformProblem.STOPPED, e.problem)
        }
        assertNull("it can say so once it is back", link.installed(app))
    }

    @Test
    fun packagesThatDoNotFitAreRefusedWithoutAsking() = test("stop") { app ->
        val good = asset("stop-1.miniapp")
        for ((words, answer) in listOf(
            "not the app" to link.install("dev.miniapp.other", 1, good),
            "not the app" to link.install(app, 2, good),
            "damaged" to link.install(app, 1, good.copyOf(good.size / 2)),
            "too large" to link.install(app, 1, ByteArray(11 * 1024 * 1024)),
        )) {
            assertEquals(InstallResult.REFUSED, answer.result)
            assertTrue(answer.message, words in answer.message!!)
        }
        assertNull(link.installed(app))
    }

    @Test
    fun onlyAnInstalledAppCanBeOpened() = test("open") { app ->
        assertFalse(link.open(app))
        assertFalse(link.open(""))
        val answer = handOver(app, 1)
        waitFor("Install Test open $run?")
        tap("Install Test open $run")
        answer.await()
        assertTrue(link.open(app))
        waitFor("Installed from the companion")
    }

    private fun test(app: String, block: suspend (String) -> Unit) = runBlocking {
        withTimeout(60_000) { block("dev.miniapp.test.$app-$run") }
    }

    /** Runs beside the test, so that a failure is seen only where the test looks for it. */
    private fun handOver(app: String, version: Int): Deferred<StudioAnswer> {
        val name = app.removePrefix("dev.miniapp.test.").substringBeforeLast('-')
        return CoroutineScope(Dispatchers.Default)
            .async { link.install(app, version, asset("$name-$version.miniapp")) }
    }

    private fun handedOver() = File(context.cacheDir, "packages").listFiles().orEmpty().toList()

    private fun asset(name: String) = instrumentation.context.assets.open(name).use { it.readBytes() }

    private suspend fun waitFor(text: String) = find { it.text?.toString() == text }

    /** Waits until the button works, which the platform allows only after a moment. */
    private suspend fun tap(button: String) {
        var node: AccessibilityNodeInfo? = find { it.text?.toString() == button }
        while (node != null && !node.isClickable) node = node.parent
        withTimeout(10_000) { while (!node!!.refresh() || !node.isEnabled) delay(50) }
        assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private suspend fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo = withTimeout(15_000) {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? = when {
            node == null -> null
            matches(node) -> node
            else -> (0 until node.childCount).firstNotNullOfOrNull { search(node.getChild(it)) }
        }
        var found: AccessibilityNodeInfo? = null
        while (found == null) {
            found = search(instrumentation.uiAutomation.rootInActiveWindow)
            if (found == null) delay(100)
        }
        found
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }
    }
}
