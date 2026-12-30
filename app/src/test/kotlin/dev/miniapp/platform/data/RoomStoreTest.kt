package dev.miniapp.platform.data

import androidx.room3.executeSQL
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.miniapp.core.Actor
import dev.miniapp.core.AppFacts
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Arrival
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.CachedAnswer
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.Gateway
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Outcome
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordChange
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Repeat
import dev.miniapp.core.Sending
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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The gateway rules run as JVM tests on a simple store. These check that Room keeps the same promises. */
class RoomStoreTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val platform by lazy { TestDatabase(folder.root) }
    private val store by lazy { platform.store }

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
                part("b", "older", "request-1"),
                part("b", "undone", "request-2"),
                part("b", "touch", null),
                part("b", "same", "request-3"),
                part("a", "last", "request-3"),
                part("b", "newer", "request-4"),
                part("a", "newest, undone", "request-5"),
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
                tx.putGrant(grant(id, "weather"))
                tx.putFacts(id, AppFacts(opened = true))
                tx.putCached(cached(id, "k"))
                tx.putLogLine(line(id, "1"))
                tx.addRequestTime(id, "weather.forecast", 5)
                tx.putNotification(notification(id, "n"))
            }
        }
        store.transaction { it.setTiles(listOf(Tile("a", TileSize.WIDE), Tile("b", TileSize.SMALL))) }
    }

    private suspend fun rowsOf(appId: String): List<Int> = TABLES.map { table ->
        platform.database.useReaderConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM $table WHERE appId = '$appId'") {
                it.step()
                it.getInt(0)
            }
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
        val app = InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0)
        val item = record("a", "1").copy(data = arguments("note" to "Kept", "value" to 5), version = 3)
        val added = RecordChange(
            ChangeKind.CREATE,
            "1",
            item.type,
            "Note",
            after = Snapshot(item.version, item.createdAt, item.data),
        )
        // Version 1 did not know who provided the tool.
        val tool = UsedTool("Add", ToolProvider.APP.takeIf { version > 1 })
        val receipt = receipt("a", "a1").copy(actor = Actor.ASSISTANT, tool = tool, changes = listOf(added))
        val tiles = listOf(Tile("b", TileSize.WIDE), Tile("a", TileSize.SMALL))
        TestDatabase(folder.root, name).use { current ->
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
        BundledSQLiteDriver().open(File(folder.root, name).path).use { file ->
            for (table in NEW_IN_5 + "carried") file.execSQL("DROP TABLE $table")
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
        TestDatabase(folder.root, name).use { upgraded ->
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
            // Nobody was asked about anything yet, and an app from before counts as someone else's.
            assertEquals(emptyList<Grant>(), upgraded.store.read { it.grants("a") })
            assertEquals(AppFacts(), upgraded.store.read { it.facts("a") })
            upgraded.store.transaction { it.putGrant(grant("a", "weather")) }
            assertEquals(grant("a", "weather"), upgraded.store.read { it.grant("a", "weather") })
        }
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
            replaced.sizeBytes.toLong() + second.sizeBytes,
            store.read { it.receiptUsage("a") }.bytes,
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
        val pkg = platform.quickLog()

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
        val app = platform.gateway.install(platform.quickLog())
        platform.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        val outcome = platform.gateway.callTool(
            app.appId,
            "add_entry",
            arguments("note" to "Once", "value" to 1),
        ) as ToolOutcome.NeedsConfirmation
        List(8) { async(Dispatchers.Default) { platform.gateway.confirm(outcome.change.changeId) } }.awaitAll()
        assertEquals(1, store.read { it.recordUsage(app.appId) }.count)
        assertEquals(1, store.read { it.receiptUsage(app.appId) }.count)
    }

    // Blocks and notifications

    @Test
    fun everythingFromVersionFourIsKept() = runBlocking<Unit> {
        val name = "upgrade-test-4.db"
        val app = InstalledApp("a", "package.a", "a", "1", 1, "r1", "s", "{}", 0)
        val tiles = listOf(Tile("a", TileSize.WIDE))
        TestDatabase(folder.root, name).use { current ->
            current.store.transaction {
                it.putApp(app)
                it.putRecord(record("a", "1"))
                it.addReceipt(receipt("a", "a1").copy(requestId = "request-1"))
                it.setAccess("a", AssistantAccess(read = true, change = true))
                it.setTiles(tiles)
            }
        }
        // What version 4 made: the same file without the tables that came with blocks and notifications.
        BundledSQLiteDriver().open(File(folder.root, name).path).use { file ->
            for (table in NEW_IN_5 + "carried") file.execSQL("DROP TABLE $table")
            file.execSQL("UPDATE room_master_table SET identity_hash = '$VERSION_4'")
            file.execSQL("PRAGMA user_version = 4")
        }
        TestDatabase(folder.root, name).use { upgraded ->
            val store = upgraded.store
            assertEquals(app, store.read { it.app("a") })
            assertEquals(record("a", "1"), store.read { it.record("a", "1") })
            assertEquals(receipt("a", "a1").copy(requestId = "request-1"), store.read { it.receipt("a1") })
            // Nothing is asked again, because nothing changed its meaning.
            assertEquals(AssistantAccess(read = true, change = true), upgraded.gateway.assistantAccess("a"))
            assertEquals(tiles, store.read { it.tiles() })
            // Nobody was asked about a block, the app counts as someone else's, and no assistant carries anything.
            assertEquals(emptyList<Grant>(), store.read { it.grants("a") })
            assertEquals(AppFacts(), store.read { it.facts("a") })
            assertEquals(emptySet<String>(), store.read { it.carried() })
            assertEquals(emptyList<AppNotification>(), store.read { it.notifications(null) })
            // Every new table can be written.
            store.transaction { tx ->
                tx.putGrant(grant("a", "weather"))
                tx.putFacts("a", AppFacts(opened = true))
                tx.putCached(cached("a", "k"))
                tx.putLogLine(line("a", "1"))
                tx.addRequestTime("a", "weather.forecast", 5)
                tx.putNotification(notification("a", "n"))
                tx.setCarried(setOf("health.sleep"))
            }
            assertEquals(
                NEW_IN_5.map { 1 },
                NEW_IN_5.map { table ->
                    upgraded.database.useReaderConnection { connection ->
                        connection.usePrepared("SELECT COUNT(*) FROM $table WHERE appId = 'a'") {
                            it.step()
                            it.getInt(0)
                        }
                    }
                },
            )
        }
    }

    @Test
    fun aGrantIsKeptWholeAndReplacedByTheNextForTheSameBlock() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val health = Grant(
            "a", "health", GrantState.ALLOWED, operations = setOf("sleep", "steps"),
            asked = setOf(
                "sleep",
                "steps",
                "weight",
            ),
            choice = "precise", consent = 2, decidedAt = 7, kept = "since-2026-06-16",
            decided = mapOf(
                "sleep" to 7L,
                "steps" to 3L,
            ),
        )
        assertNull(store.read { it.grant("a", "health") })
        store.transaction {
            it.putGrant(health)
            it.putGrant(grant("a", "weather"))
            it.putGrant(grant("b", "health"))
        }
        assertEquals(health, store.read { it.grant("a", "health") })
        assertEquals(setOf(health, grant("a", "weather")), store.read { it.grants("a") }.toSet())
        val off =
            health.copy(
                state = GrantState.OFF,
                operations = emptySet(),
                choice = null,
                kept = null,
                decided = emptyMap(),
            )
        store.transaction { it.putGrant(off) }
        assertEquals(off, store.read { it.grant("a", "health") })
        assertEquals(2, store.read { it.grants("a") }.size)
        store.transaction { it.deleteGrant("a", "health") }
        assertNull(store.read { it.grant("a", "health") })
        assertEquals(listOf(grant("a", "weather")), store.read { it.grants("a") })
        assertEquals(grant("b", "health"), store.read { it.grant("b", "health") })
    }

    @Test
    fun aGrantWithAStateFromANewerVersionReadsAsOff() = runBlocking<Unit> {
        putApp("a")
        store.transaction { it.putGrant(grant("a", "weather")) }
        platform.database.useWriterConnection { it.executeSQL("UPDATE grants SET state = 'SOMETIMES'") }
        assertEquals(GrantState.OFF, store.read { it.grant("a", "weather") }!!.state)
    }

    @Test
    fun factsAreKeptWholeAndAnAppWithoutAnyCountsAsSomeoneElses() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        assertEquals(AppFacts(), store.read { it.facts("a") })
        assertEquals(Arrival.FILE, store.read { it.facts("a") }.arrival)
        val facts = AppFacts(
            Arrival.MADE_HERE, opened = true, privateKinds = setOf("health.sleep", "location"), sending = Sending.BOTH,
            sendingKinds = setOf("health.sleep"), sendingAddresses = setOf("https://api.example.org/v1/"),
            notificationsOn = false, shownDay = "2026-07-16", shownCount = 4, heldOutsideText = true,
        )
        store.transaction { it.putFacts("a", facts) }
        assertEquals(facts, store.read { it.facts("a") })
        // The mark for outside text is kept beside the private kinds and is none of them.
        store.transaction { it.putFacts("b", AppFacts(heldOutsideText = true)) }
        assertEquals(AppFacts(heldOutsideText = true), store.read { it.facts("b") })
        store.transaction { it.putFacts("b", AppFacts()) }
        assertEquals(AppFacts(), store.read { it.facts("b") })
        val apart = facts.copy(arrival = Arrival.PLAYGROUND, sending = Sending.APART, shownDay = null)
        store.transaction { it.putFacts("a", apart) }
        assertEquals(apart, store.read { it.facts("a") })
        // What a newer version wrote reads as the careful side.
        platform.database.useWriterConnection { it.executeSQL("UPDATE facts SET arrival = 'GIFT', sending = 'MAYBE'") }
        assertEquals(apart.copy(arrival = Arrival.FILE), store.read { it.facts("a") })
    }

    @Test
    fun aKeptAnswerIsReplacedByItsKeyAndOnlyTheNewestThirtyStay() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        assertNull(store.read { it.cached("a", "k0") })
        store.transaction { tx ->
            for (i in 0 until CachedAnswer.MAX_KEPT) tx.putCached(cached("a", "k$i"))
            tx.putCached(cached("b", "k0"))
        }
        assertEquals(cached("a", "k0"), store.read { it.cached("a", "k0") })
        // Kept again, the oldest is the newest: the next one pushes out another.
        val again = cached("a", "k0").copy(data = arguments("t" to 21), fetchedAt = 9)
        store.transaction { it.putCached(again) }
        assertEquals(again, store.read { it.cached("a", "k0") })
        store.transaction { it.putCached(cached("a", "new")) }
        assertEquals(again, store.read { it.cached("a", "k0") })
        assertNull(store.read { it.cached("a", "k1") })
        assertEquals(cached("a", "k2"), store.read { it.cached("a", "k2") })
        assertEquals(cached("a", "new"), store.read { it.cached("a", "new") })
        assertEquals(CachedAnswer.MAX_KEPT, count("cached", "a"))
        // Another app's answers don't count, and are not this app's to read.
        assertEquals(cached("b", "k0"), store.read { it.cached("b", "k0") })
        assertNull(store.read { it.cached("b", "new") })
    }

    @Test
    fun whatAnAppKeptFromOneBlockCanBeDeletedAlone() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        store.transaction { tx ->
            tx.putCached(cached("a", "w"))
            tx.putCached(cached("a", "h").copy(block = "health"))
            tx.putCached(cached("b", "w"))
            tx.deleteCached("a", "weather")
        }
        assertNull(store.read { it.cached("a", "w") })
        assertEquals("health", store.read { it.cached("a", "h") }!!.block)
        assertEquals(cached("b", "w"), store.read { it.cached("b", "w") })
    }

    @Test
    fun theLogKeepsTheNewestFiftyOfOwnAddressesAndFiftyOfTheRest() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val kept = LoggedRequest.MAX_KEPT
        store.transaction { tx ->
            for (i in 0 until kept + 5) tx.putLogLine(line("a", "block-$i").copy(at = i.toLong()))
            // Many requests to an own address push out none of the others.
            for (i in 0 until kept + 20) tx.putLogLine(line("a", "web-$i").copy(what = Grant.WEB, at = 1_000L + i))
            tx.putLogLine(line("b", "block-0"))
        }
        val log = store.read { it.requestLog("a") }
        assertEquals((kept + 19 downTo 20).map { "web-$it" }, log.filter { it.what == Grant.WEB }.map { it.id })
        assertEquals((kept + 4 downTo 5).map { "block-$it" }, log.filter { it.what != Grant.WEB }.map { it.id })
        // Newest first.
        assertEquals("web-${kept + 19}", log.first().id)
        assertEquals(listOf(line("b", "block-0")), store.read { it.requestLog("b") })
    }

    @Test
    fun aLineOfTheLogIsChangedInPlaceAndCanBeTakenBack() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val first = line("a", "1").copy(sent = """{"latitude":52.52}""", outcome = Outcome.SENT)
        store.transaction { tx ->
            tx.putLogLine(first)
            tx.putLogLine(line("a", "2").copy(at = 2))
            // The same id in another app is another line.
            tx.putLogLine(line("b", "1"))
        }
        // The answer came, and the same request was counted again later.
        val done = first.copy(outcome = Outcome.LIMITED, times = 3, lastAt = 8)
        store.transaction { it.putLogLine(done) }
        assertEquals(listOf(line("a", "2").copy(at = 2), done), store.read { it.requestLog("a") })
        assertEquals(listOf(line("b", "1")), store.read { it.requestLog("b") })
        store.transaction { it.deleteLogLine("a", "1") }
        assertEquals(listOf("2"), store.read { it.requestLog("a") }.map { it.id })
        assertEquals(1, store.read { it.requestLog("b") }.size)
        // A result that a newer version wrote claims the least.
        platform.database.useWriterConnection { it.executeSQL("UPDATE request_log SET outcome = 'HALF'") }
        assertEquals(Outcome.FAILED, store.read { it.requestLog("a") }.single().outcome)
    }

    @Test
    fun requestTimesAreCountedForOneAppAndOneKind() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        store.transaction { tx ->
            for (at in listOf(10L, 30L, 20L, 30L)) tx.addRequestTime("a", "weather.forecast", at)
            tx.addRequestTime("a", "web", 25)
            tx.addRequestTime("b", "weather.forecast", 25)
        }
        suspend fun times(since: Long) = store.read { it.requestTimes("a", "weather.forecast", since) }
        // Oldest first, and the same moment twice is two requests.
        assertEquals(listOf(10L, 20L, 30L, 30L), times(0))
        assertEquals(listOf(20L, 30L, 30L), times(20))
        assertEquals(emptyList<Long>(), times(31))
        // One is taken back, for a request that was not made after all.
        store.transaction { it.removeRequestTime("a", "weather.forecast", 30) }
        assertEquals(listOf(10L, 20L, 30L), times(0))
        store.transaction { it.removeRequestTime("a", "weather.forecast", 99) }
        assertEquals(listOf(10L, 20L, 30L), times(0))
        assertEquals(listOf(25L), store.read { it.requestTimes("a", "web", 0) })
        assertEquals(listOf(25L), store.read { it.requestTimes("b", "weather.forecast", 0) })
    }

    @Test
    fun timesThatNoLimitLooksAtAnyMoreAreDropped() = runBlocking<Unit> {
        putApp("a")
        val day = 24 * 60 * 60 * 1000L
        store.transaction { tx ->
            tx.addRequestTime("a", "weather.forecast", 0)
            tx.addRequestTime("a", "web", 0)
            tx.addRequestTime("a", "weather.forecast", day + 1)
        }
        // Everything of the last day is still there.
        assertEquals(listOf(0L, day + 1), store.read { it.requestTimes("a", "weather.forecast", 0) })
        store.transaction { it.addRequestTime("a", "weather.forecast", 3 * day) }
        assertEquals(listOf(day + 1, 3 * day), store.read { it.requestTimes("a", "weather.forecast", 0) })
        // Another kind is counted on its own, and is not looked at here.
        assertEquals(listOf(0L), store.read { it.requestTimes("a", "web", 0) })
    }

    @Test
    fun aNotificationIsReplacedByItsIdAndTheyComeInTheOrderTheyAreDue() = runBlocking<Unit> {
        putApp("a")
        putApp("b")
        val late = notification("a", "late").copy(nextAt = "2026-07-18T08:00", repeat = Repeat.WEEKLY)
        store.transaction { tx ->
            tx.putNotification(late)
            tx.putNotification(notification("a", "soon"))
            tx.putNotification(notification("b", "soon").copy(nextAt = "2026-07-17T09:00"))
        }
        assertEquals(listOf(notification("a", "soon"), late), store.read { it.notifications("a") })
        assertEquals(
            listOf("a" to "soon", "b" to "soon", "a" to "late"),
            store.read { it.notifications(null) }.map { it.appId to it.id },
        )
        val changed =
            late.copy(
                text = "Water the plants",
                at = "2026-07-16T07:00",
                nextAt = "2026-07-16T07:00",
                repeat = Repeat.DAILY,
            )
        store.transaction { it.putNotification(changed) }
        assertEquals(listOf(changed, notification("a", "soon")), store.read { it.notifications("a") })
        store.transaction { it.deleteNotification("a", "soon") }
        assertEquals(listOf(changed), store.read { it.notifications("a") })
        assertEquals(1, store.read { it.notifications("b") }.size)
        // A way of repeating that a newer version wrote is shown once and not again.
        platform.database.useWriterConnection { it.executeSQL("UPDATE notifications SET repeat = 'HOURLY'") }
        assertEquals(Repeat.NONE, store.read { it.notifications("a") }.single().repeat)
    }

    @Test
    fun whatAnAssistantCarriesIsOneSetThatOutlivesTheApps() = runBlocking<Unit> {
        assertEquals(emptySet<String>(), store.read { it.carried() })
        putApp("a")
        store.transaction { it.setCarried(setOf("health.sleep", "location")) }
        assertEquals(setOf("health.sleep", "location"), store.read { it.carried() })
        store.transaction { it.setCarried(setOf("health.steps")) }
        assertEquals(setOf("health.steps"), store.read { it.carried() })
        // The assistant still has it in mind when the app it read from is gone.
        store.transaction { it.deleteApp("a") }
        assertEquals(setOf("health.steps"), store.read { it.carried() })
        store.transaction { it.setCarried(emptySet()) }
        assertEquals(emptySet<String>(), store.read { it.carried() })
    }

    @Test
    fun aFailedTransactionKeepsNothingOfBlocksEither() = runBlocking<Unit> {
        putApp("a")
        try {
            store.transaction { tx ->
                tx.putGrant(grant("a", "weather"))
                tx.putFacts("a", AppFacts(opened = true))
                tx.putCached(cached("a", "k"))
                tx.putLogLine(line("a", "1"))
                tx.addRequestTime("a", "weather.forecast", 5)
                tx.putNotification(notification("a", "n"))
                tx.setCarried(setOf("health.sleep"))
                error("stop")
            }
            fail("Expected the error")
        } catch (_: IllegalStateException) {
            // Expected.
        }
        assertEquals(NEW_IN_5.map { 0 }, NEW_IN_5.map { count(it, "a") })
        assertEquals(emptySet<String>(), store.read { it.carried() })
    }

    private suspend fun count(table: String, appId: String): Int = platform.database.useReaderConnection { connection ->
        connection.usePrepared("SELECT COUNT(*) FROM $table WHERE appId = '$appId'") {
            it.step()
            it.getInt(0)
        }
    }

    private fun grant(appId: String, block: String) = Grant(
        appId,
        block,
        GrantState.ALLOWED,
        operations = setOf("forecast"),
        asked = setOf("forecast"),
        consent = 1,
        decidedAt = 3,
    )

    private fun cached(appId: String, key: String) =
        CachedAnswer(appId, "weather", key, arguments("t" to 20), fetchedAt = 4)

    private fun line(appId: String, id: String) =
        LoggedRequest(id, appId, at = 1, what = "weather.forecast", sent = null, outcome = Outcome.OK)

    private fun notification(appId: String, id: String) =
        AppNotification(appId, id, "Rain today", "2026-07-17T08:00", Repeat.NONE, "2026-07-17T08:00")

    private suspend fun putApp(id: String, versionCode: Int = 1) = store.transaction {
        it.putApp(InstalledApp(id, "package.$id", id, "1", versionCode, "r$versionCode", "s", "{}", 0))
    }

    private fun record(appId: String, id: String) =
        Record(appId, id, "note", 1, JsonObject(emptyMap()), createdAt = 0, updatedAt = 0)

    private fun receipt(appId: String, changeId: String) =
        Receipt(changeId, appId, appId, Actor.TOUCH, null, emptyList(), savedAt = 0)

    private companion object {
        /** The tables of version 5 that hold rows of an app. */
        val NEW_IN_5 = listOf("grants", "facts", "cached", "request_log", "request_times", "notifications")

        /** Every table. Each names the app that a row belongs to. */
        val TABLES = listOf("apps", "access", "tiles", "records", "receipts") + NEW_IN_5

        /** The same for 4.json. */
        const val VERSION_4 = "b5389ab1fd52b655987f70129e61f9c7"

        /** The identity hashes in schemas/dev.miniapp.platform.data.PlatformDatabase. */
        const val VERSION_1 = "85681206bab3f9a14e72573aaa20ded3"

        /** The same for 2.json. */
        const val VERSION_2 = "b7a69a1eaa31a6ca9cfa46b0435bdb37"
        const val VERSION_3 = "db7f7ac54d50d6946d2ad441d51fa9e1"
    }
}
