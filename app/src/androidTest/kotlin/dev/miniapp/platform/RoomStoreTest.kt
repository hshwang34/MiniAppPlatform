package dev.miniapp.platform

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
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
    fun receiptsFromVersionOneStillLoad() = receiptsStillLoad(1, VERSION_1, UsedTool("Add entry", null))

    @Test
    fun receiptsFromVersionTwoStillLoad() =
        receiptsStillLoad(2, VERSION_2, UsedTool("Add entry", ToolProvider.PLATFORM))

    private fun receiptsStillLoad(version: Int, identity: String, tool: UsedTool) = runBlocking<Unit> {
        val name = "upgrade-test.db"
        platform.context.deleteDatabase(name)
        val old = receipt("a", "a1").copy(actor = Actor.ASSISTANT, tool = tool)
        TestPlatform(name).use { current ->
            current.store.transaction {
                it.putApp(InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0))
                it.addReceipt(old)
            }
            current.gateway.setAssistantAccess("a", AssistantAccess(read = true, change = true))
        }
        // Turns the file back into what the old version made: the same tables without the new columns.
        BundledSQLiteDriver().open(platform.context.getDatabasePath(name).path).use { file ->
            file.execSQL("DROP INDEX index_receipts_requestId_savedAt")
            file.execSQL("ALTER TABLE receipts DROP COLUMN requestId")
            file.execSQL("ALTER TABLE receipts DROP COLUMN incomplete")
            if (version < 2) file.execSQL("ALTER TABLE receipts DROP COLUMN toolProvider")
            file.execSQL("UPDATE room_master_table SET identity_hash = '$identity'")
            file.execSQL("PRAGMA user_version = $version")
        }
        TestPlatform(name).use { upgraded ->
            assertEquals(old, upgraded.store.read { it.receipt("a1") })
            assertEquals(listOf(old.summary), upgraded.gateway.activity("a"))
            assertNull(upgraded.store.read { it.lastRequested() })
            // It meant "with approval" then. Reading has not changed its meaning.
            assertEquals(AssistantAccess(read = true, change = false), upgraded.gateway.assistantAccess("a"))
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
        /** The identity hashes in schemas/dev.miniapp.platform.data.PlatformDatabase. */
        const val VERSION_1 = "85681206bab3f9a14e72573aaa20ded3"
        const val VERSION_2 = "b7a69a1eaa31a6ca9cfa46b0435bdb37"
    }
}
