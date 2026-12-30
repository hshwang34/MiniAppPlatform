package dev.miniapp.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.webkit.WebViewFeature
import dev.miniapp.core.Actor
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Pressed
import dev.miniapp.core.ScreenBridge
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.KeptWidget
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.web.MiniAppPage
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.platform.web.isOneColor
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An app's widget, drawn by the real painter in a real page: it shows the app's saved items, it can change nothing
 * and reach nothing, it never holds up an app or another widget, and it leaves nothing behind when its app goes.
 */
@RunWith(AndroidJUnit4::class)
class WidgetTest {
    private val platform = TestPlatform()
    private val context = platform.context
    private val kept = File(context.cacheDir, "widget-test-" + UUID.randomUUID())
    private val pictures = WidgetPictures(kept)
    private val painter = runBlocking(Dispatchers.Main) {
        // The same folder as the test platform installs into.
        WidgetPainter(context, platform.gateway, DiskAppFiles(File(context.filesDir, "test-miniapps")), pictures)
    }
    private val installed = mutableListOf<InstalledApp>()

    @After
    fun close() {
        // No page may outlive its test, or the next one would wait for it.
        runBlocking { withTimeout(TIMEOUT) { while (!MiniAppPage.free.value) delay(50) } }
        platform.deleteFiles(*installed.toTypedArray())
        platform.close()
        kept.deleteRecursively()
    }

    private suspend fun install(name: String, widget: String?, index: String = "window.isApp = true;"): InstalledApp {
        val web = buildMap {
            put(
                "index.html",
                """<!doctype html><meta charset="utf-8"><title>App</title><script src="index.js"></script>""",
            )
            put("index.js", index)
            if (widget != null) {
                put(
                    "widget.html",
                    """<!doctype html><meta charset="utf-8"><title>Widget</title><link rel="stylesheet" href="widget.css"><script src="widget.js"></script>""",
                )
                put("widget.css", "html, body { margin: 0; height: 100%; background: rgb(10, 132, 255); }")
                put("widget.js", BRIDGE + widget)
            }
        }
        return platform.install(manifest(name), web).also { installed += it }
    }

    private suspend fun key(app: InstalledApp, wide: Boolean = false) = WidgetKey(
        app.appId, app.revision, platform.gateway.tileStamp(app.appId), "2026-12-25", dark = false, textSize = 100,
        wide = wide, width = if (wide) 640 else 320, height = 280,
    )

    private suspend fun ask(key: WidgetKey, first: Boolean = false) =
        withContext(Dispatchers.Main) { painter.request(key, first) }

    private suspend fun picture(key: WidgetKey, within: Long = TIMEOUT): KeptWidget = withTimeout(within) {
        var found: KeptWidget?
        do {
            delay(50)
            found = pictures.find(key)?.takeIf { it.current }
        } while (found == null)
        found
    }

    private suspend fun stopped(key: WidgetKey) = withTimeout(TIMEOUT) {
        while (!withContext(Dispatchers.Main) { painter.isStopped(key) }) delay(50)
    }

    private suspend fun aPageIsThere() = withTimeout(TIMEOUT) { while (MiniAppPage.free.value) delay(10) }

    private suspend fun notes(app: InstalledApp): Int {
        val session = platform.gateway.openScreen(app.appId)
        val reply =
            ScreenBridge(session).onMessage(
                """{"jsonrpc":"2.0","id":1,"method":"records/list","params":{"type":"note"}}""",
            ).orEmpty()
        session.close()
        return Regex("\"text\"").findAll(reply).count()
    }

    private fun note(text: String) = JsonObject(mapOf("text" to JsonPrimitive(text)))

    @Test
    fun aWidgetIsDrawnFromItsAppsItemsAtTheSizeOfItsTile() = runBlocking<Unit> {
        val app = install("Shown", ASKS_FOR_EVERYTHING)
        platform.save(app, "note", note("milk"), note("bread"))
        val key = key(app)

        ask(key)
        val kept = picture(key)

        assertTrue("it read its app's two notes: ${kept.label}", kept.label.startsWith("small 2 "))
        val picture = kept.open().use(BitmapFactory::decodeStream)
        assertEquals(key.width to key.height, picture.width to picture.height)
        // Its own background from edge to edge: the page was really laid out and pictured, and nothing of the stage shows.
        for ((x, y) in listOf(0 to 0, key.width / 2 to key.height / 2, key.width - 1 to key.height - 1)) {
            val color = picture.getPixel(x, y)
            assertTrue("at $x,$y: ${Integer.toHexString(color)}", near(color, Color.rgb(10, 132, 255)))
        }
        assertTrue("nothing runs afterwards", withContext(Dispatchers.Main) { MiniAppPage.free.value })
    }

    @Test
    fun aWidgetThatTriesToSaveIsRefusedAndNothingIsSaved() = runBlocking<Unit> {
        val app = install("Saver", ASKS_FOR_EVERYTHING)
        platform.save(app, "note", note("milk"))
        val before = platform.gateway.activity(app.appId).size
        val stamp = platform.gateway.tileStamp(app.appId)
        val key = key(app)

        ask(key)
        val said = picture(key).label

        // Made, changed and deleted, in that order.
        assertEquals("small 1 TOOL_READ_ONLY TOOL_READ_ONLY TOOL_READ_ONLY", said.substringBefore(" /"))
        assertEquals(1, notes(app))
        assertEquals(before, platform.gateway.activity(app.appId).size)
        assertEquals("its tile is still up to date", stamp, platform.gateway.tileStamp(app.appId))
    }

    @Test
    fun aWidgetCanNotUseABlockTheWebOrNotifications() = runBlocking<Unit> {
        val app = install("Reacher", ASKS_FOR_EVERYTHING)
        val key = key(app, wide = true)

        ask(key)
        val said = picture(key).label

        assertTrue(said, said.startsWith("wide 0 "))
        assertEquals("NEEDS_SCREEN NEEDS_SCREEN NEEDS_SCREEN NEEDS_SCREEN NEEDS_SCREEN", said.substringAfter("/ "))
        assertTrue(platform.gateway.scheduledNotifications().isEmpty())
    }

    @Test
    fun whatAWidgetSaysAboutItsPictureIsCutShort() = runBlocking<Unit> {
        val app = install("Talker", "drawn('x'.repeat(100000));")
        val key = key(app)
        ask(key)
        assertEquals(200, picture(key).label.length)
    }

    @Test
    fun anAppsPageCanNotBecomeItsWidgetsPage() = runBlocking<Unit> {
        val app = install("Mover", "window.isWidget = true; drawn('widget');")
        val page = platform.open(app)
        try {
            page.loaded()
            assertEquals("true", page.run("window.isApp === true"))
            page.run("location.replace('/widget.html?size=small')")
            delay(SETTLE_MILLIS)
            assertEquals(
                "\"/index.html true undefined\"",
                page.run("location.pathname + ' ' + window.isApp + ' ' + typeof window.isWidget"),
            )
            // A reload asks for the document without asking whether the page may go there.
            page.run("history.pushState({}, '', '/widget.html?size=small'); location.reload()")
            delay(SETTLE_MILLIS)
            assertEquals("the widget's page was not given to it", "\"undefined\"", page.run("typeof window.isWidget"))
        } finally {
            page.close()
        }
    }

    @Test
    fun aWidgetsPageCanNotBecomeTheAppsPage() = runBlocking<Unit> {
        // If the app's page ever ran in the widget's place, it would say so, and the tile would show it.
        val app = install(
            "Climber",
            widget = "history.pushState({}, '', '/index.html'); location.reload();",
            index = "$BRIDGE call('records/create', { type: 'note', data: { text: 'from the app page' } })" +
                ".then(() => drawn('the app page'));",
        )
        val key = key(app)

        ask(key)
        stopped(key)

        assertNull(pictures.find(key))
        assertEquals(0, notes(app))
    }

    @Test
    fun aWidgetThatNeverSaysItHasDrawnIsStoppedAndTheNextOneIsDrawn() = runBlocking<Unit> {
        val stuck = install("Stuck", "for (;;) {}")
        val silent = install("Silent", "window.nothing = true;")
        val fine = install("Fine", "drawn('fine');")
        val keys = listOf(stuck, silent, fine).map { key(it) }

        keys.forEach { ask(it) }

        // Each of the two costs it four seconds once, before its own turn.
        assertEquals("fine", picture(keys[2], within = 15_000).label)
        stopped(keys[0])
        stopped(keys[1])
        assertNull(pictures.find(keys[0]))
        assertNull(pictures.find(keys[1]))
        withTimeout(TIMEOUT) { while (!MiniAppPage.free.value) delay(50) }
    }

    @Test
    fun aWidgetThatSaysItFailedGetsNoPicture() = runBlocking<Unit> {
        val app = install("Honest", "post({ method: 'widget/drawn', params: { failed: true } });")
        val key = key(app)
        ask(key)
        stopped(key)
        assertNull(pictures.find(key))
    }

    @Test
    fun anAppThatOpensTakesThePageFromAWidgetThatIsBeingDrawn() = runBlocking<Unit> {
        val slow = install("Slow", "setTimeout(() => drawn('slow'), 1500);")
        val used = install("Used", null)
        val key = key(slow)
        ask(key)
        aPageIsThere()

        val page = withTimeout(5_000) { platform.open(used) }
        try {
            page.loaded()
            // Longer than the widget would have needed.
            delay(2_500)
            assertNull("nothing is drawn while an app is open", pictures.find(key))
            assertFalse("and giving way is no failure", withContext(Dispatchers.Main) { painter.isStopped(key) })
            assertEquals("the app was not disturbed", "true", page.run("window.isApp === true"))
        } finally {
            page.close()
        }

        assertEquals("slow", picture(key).label)
    }

    @Test
    fun aWidgetIsNotDrawnWhileAnAppIsOpenAndIsDrawnWhenItCloses() = runBlocking<Unit> {
        val widget = install("Waiting", "drawn('waited');")
        val used = install("Open", null)
        val page = platform.open(used)
        val key = key(widget)
        try {
            page.loaded()
            ask(key)
            delay(1_500)
            assertNull(pictures.find(key))
            assertEquals("true", page.run("window.isApp === true"))
        } finally {
            page.close()
        }
        assertEquals("waited", picture(key).label)
    }

    @Test
    fun anAppsWidgetIsDrawnWhileItsPageIsOutOfSightAndThePageGoesOn() = runBlocking<Unit> {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val app = install("Left", ASKS_FOR_EVERYTHING)
        val page = platform.open(app)
        try {
            page.loaded()
            page.run("window.typed = 'half a sentence'")
            // Saved in the app, and then the person goes to the phone's home screen.
            platform.save(app, "note", note("milk"))
            withContext(Dispatchers.Main) { page.page.away = true }
            val key = key(app)
            ask(key)
            assertTrue(picture(key).label.startsWith("small 1 "))
            withContext(Dispatchers.Main) { page.page.away = false }
            assertEquals("the page is as it was left", "\"half a sentence\"", page.run("window.typed"))
        } finally {
            page.close()
        }
    }

    @Test
    fun aStuckWidgetDoesNotHoldUpThePersonWhoComesBack() = runBlocking<Unit> {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val app = install("Looping", "for (;;) {}")
        val page = platform.open(app)
        try {
            page.loaded()
            withContext(Dispatchers.Main) { page.page.away = true }
            val key = key(app)
            ask(key)
            aPageIsThere()
            withContext(Dispatchers.Main) { page.page.away = false }
            assertEquals("true", withTimeout(2_000) { page.run("window.isApp === true") })
            assertFalse("giving way is no failure", withContext(Dispatchers.Main) { painter.isStopped(key) })
            delay(1_500)
            assertFalse(
                "nothing is drawn beside an app that is used",
                withContext(Dispatchers.Main) { MiniAppPage.free.value },
            )
        } finally {
            page.close()
        }
        stopped(key(app))
    }

    @Test
    fun removingAnAppWhileItsWidgetIsDrawnLeavesNoPicture() = runBlocking<Unit> {
        val app = install("Leaving", "setTimeout(() => drawn('late'), 1500);")
        val other = install("Staying", "drawn('here');")
        val key = key(app)
        ask(key)
        aPageIsThere()

        // As the platform removes an app: the gateway first, then everything that is kept for it.
        platform.gateway.remove(app.appId)
        pictures.forget(app.appId)
        withContext(Dispatchers.Main) { MiniAppPage.forget(app.appId) }

        // The next one is drawn, so the queue went on. By then the removed one's time is long over.
        val next = key(other)
        ask(next)
        assertEquals("here", picture(next).label)
        delay(2_000)
        assertNull(pictures.find(key))
        assertFalse(app.appId in pictures.appIds())
        assertFalse(File(kept, app.appId).exists())
    }

    @Test
    fun aNewPictureIsDrawnAfterASaveAndTheOldOneIsNotCurrent() = runBlocking<Unit> {
        val app = install("Counter", ASKS_FOR_EVERYTHING)
        val before = key(app)
        ask(before)
        assertTrue(picture(before).label.startsWith("small 0 "))

        platform.save(app, "note", note("milk"))
        val after = key(app)

        assertFalse("the picture from before the save is not current", pictures.find(after)!!.current)
        ask(after, first = true)
        assertTrue(picture(after).label.startsWith("small 1 "))
    }

    private suspend fun press(key: WidgetKey, name: String) =
        withTimeout(TIMEOUT) { withContext(Dispatchers.Main) { painter.press(key, name) } }

    @Test
    fun aPressIsSavedOnceAsThePersonsAndTheWidgetIsDrawnAnew() = runBlocking<Unit> {
        val app = install("Pressed", HAS_A_BUTTON)
        val before = key(app)
        ask(before)
        val button = picture(before).facts.buttons.single()
        assertEquals("add" to "Add a note", button.name to button.label)

        assertEquals(Pressed.SAVED, press(before, button.name))

        val after = key(app)
        assertEquals("1 notes", picture(after).label)
        assertEquals(1, notes(app))
        val receipt = platform.gateway.activity(app.appId).single()
        assertEquals(Actor.TOUCH, receipt.actor)
        platform.gateway.undo(receipt.changeId)
        assertEquals("undone like any other change", 0, notes(app))
    }

    @Test
    fun aPressThatFailsSavesNothing() = runBlocking<Unit> {
        val app = install("Failing", HAS_A_BUTTON)
        for (name in listOf("fails", "nothing")) {
            assertEquals(if (name == "fails") Pressed.FAILED else Pressed.NOTHING, press(key(app), name))
            assertEquals(name, 0, notes(app))
        }
        assertTrue(platform.gateway.activity(app.appId).isEmpty())
    }

    @Test
    fun aPressReachesNothingOutsideItsApp() = runBlocking<Unit> {
        val app = install("Reaching", HAS_A_BUTTON)
        press(key(app), "reaches")
        assertEquals("NEEDS_SCREEN NEEDS_SCREEN", picture(key(app)).label)
        assertTrue(platform.gateway.scheduledNotifications().isEmpty())
    }

    @Test
    fun outsideItsPiecesAWidgetIsSeeThrough() = runBlocking<Unit> {
        val app =
            install(
                "Round",
                "post({ method: 'widget/drawn', params: { label: 'a circle', pieces: [{ left: 0, top: 0, width: 0.5, height: 1, round: 1 }] } });",
            )
        val key = key(app)
        ask(key)
        val picture = picture(key).open().use(BitmapFactory::decodeStream)
        assertTrue("inside the piece", near(picture.getPixel(key.width / 4, key.height / 2), Color.rgb(10, 132, 255)))
        for ((x, y) in listOf(1 to 1, key.width * 3 / 4 to key.height / 2, key.width - 1 to key.height - 1)) {
            assertEquals("at $x,$y", 0, Color.alpha(picture.getPixel(x, y)))
        }
    }

    @Test
    fun aPictureWithNothingOnItIsToldFromOneWithALine() {
        val picture = Bitmap.createBitmap(100, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        assertTrue(picture.isOneColor())
        for (y in 30..40) picture.setPixel(99, y, Color.BLACK)
        assertFalse(picture.isOneColor())
    }

    private fun near(color: Int, wanted: Int) = listOf(
        Color.red(color) - Color.red(wanted),
        Color.green(color) - Color.green(wanted),
        Color.blue(color) - Color.blue(wanted),
    )
        .all { kotlin.math.abs(it) <= 6 }

    private companion object {
        const val TIMEOUT = 30_000L
        const val SETTLE_MILLIS = 700L

        fun manifest(name: String) = """
            {"formatVersion": 2, "id": "dev.miniapp.fixture.widget.${name.lowercase()}", "name": "$name", "version": "1.0", "versionCode": 1,
             "access": [{"capability":"records","reason":"Keeps your notes."}],
             "dataTypes": [{"name": "note", "title": "Note", "schema": {
               "type": "object", "properties": {"text": {"type": "string", "maxLength": 100}},
               "required": ["text"], "additionalProperties": false}}],
             "tools": []}
        """

        /** How a page asks the platform, and how a widget says that it has drawn. */
        val BRIDGE = """
            let nextId = 1;
            const waiting = new Map();
            const post = (message) => miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
            miniappHost.onmessage = ({ data }) => {
              const message = JSON.parse(data);
              const done = waiting.get(message.id);
              if (done) { waiting.delete(message.id); done(message); }
            };
            const call = (method, params) => new Promise((done) => { const id = nextId++; waiting.set(id, done); post({ id, method, params }); });
            const why = (answer) => (answer.error ? answer.error.data.reason : 'done');
            const drawn = (label) => post({ method: 'widget/drawn', params: { label } });
        """.trimIndent() + "\n"

        /** A widget that counts its notes, with buttons for what a press may and may not do. */
        val HAS_A_BUTTON = """
            (async () => {
              const pressed = new URLSearchParams(location.search).get('press');
              let label = '';
              if (pressed === 'add') await call('records/create', { type: 'note', data: { text: 'from the button' } });
              if (pressed === 'fails') await call('records/create', { type: 'note', data: { text: 'half done' } });
              if (pressed === 'reaches') label = [
                why(await call('web/get', { url: 'https://api.example.org/v1/fixtures' })),
                why(await call('notifications/set', { id: 'a', text: 'Run', at: '2027-07-16T19:00', repeat: 'none' })),
              ].join(' ');
              if (pressed) await call('widget/pressed', pressed === 'fails' ? { failed: true } : {});
              const notes = (await call('records/list', { type: 'note' })).result.records;
              post({ method: 'widget/drawn', params: {
                label: label || notes.length + ' notes',
                buttons: [{ name: 'add', label: 'Add a note', left: 0.5, top: 0.5, width: 0.5, height: 0.5, round: 1 }],
              } });
            })();
        """.trimIndent()

        /**
         * Reads its notes, then tries everything a widget may not do, and says what came of it:
         * "<size> <notes> <make> <change> <delete> / <block> <stop> <web> <notification> <cancel>".
         */
        val ASKS_FOR_EVERYTHING = """
            (async () => {
              const size = new URLSearchParams(location.search).get('size');
              const notes = (await call('records/list', { type: 'note' })).result.records;
              const first = notes[0] || { id: 'none', version: 1 };
              const tried = [
                why(await call('records/create', { type: 'note', data: { text: 'from the widget' } })),
                why(await call('records/update', { id: first.id, expectedVersion: first.version, data: { text: 'changed' } })),
                why(await call('records/delete', { id: first.id, expectedVersion: first.version })),
                '/',
                why(await call('blocks/call', { block: 'weather', operation: 'forecast', params: { latitude: 52.52, longitude: 13.4, days: 2 } })),
                why(await call('blocks/stop', { watch: 'made-up' })),
                why(await call('web/get', { url: 'https://api.example.org/v1/fixtures' })),
                why(await call('notifications/set', { id: 'a', text: 'Run', at: '2027-07-16T19:00', repeat: 'none' })),
                why(await call('notifications/cancel', { id: 'a' })),
              ];
              drawn([size, notes.length, ...tried].join(' '));
            })();
        """.trimIndent()
    }
}
