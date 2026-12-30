package dev.miniapp.platform

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.core.Gateway
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A real old database survives the update. The made-up ones are checked without a phone, in MigrationTest. */
@RunWith(AndroidJUnit4::class)
class RealDatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var opened: PlatformDatabase? = null

    @Before
    @After
    fun delete() {
        opened?.close()
        opened = null
        for (end in listOf("", "-wal", "-shm", "-journal", ".lck")) {
            File(context.getDatabasePath(REAL_NAME).path + end).delete()
        }
    }

    /** As [PlatformModule.database] does. Nothing here may throw data away: there is no fallback to a new database. */
    private fun open(name: String): PlatformDatabase =
        Room.databaseBuilder<PlatformDatabase>(context, name).setDriver(BundledSQLiteDriver()).build().also {
            opened = it
        }

    private suspend fun PlatformDatabase.number(query: String): Long = useReaderConnection { connection ->
        connection.usePrepared(query) {
            it.step()
            it.getLong(0)
        }
    }

    /** Says only where it went wrong. What a row holds is somebody's own data, so none of it is ever put in a message. */
    private inline fun <T> row(table: String, id: String, read: () -> T): T = try {
        read()
    } catch (e: Throwable) {
        throw AssertionError("$table $id: ${e::class.java.simpleName}")
    }

    private suspend fun PlatformDatabase.ids(query: String): List<List<String>> = useReaderConnection { connection ->
        connection.usePrepared(query) { found ->
            buildList { while (found.step()) add(List(found.getColumnCount()) { found.getText(it) }) }
        }
    }

    /**
     * Only runs when someone put a copy of a real database of version 3 on the device by hand. The copy is never part
     * of this project. It is opened the way the app opens its own, and then only read: nothing is undone or changed.
     */
    @Test
    fun aRealDatabaseOfVersion3OpensAndAllOfItCanBeRead() = runBlocking<Unit> {
        val real = File(REAL_FILE)
        assumeTrue("No real database on this device", real.canRead())
        val copy = context.getDatabasePath(REAL_NAME)
        copy.parentFile!!.mkdirs()
        try {
            real.inputStream().use { from -> copy.outputStream().use { from.copyTo(it) } }
        } catch (e: java.io.IOException) {
            assumeTrue("The real database can't be read by this app", false)
        }
        val tables = listOf("apps", "access", "records", "receipts", "tiles")
        val plain = BundledSQLiteDriver().open(copy.path)
        val before = try {
            fun number(query: String) = plain.prepare(query).use {
                it.step()
                it.getLong(0)
            }
            assertEquals("the version of the real database", 3L, number("PRAGMA user_version"))
            tables.associateWith { number("SELECT COUNT(*) FROM $it") }
        } finally {
            plain.close()
        }

        val database = open(REAL_NAME)
        assertEquals(5L, database.number("PRAGMA user_version"))
        for (table in tables) assertEquals(
            table,
            before.getValue(table),
            database.number("SELECT COUNT(*) FROM $table"),
        )

        val store = RoomStore(database)
        val gateway = Gateway(
            store,
            DiskAppFiles(File(context.cacheDir, "migration-test")),
            { error("Nothing runs here") },
            PhoneClock,
        )
        val apps = row("apps", "all") { gateway.apps() }
        assertEquals("apps", before.getValue("apps"), apps.size.toLong())
        for (app in apps) {
            row("apps", app.appId) {
                try {
                    Manifest.parse(app.manifestText, gateway.catalog)
                } catch (_: Refusal) {
                    // Closed: the app can't be used until an update repairs it, and everything else goes on.
                }
            }
            row("access", app.appId) { gateway.assistantAccess(app.appId) }
            row("facts", app.appId) { store.read { it.facts(app.appId) } }
            row("grants", app.appId) { store.read { it.grants(app.appId) } }
            row("records", "of ${app.appId}") { store.read { it.recordUsage(app.appId) } }
            // What can be undone in this app.
            row("receipts", "of ${app.appId}") { store.read { it.receiptsNotUndone(app.appId) } }
            row("receipts", "of ${app.appId}") { gateway.activity(app.appId) }
        }
        row("tiles", "all") { store.read { it.tiles() } }
        for ((appId, id) in database.ids("SELECT appId, id FROM records")) {
            assertTrue(
                "records $appId/$id",
                row("records", "$appId/$id") { store.read { it.record(appId, id) } } != null,
            )
        }
        for ((changeId) in database.ids("SELECT changeId FROM receipts")) {
            assertTrue("receipts $changeId", row("receipts", changeId) { store.read { it.receipt(changeId) } } != null)
        }
        row("receipts", "all") { gateway.activity() }
        row("receipts", "all, by request") { gateway.activityByRequest() }
        row("receipts", "the last request") { store.read { it.lastRequested() } }
        row("access", "all") { store.read { it.changesTurnedOff() } }
        // Reading left everything as it was.
        for (table in tables) assertEquals(
            table,
            before.getValue(table),
            database.number("SELECT COUNT(*) FROM $table"),
        )
    }

    private companion object {
        const val REAL_NAME = "migration-test-real.db"
        const val REAL_FILE = "/data/local/tmp/miniapp-real-v3.db"
    }
}
