package dev.miniapp.platform

import androidx.room3.executeSQL
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordChange
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Snapshot
import dev.miniapp.core.Store
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.Transaction
import dev.miniapp.core.UndoneBy
import dev.miniapp.core.UsedTool
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** The gateway rules run as JVM tests on a simple store. These check that Room keeps the same promises. */
@RunWith(AndroidJUnit4::class)
class RoomStoreTest {
    private val platform = TestPlatform()
    private val store = platform.store

    @After
    fun close() = platform.close()

    @Test
    fun aFailedTransactionSavesNothing() = runBlocking<Unit> {
        putApp("a")
        try {
            store.transaction { tx ->
                tx.putRecord(record("a", "1"))
                error("stop")
            }
            fail("Expected the error")
        } catch (_: IllegalStateException) {
            // Expected.
        }
        assertNull(store.read { it.record("a", "1") })
    }

    @Test
    fun updatingAnAppKeepsItsRecords() = runBlocking<Unit> {
        putApp("a")
        store.transaction { it.putRecord(record("a", "1")) }
        putApp("a", versionCode = 2)
        assertEquals(1, store.read { it.recordUsage("a") }.count)
    }

    @Test
    fun usageAndPruningCoverOneAppOnly() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        store.transaction { tx ->
            tx.putRecord(record("a", "1"))
            tx.addReceipt(receipt("b", "b1"))
            tx.addReceipt(receipt("a", "a1"))
            tx.addReceipt(receipt("a", "a2"))
            tx.deleteOldestReceipt("a")
        }
        assertEquals(record("a", "1").sizeBytes.toLong(), store.read { it.recordUsage("a") }.bytes)
        assertEquals(0, store.read { it.recordUsage("b") }.count)
        assertEquals(listOf("a2", "b1"), store.read { it.receiptSummaries(null, 10) }.map { it.changeId })
        assertEquals(listOf("b1"), store.read { it.receiptSummaries("b", 10) }.map { it.changeId })
        assertEquals(receipt("a", "a2"), store.read { it.receipt("a2") })
    }

    @Test
    fun removingAnAppLeavesNothingOfItAndEverythingOfTheOthers() = runBlocking<Unit> {
        fillTwoApps()
        val before = rowsOf("b")
        assertEquals(TABLES.map { 1 }, rowsOf("a"))
        store.transaction { it.deleteApp("a") }
        assertEquals(TABLES.map { 0 }, rowsOf("a"))
        assertEquals(before, rowsOf("b"))
        assertEquals(TABLES.map { 1 }, before)
    }

    @Test
    fun aRemovalMarksOnlyOlderRequestsThatCouldBeUndone() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        fun part(app: String, id: String, request: String?) =
            receipt(app, id).copy(actor = Actor.ASSISTANT, requestId = request)
        store.transaction { tx ->
            for (one in listOf(
                part("b", "older", "request-1"), part("b", "undone", "request-2"), part("b", "touch", null),
                part("b", "same", "request-3"), part("a", "last", "request-3"),
                part("b", "newer", "request-4"), part("a", "newest, undone", "request-5"),
            )) tx.addReceipt(one)
            tx.markUndone("undone", 1, UndoneBy.ASSISTANT)
            tx.markUndone("newest, undone", 1)
            tx.deleteApp("a")
        }
        suspend fun marked() = listOf("older", "undone", "touch", "same", "newer")
            .filter { id -> store.read { it.receipt(id) }!!.beforeRemoved }
        assertEquals(listOf("older"), marked())
        assertEquals(1, store.read { it.undoneSince(UndoneBy.ASSISTANT, 1) })
        // The person can still undo it in the history.
        store.transaction { it.markUndone("older", 2) }
        assertEquals(emptyList<String>(), marked())
    }

    @Test
    fun aRemovalThatFailsRemovesNothing() = runBlocking<Unit> {
        fillTwoApps()
        try {
            store.transaction { tx ->
                tx.deleteApp("a")
                error("stop")
            }
            fail("Expected the error")
        } catch (e: IllegalStateException) {
            assertEquals("stop", e.message)
        }
        assertEquals(TABLES.map { 1 }, rowsOf("a"))
        assertEquals(TABLES.map { 1 }, rowsOf("b"))
    }

    /** One row in every table for each app. */
    private suspend fun fillTwoApps() {
        for (id in listOf("a", "b")) {
            putApp(id)
            store.transaction { tx ->
                tx.setAccess(id, AssistantAccess(read = true, change = true))
                tx.putRecord(record(id, "1"))
                tx.addReceipt(receipt(id, "${id}1"))
            }
        }
        store.transaction { it.setTiles(listOf(Tile("a", TileSize.WIDE), Tile("b", TileSize.SMALL))) }
    }

    private suspend fun rowsOf(appId: String): List<Int> = TABLES.map { table ->
        platform.database.useReaderConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM $table WHERE appId = '$appId'") { it.step(); it.getInt(0) }
        }
    }

    @Test
    fun receiptsRememberWhoProvidedTheTool() = runBlocking<Unit> {
        putApp("a")
        for (provider in listOf(ToolProvider.PLATFORM, ToolProvider.APP, null)) {
            val saved = receipt("a", "$provider").copy(actor = Actor.ASSISTANT, tool = UsedTool("Add", provider))
            store.transaction { it.addReceipt(saved) }
            assertEquals(saved, store.read { it.receipt("$provider") })
            assertEquals(saved.tool, store.read { it.receiptSummaries("a", 1) }.single().tool)
        }
    }

    @Test
    fun everythingFromVersionOneIsKept() = everythingIsKept(1, VERSION_1)

    @Test
    fun everythingFromVersionTwoIsKept() = everythingIsKept(2, VERSION_2)

    @Test
    fun everythingFromVersionThreeIsKept() = everythingIsKept(3, VERSION_3)

    private fun everythingIsKept(version: Int, identity: String) = runBlocking<Unit> {
        val name = "upgrade-test.db"
        platform.context.deleteDatabase(name)
        val app = InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0)
        val item = record("a", "1").copy(data = arguments("note" to "Kept", "value" to 5), version = 3)
        val added = RecordChange(
            ChangeKind.CREATE, "1", item.type, "Note", after = Snapshot(item.version, item.createdAt, item.data),
        )
        // Version 1 did not know who provided the tool.
        val tool = UsedTool("Add", ToolProvider.APP.takeIf { version > 1 })
        val receipt = receipt("a", "a1").copy(actor = Actor.ASSISTANT, tool = tool, changes = listOf(added))
        val tiles = listOf(Tile("b", TileSize.WIDE), Tile("a", TileSize.SMALL))
        TestPlatform(name).use { current ->
            current.store.transaction {
                it.putApp(app)
                for (id in listOf("b", "c")) it.putApp(app.copy(appId = id, packageId = "package.$id", name = id))
                it.putRecord(item)
                it.addReceipt(receipt)
                it.setAccess("a", AssistantAccess(read = true, change = true))
                it.setAccess("b", AssistantAccess(read = true, change = false))
                it.setTiles(tiles)
            }
        }
        // Turns the file back into what the old version made: the same tables without what came later.
        BundledSQLiteDriver().open(platform.context.getDatabasePath(name).path).use { file ->
            file.execSQL("ALTER TABLE access DROP COLUMN askAgain")
            file.execSQL("DROP INDEX index_receipts_requestId_savedAt")
            file.execSQL("ALTER TABLE receipts DROP COLUMN requestId")
            file.execSQL("ALTER TABLE receipts DROP COLUMN incomplete")
            file.execSQL("ALTER TABLE receipts DROP COLUMN undoneBy")
            if (version < 3) file.execSQL("DROP TABLE tiles")
            if (version < 2) file.execSQL("ALTER TABLE receipts DROP COLUMN toolProvider")
            file.execSQL("UPDATE room_master_table SET identity_hash = '$identity'")
            file.execSQL("PRAGMA user_version = $version")
        }
        TestPlatform(name).use { upgraded ->
            val gateway = upgraded.gateway
            assertEquals(app, upgraded.store.read { it.app("a") })
            assertEquals(item, upgraded.store.read { it.record("a", "1") })
            assertEquals(receipt, upgraded.store.read { it.receipt("a1") })
            assertEquals(listOf(receipt.summary), gateway.activity("a"))
            assertNull(upgraded.store.read { it.lastRequested() })
            // Before version 3 there was no board, so the apps are put on it by name.
            assertEquals(if (version < 3) emptyList() else tiles, upgraded.store.read { it.tiles() })
            val board = if (version < 3) listOf("a", "b", "c") else listOf("b", "a", "c")
            assertEquals(board, gateway.board().map { it.app.appId })
            assertEquals(TileSize.WIDE, gateway.board().first().size)

            // Changing meant "with approval" then, so it is asked again. Reading has not changed its meaning.
            assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess("a"))
            assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess("b"))
            assertEquals(AssistantAccess(), gateway.assistantAccess("c"))
            assertEquals("only where it was on", listOf("a"), gateway.changesTurnedOff().map { it.appId })
            gateway.updateAssistantAccess("a") { it.copy(read = false) }
            gateway.updateAssistantAccess("a") { it.copy(read = true) }
            assertEquals("reading decides nothing", listOf("a"), gateway.changesTurnedOff().map { it.appId })
            gateway.answerAboutChanges(listOf("a"), allow = true)
            assertEquals(AssistantAccess(read = true, change = true), gateway.assistantAccess("a"))
            assertEquals(emptyList<InstalledApp>(), gateway.changesTurnedOff())

            // The new tables can be written too.
            upgraded.store.transaction { it.setTiles(tiles.reversed()) }
            assertEquals(tiles.reversed(), upgraded.store.read { it.tiles() })
        }
        platform.context.deleteDatabase(name)
    }

    @Test
    fun requestsAreFoundCountedAndMarkedWhenAPartIsForgotten() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val parts = listOf(receipt("a", "a1"), receipt("b", "b1"))
            .map { it.copy(actor = Actor.ASSISTANT, requestId = "request-1", savedAt = 5) }
        store.transaction { tx ->
            for (part in parts) tx.addReceipt(part)
            tx.addReceipt(receipt("a", "touch"))
        }
        assertEquals(parts, store.read { it.receiptsOf("request-1") })
        assertEquals("b1", store.read { it.lastRequested() }?.changeId)
        assertEquals(2, store.read { it.requestedSince(5) }.count)
        assertEquals(0, store.read { it.requestedSince(6) }.count)
        assertEquals("request-1", store.read { it.receiptSummaries("a", 5) }.last().requestId)

        store.transaction { it.deleteOldestReceipt("a") }
        assertEquals(listOf(parts[1].copy(incomplete = true)), store.read { it.receiptsOf("request-1") })
        store.transaction { it.markUndone("b1", 9) }
        assertNull(store.read { it.lastRequested() })
        assertEquals("undone or not", 1, store.read { it.requestedSince(5) }.count)
        // One without a request marks nothing.
        store.transaction { it.deleteOldestReceipt("a") }
        assertEquals(1, store.read { it.receiptsOf("request-1") }.size)
    }

    @Test
    fun requestsAreCountedOnceHoweverManyPartsTheyHave() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        fun part(app: String, id: String, request: String) =
            receipt(app, id).copy(actor = Actor.ASSISTANT, requestId = request, savedAt = 5)
        val parts = listOf(part("a", "a1", "request-1"), part("b", "b1", "request-1"), part("a", "a2", "request-2"))
        store.transaction { tx ->
            for (one in parts) tx.addReceipt(one)
            tx.addReceipt(receipt("a", "touch"))
        }
        assertEquals(parts.flatMap { it.changes }.map { it.kind }, store.read { it.requestedKindsSince(5) })
        assertEquals(emptyList<ChangeKind>(), store.read { it.requestedKindsSince(6) })
        store.transaction { tx -> for (id in listOf("a1", "b1")) tx.markUndone(id, 9, UndoneBy.ASSISTANT) }
        assertEquals(1, store.read { it.undoneSince(UndoneBy.ASSISTANT, 9) })
        store.transaction { it.markUndone("a2", 9, UndoneBy.NOTICE) }
        store.transaction { it.markUndone("touch", 9) }
        assertEquals(1, store.read { it.undoneSince(UndoneBy.ASSISTANT, 9) })
        assertEquals(1, store.read { it.undoneSince(UndoneBy.NOTICE, 9) })
        assertEquals(0, store.read { it.undoneSince(UndoneBy.ASSISTANT, 10) })
    }

    @Test
    fun onlyTheContentsOfAReceiptAreReplaced() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val item = record("a", "1")
        fun added(version: Long) =
            listOf(RecordChange(ChangeKind.CREATE, "1", item.type, "Note", after = Snapshot(version, 0, item.data)))
        val first = receipt("a", "a1").copy(changes = added(1))
        val second = receipt("a", "a2").copy(changes = added(1), undoneAt = 1)
        store.transaction { tx ->
            for (receipt in listOf(first, second, receipt("b", "b1"))) tx.addReceipt(receipt)
            tx.putChanges(first.copy(changes = added(1_000_000)))
        }
        val replaced = first.copy(changes = added(1_000_000))
        assertEquals(listOf(replaced), store.read { it.receiptsNotUndone("a") })
        assertEquals(second, store.read { it.receipt("a2") })
        assertEquals(
            replaced.sizeBytes.toLong() + second.sizeBytes, store.read { it.receiptUsage("a") }.bytes,
        )
    }

    @Test
    fun anUnknownTileSizeBecomesSmall() = runBlocking<Unit> {
        putApp("a")
        store.transaction { it.setTiles(listOf(Tile("a", TileSize.WIDE))) }
        platform.database.useWriterConnection { it.executeSQL("UPDATE tiles SET size = 'HUGE'") }
        assertEquals(listOf(Tile("a", TileSize.SMALL)), store.read { it.tiles() })
    }

    @Test
    fun aTrialAndAFailedInstallLeaveTheBoardAlone() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val board = listOf(Tile("b", TileSize.SMALL), Tile("a", TileSize.WIDE))
        store.transaction { it.setTiles(board) }
        val pkg = platform.reader.read(platform.packageOf("quick-log").inputStream())

        platform.installer.check(pkg)
        assertEquals(board, store.read { it.tiles() })

        // Fails after the new board was written, so only undoing the transaction can bring the old one back.
        val failing = object : Store by store {
            override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = store.transaction { tx ->
                block(tx)
                assertEquals(3, tx.tiles().size)
                error("stop")
            }
        }
        try {
            Gateway(failing, FakeFiles(), { error("Nothing runs") }, FakeClock()).install(pkg)
            fail("Expected the error")
        } catch (e: IllegalStateException) {
            assertEquals("stop", e.message)
        }
        assertEquals(board, store.read { it.tiles() })

        val app = platform.installer.install(pkg).app
        assertEquals(board + Tile(app.appId, TileSize.SMALL), store.read { it.tiles() })
        platform.deleteFiles(app)
    }

    @Test
    fun tilesKeepTheirOrderAndSize() = runBlocking<Unit> {
        for (id in listOf("a", "b", "c")) putApp(id)
        val tiles = listOf(Tile("c", TileSize.SMALL), Tile("a", TileSize.WIDE), Tile("b", TileSize.SMALL))
        store.transaction { it.setTiles(tiles) }
        putApp("a", versionCode = 2)
        assertEquals(tiles, store.read { it.tiles() })
        store.transaction { it.setTiles(tiles.reversed()) }
        assertEquals(tiles.reversed(), store.read { it.tiles() })
    }

    @Test
    fun recordsPageByTimeAndId() = runBlocking<Unit> {
        putApp("a")
        val times = mapOf("1" to 5L, "2" to 5L, "3" to 5L, "4" to 9L, "5" to 1L)
        store.transaction { tx ->
            for ((id, time) in times) tx.putRecord(record("a", id).copy(createdAt = time))
        }
        val type = record("a", "1").type
        val seen = mutableListOf<String>()
        var after = RecordPosition.START
        while (true) {
            val page = store.read { it.records("a", type, 2, after) }
            seen += page.map { it.id }
            after = page.lastOrNull()?.let { RecordPosition(it.createdAt, it.id) } ?: break
        }
        assertEquals(listOf("4", "3", "2", "1", "5"), seen)
    }

    @Test
    fun theStampFollowsSavesAndUndoInOneApp() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val stamps = mutableListOf(store.read { it.recordStamp("a") })
        store.transaction { it.addReceipt(receipt("a", "a1")) }
        stamps += store.read { it.recordStamp("a") }
        store.transaction { it.markUndone("a1", 1) }
        stamps += store.read { it.recordStamp("a") }
        assertEquals(3, stamps.toSet().size)
        store.transaction { it.addReceipt(receipt("b", "b1")) }
        assertEquals(stamps.last(), store.read { it.recordStamp("a") })
    }

    @Test
    fun confirmingAtTheSameTimeSavesOnce() = runBlocking<Unit> {
        val app = platform.install("quick-log")
        platform.allow(app, read = true, change = true)
        val outcome = platform.gateway.callTool(
            app.appId, "add_entry", arguments("note" to "Once", "value" to 1),
        ) as ToolOutcome.NeedsConfirmation
        List(8) { async(Dispatchers.Default) { platform.gateway.confirm(outcome.change.changeId) } }.awaitAll()
        assertEquals(1, store.read { it.recordUsage(app.appId) }.count)
        assertEquals(1, store.read { it.receiptUsage(app.appId) }.count)
        platform.deleteFiles(app)
    }

    private suspend fun putApp(id: String, versionCode: Int = 1) = store.transaction {
        it.putApp(InstalledApp(id, "package.$id", id, "1", versionCode, "r$versionCode", "s", "{}", 0))
    }

    private fun record(appId: String, id: String) =
        Record(appId, id, "note", 1, JsonObject(emptyMap()), createdAt = 0, updatedAt = 0)

    private fun receipt(appId: String, changeId: String) =
        Receipt(changeId, appId, appId, Actor.TOUCH, null, emptyList(), savedAt = 0)

    private companion object {
        /** Every table. Each names the app that a row belongs to. */
        val TABLES = listOf("apps", "access", "tiles", "records", "receipts")

        /** The identity hashes in schemas/dev.miniapp.platform.data.PlatformDatabase. */
        const val VERSION_1 = "85681206bab3f9a14e72573aaa20ded3"

        /** The same for 2.json. */
        const val VERSION_2 = "b7a69a1eaa31a6ca9cfa46b0435bdb37"
        const val VERSION_3 = "db7f7ac54d50d6946d2ad441d51fa9e1"
    }
}
