package dev.miniapp.platform.data

import android.content.Context
import android.content.ContextWrapper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.FakePageLoad
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import java.io.Closeable
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** All that Room asks of Android when it is given a driver of its own: where a database lies. */
class FolderContext(private val folder: File) : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this
    override fun getDatabasePath(name: String) = File(folder, name)
    override fun getCacheDir() = folder
    override fun getSystemService(name: String): Any? = null
}

/**
 * The app's real database and store, on the SQLite the app brings along, and the real gateway over it. It runs on
 * the computer: only the pages of apps are missing, so every tool of Quick Log saves the same entry.
 *
 * @param name null for a database in memory.
 */
class TestDatabase(folder: File, name: String? = null) : Closeable {
    private val context = FolderContext(folder)
    val database: PlatformDatabase =
        (
            if (name == null) Room.inMemoryDatabaseBuilder<PlatformDatabase>(context)
            else Room.databaseBuilder<PlatformDatabase>(context, name)
            )
            .setDriver(BundledSQLiteDriver())
            .build()
    val store = RoomStore(database)
    private val clock = FakeClock()
    val gateway = Gateway(
        store,
        FakeFiles(),
        { call ->
            val entry = arguments("type" to "entry", "data" to arguments("note" to "Once", "value" to 1))
            call.onMessage(
                arguments("jsonrpc" to "2.0", "id" to 1, "method" to "records/create", "params" to entry).toString(),
                FakePageLoad(),
            )
            JsonObject(emptyMap())
        },
        clock,
    )
    private val signer = TestSigner()
    private val reader = PackageReader(listOf(signer.publicKey))
    val installer = Installer(
        store,
        gateway,
        reader,
        clock,
        NewApps(object : NewApps.Kept {
            override fun read() = emptyList<String>()
            override fun write(appIds: List<String>) = Unit
        }),
    )

    /** Quick Log's own description, without its page. */
    fun quickLog(): VerifiedPackage =
        reader.read(TestPackage(File("../miniapps/quick-log/manifest.json").readText()).build(signer).inputStream())

    override fun close() = database.close()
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
