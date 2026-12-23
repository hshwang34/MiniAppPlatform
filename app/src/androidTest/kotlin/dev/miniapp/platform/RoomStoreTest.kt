package dev.miniapp.platform

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Store
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.Transaction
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
    fun receiptsFromVersionOneStillLoad() = runBlocking<Unit> {
        val name = "upgrade-test.db"
        platform.context.deleteDatabase(name)
        val old = receipt("a", "a1").copy(actor = Actor.ASSISTANT, tool = UsedTool("Add entry", null))
        TestPlatform(name).use { current ->
            current.store.transaction {
                it.putApp(InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0))
                it.addReceipt(old)
            }
        }
        // Turns the file back into what version 1 made: the same tables without the new column, and no board.
        BundledSQLiteDriver().open(platform.context.getDatabasePath(name).path).use { file ->
            file.execSQL("DROP TABLE tiles")
            file.execSQL("ALTER TABLE receipts DROP COLUMN toolProvider")
            file.execSQL("UPDATE room_master_table SET identity_hash = '$VERSION_1'")
            file.execSQL("PRAGMA user_version = 1")
        }
        TestPlatform(name).use { upgraded ->
            assertEquals(old, upgraded.store.read { it.receipt("a1") })
            assertEquals(listOf(old.summary), upgraded.gateway.activity("a"))
            assertEquals(listOf("a"), upgraded.gateway.board().map { it.app.appId })
        }
        platform.context.deleteDatabase(name)
    }

    @Test
    fun everythingFromVersionTwoIsKeptAndPutOnTheBoard() = runBlocking<Unit> {
        val name = "upgrade-test.db"
        platform.context.deleteDatabase(name)
        val app = InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0)
        val item = record("a", "1").copy(data = arguments("note" to "Kept", "value" to 5), version = 3)
        val receipt = receipt("a", "a1").copy(actor = Actor.ASSISTANT, tool = UsedTool("Add", ToolProvider.APP))
        val access = AssistantAccess(read = true, change = false)
        TestPlatform(name).use { current ->
            current.store.transaction {
                it.putApp(app)
                it.putApp(app.copy(appId = "b", packageId = "package.b", name = "b"))
                it.putRecord(item)
                it.addReceipt(receipt)
                it.setAccess("a", access)
            }
        }
        // Turns the file back into what version 2 made: the same tables, but no board.
        BundledSQLiteDriver().open(platform.context.getDatabasePath(name).path).use { file ->
            file.execSQL("DROP TABLE tiles")
            file.execSQL("UPDATE room_master_table SET identity_hash = '$VERSION_2'")
            file.execSQL("PRAGMA user_version = 2")
        }
        TestPlatform(name).use { upgraded ->
            assertEquals(app, upgraded.store.read { it.app("a") })
            assertEquals(item, upgraded.store.read { it.record("a", "1") })
            assertEquals(receipt, upgraded.store.read { it.receipt("a1") })
            assertEquals(access, upgraded.gateway.assistantAccess("a"))
            assertEquals(AssistantAccess(), upgraded.gateway.assistantAccess("b"))
            val board = upgraded.gateway.board()
            assertEquals(listOf("a" to TileSize.WIDE, "b" to TileSize.SMALL), board.map { it.app.appId to it.size })
            assertEquals(listOf(1, 0), board.map { it.savedItems })
            // The new table can be written too.
            upgraded.store.transaction { it.setTiles(listOf(Tile("b", TileSize.WIDE), Tile("a", TileSize.SMALL))) }
            assertEquals(listOf("b", "a"), upgraded.gateway.board().map { it.app.appId })
        }
        platform.context.deleteDatabase(name)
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
        /** The identity hash in schemas/dev.miniapp.platform.data.PlatformDatabase/1.json. */
        const val VERSION_1 = "85681206bab3f9a14e72573aaa20ded3"

        /** The same for 2.json. */
        const val VERSION_2 = "b7a69a1eaa31a6ca9cfa46b0435bdb37"
    }
}
