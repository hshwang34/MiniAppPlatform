package dev.miniapp.platform

import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** An open mini-app: its page, and what Back does in it. */
@RunWith(AndroidJUnit4::class)
class MiniAppScreenTest : AppOnScreen() {
    /** Designs put their main button at the bottom with 100vh. That was 0 here, so the button sat in the middle. */
    @Test
    fun aPageKnowsHowHighItIs() = runBlocking<Unit> {
        install("quick-log")
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        val heights = page!!.run(
            """(() => {
                const probe = document.createElement('div');
                probe.style.cssText = 'position:absolute;height:100vh';
                document.body.append(probe);
                const height = probe.getBoundingClientRect().height;
                probe.remove();
                return Math.round(height) + ' of ' + window.innerHeight;
            })()""",
        ).trim('"')
        val (page100, shown) = heights.split(" of ").map(String::toInt)
        assertTrue(heights, shown > 300 && abs(page100 - shown) <= 1)
    }

    /** The builder's DayField: the app's own words, and the phone's date field over them, see-through. */
    @Test
    fun aTapOnASeeThroughDateFieldOpensTheCalendar() = runBlocking<Unit> {
        install("quick-log")
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        val view = page!!
        val (x, y) = view.run(
            """(() => {
                const box = document.createElement('div');
                box.style = 'position:fixed;top:40%;left:10%;width:80%;height:56px;background:white;z-index:9';
                const day = document.createElement('input');
                day.type = 'date';
                day.id = 'day';
                day.style = 'position:absolute;inset:0;width:100%;height:100%;min-height:0;margin:0;padding:0;border:0;opacity:0';
                box.append('No day yet', day);
                document.body.append(box);
                day.onclick = () => { try { day.showPicker(); } catch { } };
                day.oninput = () => { window.chosen = (window.chosen || 0) + 1; };
                const at = day.getBoundingClientRect();
                return [at.x + at.width / 3, at.y + at.height / 2].map((n) => n * window.devicePixelRatio).join(' ');
            })()""",
        ).trim('"').split(' ').map { it.toFloat() }
        val corner = IntArray(2)
        scenario!!.onActivity { view.getLocationOnScreen(corner) }
        shell("input tap ${(corner[0] + x).toInt()} ${(corner[1] + y).toInt()}")
        fun set() =
            instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button1")
                ?.firstOrNull()
        withTimeout(TIMEOUT) { while (set() == null) delay(100) }
        assertTrue(set()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        withTimeout(TIMEOUT) { while (view.run("document.getElementById('day').value") == "\"\"") delay(100) }
        assertEquals("the app hears of it once", "1", view.run("window.chosen"))
        assertEquals("\"${LocalDate.now()}\"", view.run("document.getElementById('day').value"))
    }

    @Test
    fun aShortcutOpensQuickLog() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
    }

    /** What an app has to do for its own inner screens, and nothing more. */
    @Test
    fun backLeavesAnInnerScreenBeforeItLeavesTheApp() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage("addEventListener('popstate', () => { document.title = 'came back' }); history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        back()
        waitFor("Nothing saved yet")
    }

    /** Apps made before the kit told the phone about inner screens only show a button. */
    @Test
    fun backPressesTheAppsOwnBackButtonIfItTellsNothing() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        inPage(
            """(() => {
                const back = document.createElement('button');
                back.ariaLabel = 'Back';
                back.style = 'position:fixed;top:40px;left:0;width:48px;height:48px';
                back.onclick = () => { document.title = 'came back'; back.remove(); };
                document.body.append(back);
            })()""",
        )
        touchPage()
        // Longer than the page is looked at after a touch.
        delay(1_500)
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        delay(1_500)
        back()
        waitFor("Nothing saved yet")
    }

    @Test
    fun aPageThatAddsScreensByItselfCantHoldThePerson() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage(
            "addEventListener('popstate', () => setTimeout(() => { history.pushState({}, ''); document.title = 'again' }, 1100)); history.pushState({}, '')",
        )
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "again" in inPage("document.title") }
        back()
        waitFor("Nothing saved yet")
    }

    @Test
    fun aTouchAfterBackMakesTheNextInnerScreenCount() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage("addEventListener('popstate', () => { document.title = 'came back' }); history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        touchPage()
        inPage("document.title = 'inside'; history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        back()
        waitFor("Nothing saved yet")
    }

    /** Chromium skips every screen that a page adds before the person has touched it, so a real app is always touched first. */
    private suspend fun touchPage() {
        inPage("window.touched = false; addEventListener('pointerup', () => { window.touched = true }, { once: true })")
        // A page that is still busy can miss a touch. A person touches again.
        waitForPage {
            scenario!!.onActivity {
                val page = it.window.decorView.findWebView()!!
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    MotionEvent.obtain(now, now, action, 1f, 1f, 0).run {
                        page.dispatchTouchEvent(this)
                        recycle()
                    }
                }
            }
            delay(50)
            inPage("window.touched") == "true"
        }
    }

    private fun goesBack(): Boolean {
        var can = false
        scenario!!.onActivity { can = it.window.decorView.findWebView()?.canGoBack() == true }
        return can
    }

    private fun back() {
        // The screen has to draw once before Back belongs to the page.
        compose.waitForIdle()
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }
}
