package dev.miniapp.platform

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.assistant.door.isOwnApp
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The online part of this app has internet access. So a mini-app must not be able to start it, or any other app, and no
 * other app may use the ways between the two parts.
 */
@RunWith(AndroidJUnit4::class)
class AssistantBoundaryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val platform = TestPlatform()
    private val started = CopyOnWriteArrayList<Intent>()

    /** Sees every activity that this app tries to start, and stops it. */
    private val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
            started += intent
            return Instrumentation.ActivityResult(0, null)
        }
    }

    @After
    fun close() = platform.close()

    @Test
    fun controlATappedLinkOnAnOrdinaryPageStartsAnotherApp() = onAScreen { activity ->
        val page = withContext(Dispatchers.Main) {
            WebView(activity).also {
                it.settings.javaScriptEnabled = true
                it.loadDataWithBaseURL("https://control.invalid/", "<title>Ready</title>", "text/html", "utf-8", null)
            }
        }
        waitUntil { page.run("document.title") == "\"Ready\"" }
        page.run("document.onclick = () => { location.href = 'tel:123' }; 0")
        tap(activity, page)
        waitUntil { started.isNotEmpty() }
        withContext(Dispatchers.Main) { page.destroy() }
    }

    @Test
    fun aTapInAMiniAppCannotStartAnotherApp() = onAScreen { activity ->
        val hostile = platform.install("hostile-app")
        val open = platform.open(hostile, on = activity)
        waitUntil { open.run("document.title") == "\"Hostile\"" }
        open.run(
            "document.onclick = (tap) => { if (tap.isTrusted) links({ tcp: 'x' }).then(() => { document.title = 'Tried' }) }; 0",
        )
        tap(activity, open.page.view)
        waitUntil { open.run("document.title") == "\"Tried\"" }
        delay(1_000)
        open.close()
        platform.deleteFiles(hostile)
        assertEquals(emptyList<Intent>(), started.toList())
    }

    @Test
    fun aHiddenMiniAppCannotStartAnotherApp() = onAScreen {
        val hostile = platform.install("hostile-app")
        platform.allow(hostile, read = true)
        platform.gateway.callTool(hostile.appId, "attack", arguments("tcp" to "x", "stun" to "x", "group" to "links"))
        platform.deleteFiles(hostile)
        assertEquals(emptyList<Intent>(), started.toList())
    }

    /** A WebView starts other apps only from a real screen, and only after a real tap. */
    private fun onAScreen(test: suspend (Activity) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: Activity
            scenario.onActivity { activity = it }
            instrumentation.addMonitor(monitor)
            try {
                runBlocking { test(activity) }
            } finally {
                instrumentation.removeMonitor(monitor)
            }
        }
    }

    private suspend fun tap(activity: Activity, page: WebView) {
        withContext(Dispatchers.Main) { activity.addContentView(page, ViewGroup.LayoutParams(-1, -1)) }
        delay(1_000)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            withContext(Dispatchers.Main) {
                val event = MotionEvent.obtain(
                    down,
                    SystemClock.uptimeMillis(),
                    action,
                    page.width / 2f,
                    page.height / 2f,
                    0,
                )
                page.dispatchTouchEvent(event)
                event.recycle()
            }
            delay(80)
        }
    }

    private suspend fun waitUntil(condition: suspend () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(50)
    }

    @Test
    fun theDoorsLetInOnlyThisApp() {
        val packages = platform.context.packageManager
        assertTrue("this app itself, from either process", isOwnApp(Process.myUid()))
        assertFalse("Android", isOwnApp(Process.SYSTEM_UID))
        // Android draws web pages under IDs like this one, so a page that took over its browser is refused.
        assertFalse("a web page", isOwnApp(FIRST_ISOLATED_UID))
        // The test package has the same signature, but it is another app.
        val tests = packages.getPackageUid(instrumentation.context.packageName, 0)
        assertEquals(PackageManager.SIGNATURE_MATCH, packages.checkSignatures(tests, Process.myUid()))
        assertFalse("another app with the same signature", isOwnApp(tests))
        for (app in packages.getInstalledPackages(0)) {
            if (app.packageName == platform.context.packageName) continue
            assertFalse(app.packageName, isOwnApp(app.applicationInfo!!.uid))
        }
    }

    private companion object {
        /** Android's first ID for an isolated process, such as the one that draws a page. Its name for it isn't public. */
        const val FIRST_ISOLATED_UID = 99_000
    }
}
