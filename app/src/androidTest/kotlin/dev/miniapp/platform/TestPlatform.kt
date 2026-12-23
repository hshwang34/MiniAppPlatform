package dev.miniapp.platform

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.core.AppSession
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.web.HiddenPageExecutor
import dev.miniapp.platform.web.MiniAppPage
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.resume
import org.junit.Assert.assertEquals

/** The real gateway, database and WebViews, trusting a key made for this test run. */
class TestPlatform(databaseName: String? = null) : Closeable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.targetContext
    private val signer = TestSigner()
    val database: PlatformDatabase =
        (if (databaseName == null) Room.inMemoryDatabaseBuilder<PlatformDatabase>(context)
        else Room.databaseBuilder<PlatformDatabase>(context, databaseName))
            .setDriver(BundledSQLiteDriver())
            .build()
    private val files = DiskAppFiles(context)
    val store = RoomStore(database)
    val gateway = Gateway(store, files, HiddenPageExecutor(context, files), PhoneClock)

    /** Installs a fixture from the test APK, or Quick Log from its built files. */
    suspend fun install(name: String): InstalledApp {
        val assets = instrumentation.context.assets
        fun read(path: String) = assets.open(path).use { it.readBytes() }
        fun list(path: String): List<String> {
            val children = assets.list(path).orEmpty()
            return if (children.isEmpty()) listOf(path) else children.flatMap { list("$path/$it") }
        }
        val web = list("$name/web").associate { it.removePrefix("$name/web/") to read(it) }
        val bytes = TestPackage(read("$name/manifest.json").decodeToString(), web).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
    }

    suspend fun allow(app: InstalledApp, read: Boolean = false, change: Boolean = false) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))

    /** Opens the app's own screen, as the mini-app screen does. */
    suspend fun open(app: InstalledApp, onStopped: (String) -> Unit = {}): OpenPage {
        val session = gateway.openScreen(app.appId)
        return withContext(Dispatchers.Main) {
            val page = MiniAppPage(
                context, app.appId, files.folder(app), app.appId, ScreenBridge(session), onStopped,
            )
            page.load()
            OpenPage(session, page)
        }
    }

    override fun close() = database.close()

    fun deleteFiles(vararg apps: InstalledApp) {
        for (app in apps) File(context.filesDir, "miniapps/${app.appId}").deleteRecursively()
    }
}

class OpenPage(private val session: AppSession, val page: MiniAppPage) {
    suspend fun run(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { next -> page.view.evaluateJavascript(script) { next.resume(it) } }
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

suspend fun assertRefused(code: RefusalCode, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: Refusal) {
        assertEquals(code, e.code)
        return
    }
    throw AssertionError("Expected $code")
}
