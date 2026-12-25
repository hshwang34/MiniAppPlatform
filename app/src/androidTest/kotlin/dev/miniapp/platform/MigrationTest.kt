package dev.miniapp.platform

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.core.AppFacts
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.platform.data.AccessRow
import dev.miniapp.platform.data.AppRow
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.ReceiptRow
import dev.miniapp.platform.data.RecordRow
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.data.TileRow
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A phone that has an earlier version keeps everything when the platform is updated. The old database is made from
 * the schema that Room wrote down for that version, filled by hand, and then opened the way the app opens its own.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val file = context.getDatabasePath(NAME)
    private var opened: PlatformDatabase? = null

    @Before
    @After
    fun delete() {
        opened?.close()
        opened = null
        for (name in listOf(NAME, REAL_NAME)) for (end in listOf("", "-wal", "-shm", "-journal", ".lck")) {
            File(context.getDatabasePath(name).path + end).delete()
        }
    }

    private fun text(value: String?) = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    /** Makes the database of [version] from its schema, with rows in every table it has. */
    private fun old(version: Int) {
        val schema = instrumentation.context.assets.open("${PlatformDatabase::class.java.name}/$version.json")
            .use { Json.parseToJsonElement(it.readBytes().decodeToString()) }.jsonObject.getValue("database").jsonObject
        assertEquals(version, schema.getValue("version").jsonPrimitive.content.toInt())
        file.parentFile!!.mkdirs()
        val connection = BundledSQLiteDriver().open(file.path)
        try {
            for (entity in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = entity.getValue("tableName").jsonPrimitive.content
                val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                for (made in listOf(entity) + indices) {
                    connection.execSQL(made.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            for (query in schema.getValue("setupQueries").jsonArray) connection.execSQL(query.jsonPrimitive.content)

            for (app in APPS) connection.execSQL(
                "INSERT INTO apps (appId, packageId, name, version, versionCode, revision, signerId, manifestText, installedAt) " +
                    "VALUES (${text(app.appId)}, ${text(app.packageId)}, ${text(app.name)}, ${text(app.version)}, " +
                    "${app.versionCode}, ${text(app.revision)}, ${text(app.signerId)}, ${text(app.manifestText)}, ${app.installedAt})",
            )
            for (access in ACCESS) connection.execSQL(
                if (version == 3) "INSERT INTO access (appId, assistantRead, assistantChange) VALUES " +
                    "(${text(access.appId)}, ${if (access.assistantRead) 1 else 0}, ${if (access.assistantChange) 1 else 0})"
                // Version 4 has the column. Here the person turned changes on again for the first app, and was not
                // asked yet for the second.
                else "INSERT INTO access (appId, assistantRead, assistantChange, askAgain) VALUES " +
                    "(${text(access.appId)}, ${if (access.assistantRead) 1 else 0}, " +
                    "${if (access.appId == CLOSET) 1 else 0}, ${if (access.appId == CLOSET) 0 else 1})",
            )
            for (tile in TILES) connection.execSQL(
                "INSERT INTO tiles (appId, position, size) VALUES (${text(tile.appId)}, ${tile.position}, ${text(tile.size)})",
            )
            for (record in RECORDS) connection.execSQL(
                "INSERT INTO records (appId, id, type, version, data, createdAt, updatedAt, sizeBytes) VALUES " +
                    "(${text(record.appId)}, ${text(record.id)}, ${text(record.type)}, ${record.version}, ${text(record.data)}, " +
                    "${record.createdAt}, ${record.updatedAt}, ${record.sizeBytes})",
            )
            for (receipt in RECEIPTS) {
                val since4 = if (version == 3) "" else ", requestId, incomplete, undoneBy"
                val values4 = if (version == 3) "" else ", ${text(receipt.requestId)}, 0, NULL"
                connection.execSQL(
                    "INSERT INTO receipts (changeId, appId, appName, actor, toolLabel, toolProvider, changes, labels, " +
                        "savedAt, undoneAt, sizeBytes$since4) VALUES (${text(receipt.changeId)}, ${text(receipt.appId)}, " +
                        "${text(receipt.appName)}, ${text(receipt.actor)}, ${text(receipt.toolLabel)}, ${text(receipt.toolProvider)}, " +
                        "${text(receipt.changes)}, ${text(receipt.labels)}, ${receipt.savedAt}, ${receipt.undoneAt ?: "NULL"}, " +
                        "${receipt.sizeBytes}$values4)",
                )
            }
            connection.execSQL("PRAGMA user_version = $version")
        } finally {
            connection.close()
        }
    }

    /** As [PlatformModule.database] does. Nothing here may throw data away: there is no fallback to a new database. */
    private fun open(name: String = NAME): PlatformDatabase =
        Room.databaseBuilder<PlatformDatabase>(context, name).setDriver(BundledSQLiteDriver()).build().also { opened = it }

    private suspend fun PlatformDatabase.number(query: String): Long =
        useReaderConnection { connection -> connection.usePrepared(query) { it.step(); it.getLong(0) } }

    /** What both updates must leave exactly as it was. */
    private suspend fun assertEverythingIsStillThere(database: PlatformDatabase, requestIds: Boolean) {
        val dao = database.dao()
        assertEquals(5L, database.number("PRAGMA user_version"))
        assertEquals(APPS.sortedBy { it.name }, dao.apps())
        assertEquals(TILES, dao.tiles())
        for (record in RECORDS) assertEquals(record, dao.record(record.appId, record.id))
        assertEquals(RECORDS.size.toLong(), database.number("SELECT COUNT(*) FROM records"))
        assertEquals(RECEIPTS.size.toLong(), database.number("SELECT COUNT(*) FROM receipts"))
        RECEIPTS.forEachIndexed { index, receipt ->
            // In the order of saving. What version 4 added is empty for a change from before it.
            val expected = receipt.copy(
                position = index + 1L, requestId = receipt.requestId.takeIf { requestIds }, incomplete = false, undoneBy = null,
            )
            assertEquals(expected, dao.receipt(receipt.changeId))
        }
        // Version 5 only added tables. An app from before has no row in them, which reads as "nobody was asked".
        for (table in listOf("grants", "facts", "cached", "request_log", "request_times", "notifications", "carried")) {
            assertEquals(table, 0L, database.number("SELECT COUNT(*) FROM $table"))
        }
        assertNull(dao.carried())
    }

    /** The store reads the old rows, and a change from before the update can still be undone. */
    private suspend fun assertTheStoreWorks(database: PlatformDatabase, access: Map<String, AssistantAccess>) {
        val store = RoomStore(database)
        store.read { tx ->
            val closet = tx.app(CLOSET)!!
            assertEquals("Closet", closet.name)
            assertEquals(MANIFEST_1, closet.manifestText)
            assertEquals(closet, tx.appByPackage("dev.miniapp.fixture.closet"))
            // Nobody was asked about anything yet, and notifications are not turned off.
            assertEquals(AppFacts(), tx.facts(CLOSET))
            assertEquals(emptyList<Any>(), tx.grants(CLOSET))
            for ((appId, expected) in access) assertEquals(appId, expected, tx.access(appId))
            assertEquals(listOf(Tile(CLOSET, TileSize.WIDE), Tile(NOTES, TileSize.SMALL)), tx.tiles())
            assertEquals(2, tx.recordUsage(CLOSET).count)
            val coat = tx.record(CLOSET, "coat")!!
            assertEquals(2L, coat.version)
            assertEquals(JsonPrimitive(120), coat.data["price"])
            assertEquals(listOf("price-change", "coat-added"), tx.receiptSummaries(CLOSET, 10).map { it.changeId })
        }
        val gateway = Gateway(
            store, DiskAppFiles(File(context.cacheDir, "migration-test")), { error("Nothing runs here") }, PhoneClock,
        )
        gateway.undo("price-change")
        store.read { tx ->
            val coat = tx.record(CLOSET, "coat")!!
            assertEquals(JsonObject(mapOf("name" to JsonPrimitive("Coat"), "price" to JsonPrimitive(100))), coat.data)
            assertEquals(3L, coat.version)
            assertTrue(tx.receipt("price-change")!!.undoneAt != null)
            // The other items were not touched.
            assertEquals(JsonPrimitive("Scarf"), tx.record(CLOSET, "scarf")!!.data["name"])
        }
        // What was undone before the update stays undone.
        val again = runCatching { gateway.undo("note-added") }.exceptionOrNull()
        assertTrue("$again", again is Refusal && again.code == RefusalCode.UNDO_NOT_POSSIBLE)
    }

    @Test
    fun aPhoneWithVersion3KeepsEverythingAndIsAskedAgainAboutChanges() = runBlocking<Unit> {
        old(3)
        val database = open()
        assertEverythingIsStillThere(database, requestIds = false)
        // Until version 3, change access meant that the person approved every change. So it is off for every app,
        // and the apps that had it are the ones to ask again. Reading stays as it was.
        val dao = database.dao()
        assertEquals(AccessRow(CLOSET, assistantRead = true, assistantChange = false, askAgain = true), dao.access(CLOSET))
        assertEquals(AccessRow(NOTES, assistantRead = true, assistantChange = false, askAgain = false), dao.access(NOTES))
        assertEquals(listOf(CLOSET), dao.changesTurnedOff())
        assertTheStoreWorks(database, mapOf(CLOSET to AssistantAccess(read = true, change = false), NOTES to AssistantAccess(read = true)))
    }

    @Test
    fun aPhoneWithVersion4KeepsEverythingAndItsAnswersAboutChanges() = runBlocking<Unit> {
        old(4)
        val database = open()
        assertEverythingIsStillThere(database, requestIds = true)
        // Nothing is turned off a second time: what the person decided in version 4 stands.
        val dao = database.dao()
        assertEquals(AccessRow(CLOSET, assistantRead = true, assistantChange = true, askAgain = false), dao.access(CLOSET))
        assertEquals(AccessRow(NOTES, assistantRead = true, assistantChange = false, askAgain = true), dao.access(NOTES))
        assertEquals(listOf(NOTES), dao.changesTurnedOff())
        assertTheStoreWorks(database, mapOf(CLOSET to AssistantAccess(read = true, change = true), NOTES to AssistantAccess(read = true)))
    }

    @Test
    fun theUpdatedDatabaseOpensASecondTimeWithNothingChanged() = runBlocking<Unit> {
        old(3)
        open().also { assertEverythingIsStillThere(it, requestIds = false) }.close()
        val database = open()
        assertEverythingIsStillThere(database, requestIds = false)
        // The step from 3 to 4 ran once. A second run would have cleared who is to be asked again.
        assertEquals(listOf(CLOSET), database.dao().changesTurnedOff())
    }

    // A real phone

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
            fun number(query: String) = plain.prepare(query).use { it.step(); it.getLong(0) }
            assertEquals("the version of the real database", 3L, number("PRAGMA user_version"))
            tables.associateWith { number("SELECT COUNT(*) FROM $it") }
        } finally {
            plain.close()
        }

        val database = open(REAL_NAME)
        assertEquals(5L, database.number("PRAGMA user_version"))
        for (table in tables) assertEquals(table, before.getValue(table), database.number("SELECT COUNT(*) FROM $table"))

        val store = RoomStore(database)
        val gateway = Gateway(
            store, DiskAppFiles(File(context.cacheDir, "migration-test")), { error("Nothing runs here") }, PhoneClock,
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
            assertTrue("records $appId/$id", row("records", "$appId/$id") { store.read { it.record(appId, id) } } != null)
        }
        for ((changeId) in database.ids("SELECT changeId FROM receipts")) {
            assertTrue("receipts $changeId", row("receipts", changeId) { store.read { it.receipt(changeId) } } != null)
        }
        row("receipts", "all") { gateway.activity() }
        row("receipts", "all, by request") { gateway.activityByRequest() }
        row("receipts", "the last request") { store.read { it.lastRequested() } }
        row("access", "all") { store.read { it.changesTurnedOff() } }
        // Reading left everything as it was.
        for (table in tables) assertEquals(table, before.getValue(table), database.number("SELECT COUNT(*) FROM $table"))
    }

    private companion object {
        const val NAME = "migration-test.db"
        const val REAL_NAME = "migration-test-real.db"
        const val REAL_FILE = "/data/local/tmp/miniapp-real-v3.db"
        const val CLOSET = "0f3c1d2e4b5a69788796a5b4c3d2e1f0"
        const val NOTES = "9a8b7c6d5e4f30211203f4e5d6c7b8a9"

        /** Format 1, as every app from before blocks has it. */
        const val MANIFEST_1 = """{"formatVersion": 1, "id": "dev.miniapp.fixture.closet", "name": "Closet", "version": "1.0", "versionCode": 1,
 "access": [{"capability": "records", "reason": "Saves your items."}],
 "dataTypes": [{"name": "item", "title": "Item", "schema": {"type": "object", "required": ["name"], "additionalProperties": false,
   "properties": {"name": {"type": "string", "title": "Name"}, "price": {"type": "number", "title": "Price"}}}}],
 "tools": []}"""
        const val MANIFEST_NOTES = """{"formatVersion": 1, "id": "dev.miniapp.fixture.notes", "name": "Notes", "version": "2.1", "versionCode": 3,
 "access": [{"capability": "records", "reason": "Keeps your notes."}],
 "dataTypes": [{"name": "note", "title": "Note", "schema": {"type": "object", "required": ["text"], "additionalProperties": false,
   "properties": {"text": {"type": "string", "title": "Text"}}}}],
 "tools": []}"""

        val APPS = listOf(
            AppRow(CLOSET, "dev.miniapp.fixture.closet", "Closet", "1.0", 1, "revision-1", "signer-1", MANIFEST_1, 1_780_000_000_000),
            AppRow(NOTES, "dev.miniapp.fixture.notes", "Notes", "2.1", 3, "revision-7", "signer-1", MANIFEST_NOTES, 1_780_000_100_000),
        )

        /** As version 3 has them: the first app may be read and changed, the second only read. */
        val ACCESS = listOf(AccessRow(CLOSET, assistantRead = true, assistantChange = true), AccessRow(NOTES, true, false))
        val TILES = listOf(TileRow(CLOSET, 0, "WIDE"), TileRow(NOTES, 1, "SMALL"))

        private fun record(appId: String, id: String, type: String, version: Long, data: String, at: Long, updated: Long = at) =
            RecordRow(appId, id, type, version, data, at, updated, data.encodeToByteArray().size)

        val RECORDS = listOf(
            record(CLOSET, "coat", "item", 2, """{"name":"Coat","price":120}""", 1_780_000_200_000, 1_780_000_300_000),
            record(CLOSET, "scarf", "item", 1, """{"name":"Scarf"}""", 1_780_000_250_000),
            record(NOTES, "first", "note", 1, """{"text":"It's a note with a quote ' in it"}""", 1_780_000_400_000),
        )

        private fun receipt(
            changeId: String, appId: String, appName: String, actor: String, tool: String?, provider: String?, changes: String,
            labels: String, savedAt: Long, undoneAt: Long? = null, requestId: String? = null,
        ) = ReceiptRow(
            changeId = changeId, appId = appId, appName = appName, actor = actor, toolLabel = tool, toolProvider = provider,
            changes = changes, labels = labels, savedAt = savedAt, undoneAt = undoneAt,
            sizeBytes = changes.encodeToByteArray().size, requestId = requestId,
        )

        /** In the order of saving. The second can be undone, and the third was undone before the update. */
        val RECEIPTS = listOf(
            receipt(
                "coat-added", CLOSET, "Closet", "TOUCH", null, null,
                """[{"kind":"CREATE","recordId":"coat","type":"item","typeTitle":"Item","after":{"version":1,"createdAt":1780000200000,"data":{"name":"Coat","price":100}}}]""",
                """[{"kind":"CREATE","typeTitle":"Item"}]""", 1_780_000_200_000,
            ),
            receipt(
                "price-change", CLOSET, "Closet", "ASSISTANT", "Change Item", "PLATFORM",
                """[{"kind":"UPDATE","recordId":"coat","type":"item","typeTitle":"Item","before":{"version":1,"createdAt":1780000200000,"data":{"name":"Coat","price":100}},"after":{"version":2,"createdAt":1780000200000,"data":{"name":"Coat","price":120}}}]""",
                """[{"kind":"UPDATE","typeTitle":"Item"}]""", 1_780_000_300_000,
                // Only version 4 knows which request saved a change.
                requestId = "request-1",
            ),
            receipt(
                "note-added", NOTES, "Notes", "ASSISTANT", "Add Note", null,
                """[{"kind":"CREATE","recordId":"second","type":"note","typeTitle":"Note","after":{"version":1,"createdAt":1780000500000,"data":{"text":"Milk"}}}]""",
                """[{"kind":"CREATE","typeTitle":"Note"}]""", 1_780_000_500_000, undoneAt = 1_780_000_600_000,
            ),
        )
    }
}
