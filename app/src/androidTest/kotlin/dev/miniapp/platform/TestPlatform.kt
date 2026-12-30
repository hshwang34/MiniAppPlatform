package dev.miniapp.platform

import android.content.Context
import android.webkit.WebView
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AppSession
import dev.miniapp.core.Arrival
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Outside
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.ui.first.FirstViewModel
import dev.miniapp.platform.web.HiddenPageExecutor
import dev.miniapp.platform.web.MiniAppPage
import java.io.Closeable
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals

/**
 * The real gateway, database and WebViews, trusting a key made for this test run.
 *
 * @param outside what blocks, own addresses and notifications need. Without it the gateway has none of them.
 * @param clock the gateway's time. A test that waits for a notification gives its own.
 */
class TestPlatform(databaseName: String? = null, outside: Outside? = null, clock: Clock = PhoneClock) : Closeable {
    /**
     * The catalog with every block released and own addresses on. The tests use it, so that health and own addresses
     * stay proven while the catalog as it ships holds them back. A screen shown by a test gets this one passed in.
     */
    val catalog: Catalog = Catalog.standard.withEverythingReleased()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.targetContext
    private val signer = TestSigner()
    val database: PlatformDatabase =
        (
            if (databaseName == null) Room.inMemoryDatabaseBuilder<PlatformDatabase>(context)
            else Room.databaseBuilder<PlatformDatabase>(context, databaseName)
            )
            .setDriver(BundledSQLiteDriver())
            .build()
    /** Not the app's own folder. When the app starts, it deletes what no app in its own database owns. */
    private val root = File(context.filesDir, "test-miniapps")
    private val files = DiskAppFiles(root)
    val store = RoomStore(database)
    val gateway = Gateway(
        store,
        files,
        HiddenPageExecutor(context, files),
        clock,
        outside = outside?.run {
            Outside(broker, phoneBlocks, notifier, asker, scope, this@TestPlatform.catalog, zone)
        },
        known = catalog.takeIf { outside == null },
    )

    val reader = PackageReader(listOf(signer.publicKey), catalog)
    /** Kept only as long as this object. */
    val newApps = NewApps(object : NewApps.Kept {
        override fun read() = emptyList<String>()
        override fun write(appIds: List<String>) = Unit
    })
    val installer = Installer(store, gateway, reader, PhoneClock, newApps)

    suspend fun install(name: String): InstalledApp = gateway.install(reader.read(packageOf(name).inputStream()))

    /** Packs and signs a fixture from the test APK, or Quick Log from its built files. */
    fun packageOf(name: String): ByteArray {
        val assets = instrumentation.context.assets
        fun read(path: String) = assets.open(path).use { it.readBytes() }
        fun list(path: String): List<String> {
            val children = assets.list(path).orEmpty()
            return if (children.isEmpty()) listOf(path) else children.flatMap { list("$path/$it") }
        }
        val web = list("$name/web").associate { it.removePrefix("$name/web/") to read(it) }
        return TestPackage(read("$name/manifest.json").decodeToString(), web).build(signer)
    }

    /** Installs an app that is written in the test: its description, and the files of its page. */
    suspend fun install(
        manifest: String,
        web: Map<String, String>,
        arrival: Arrival = Arrival.MADE_HERE,
        into: Gateway = gateway,
    ): InstalledApp = into.install(read(manifest, web), arrival)

    fun read(
        manifest: String,
        web: Map<String, String> = mapOf("index.html" to "<!doctype html><title>App</title>"),
    ): VerifiedPackage =
        reader.read(TestPackage(manifest, web.mapValues { it.value.encodeToByteArray() }).build(signer).inputStream())

    suspend fun allow(app: InstalledApp, read: Boolean = false, change: Boolean = false) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))

    fun folder(app: InstalledApp) = files.folder(app)

    /** Opens the app's own screen, as the mini-app screen does. */
    suspend fun open(app: InstalledApp, on: Context = context, onStopped: (String) -> Unit = {}): OpenPage {
        val session = gateway.openScreen(app.appId)
        return withContext(Dispatchers.Main) {
            val page = MiniAppPage.open(
                on,
                app.appId,
                files.folder(app),
                app.appId,
                ScreenBridge(session),
                onStopped,
                session::pageLoadEnded,
            )
            page.load()
            OpenPage(session, page)
        }
    }

    /** Saves through the app's own bridge, as its screen does. */
    suspend fun save(app: InstalledApp, type: String, vararg records: JsonObject) = save(gateway, app, type, *records)

    suspend fun save(gateway: Gateway, app: InstalledApp, type: String, vararg records: JsonObject) {
        val session = gateway.openScreen(app.appId)
        val bridge = ScreenBridge(session)
        for (data in records) {
            val reply = bridge.onMessage(
                arguments("jsonrpc" to "2.0", "id" to 1, "method" to "records/create")
                    .plus("params" to arguments("type" to type, "data" to data)).let(::JsonObject).toString(),
            )
            check("\"result\"" in reply.orEmpty()) { reply.orEmpty() }
        }
        session.close()
    }

    override fun close() = database.close()

    fun deleteFiles(vararg apps: InstalledApp) {
        for (app in apps) File(root, app.appId).deleteRecursively()
    }
}

/**
 * A tap as a finger makes it: sent to the window in front, with the phone's own time. The taps of the screen tests
 * carry the test's clock, which the platform's questions rightly take for touches from before they were shown.
 *
 * @param x and [y] are places in that window.
 * @param flags as Android sets them, such as the one for a touch that came through another app's window.
 */
fun tapInFront(x: Float, y: Float, flags: Int = 0) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.runOnMainSync {
        // A sheet has a window of its own, above the activity's.
        val front = android.view.inspector.WindowInspector.getGlobalWindowViews().last { it.hasWindowFocus() }
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val properties =
                arrayOf(
                    android.view.MotionEvent.PointerProperties().apply {
                        id = 0
                        toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
                    },
                )
            val coords =
                arrayOf(
                    android.view.MotionEvent.PointerCoords().apply {
                        this.x = x
                        this.y = y
                        pressure = 1f
                        size = 1f
                    },
                )
            val event = android.view.MotionEvent.obtain(
                down, down + if (action == android.view.MotionEvent.ACTION_UP) 50 else 0, action, 1, properties,
                coords, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, flags,
            )
            front.dispatchTouchEvent(event)
            event.recycle()
        }
    }
    instrumentation.waitForIdleSync()
}

/** The first launch shows only once, and only to someone without apps. */
fun firstLaunchIsDone(context: Context, done: Boolean) {
    context.getSharedPreferences(FirstViewModel.PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean(
        FirstViewModel.DONE,
        done,
    ).commit()
}

suspend fun WebView.run(script: String): String = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { next -> evaluateJavascript(script) { next.resume(it) } }
}

class OpenPage(val session: AppSession, val page: MiniAppPage) {
    suspend fun run(script: String): String = page.view.run(script)

    /**
     * Until the app's own page is there and finished. Asking only whether "the document" is finished is not enough:
     * right after opening, that can still be the empty document every WebView starts with, and the next question
     * then lands in the new page before anything of it exists, even before the script that guards it has run.
     */
    suspend fun loaded() = withTimeout(20_000) {
        val ready = "location.origin === '${page.origin}' && document.readyState === 'complete' && !!document.body"
        while (run(ready) != "true") delay(50)
    }

    suspend fun waitForText(text: String) = withTimeout(10_000) {
        while (text !in run("document.body ? document.body.textContent : ''")) delay(50)
    }

    /** Types into Quick Log and taps Save. */
    suspend fun saveEntry(note: String, value: String) {
        waitForText("Save")
        run(
            """
            (() => {
              const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
              for (const [name, text] of [['note', '$note'], ['value', '$value']]) {
                const input = document.querySelector('input[name=' + name + ']');
                set.call(input, text);
                input.dispatchEvent(new Event('input', { bubbles: true }));
              }
            })()
            """,
        )
        delay(100)
        run("document.querySelector('button').click()")
        waitForText(note)
    }

    suspend fun close() = withContext(Dispatchers.Main) {
        session.close()
        page.close()
    }
}

fun arguments(vararg values: Pair<String, Any>) = JsonObject(
    values.associate { (name, value) ->
        name to when (value) {
            is JsonObject -> value
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
    },
)

suspend fun assertRefused(code: RefusalCode, block: suspend () -> Unit): Refusal {
    try {
        block()
    } catch (e: Refusal) {
        assertEquals(code, e.code)
        return e
    }
    throw AssertionError("Expected $code")
}

/** The phone's own address on its network, or null while it has none. */
fun phoneAddress(): String? = NetworkInterface.getNetworkInterfaces().asSequence()
    .filter { it.isUp && !it.isLoopback }
    .flatMap { it.inetAddresses.asSequence() }
    .firstOrNull { it is Inet4Address }?.hostAddress
