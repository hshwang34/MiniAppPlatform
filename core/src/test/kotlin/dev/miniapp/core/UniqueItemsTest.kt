package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A data type can say that no two items may share a value, such as one mood for each day. */
class UniqueItemsTest {
    private val signer = TestSigner()
    private var day = ""
    private var toolCode: suspend (ToolCall) -> JsonObject = { JsonObject(emptyMap()) }
    private val store = InMemoryStore()
    private val gateway = Gateway(store, FakeFiles(), { toolCode(it) }, FakeClock())

    @Test
    fun `the rule must name required text fields`() {
        fun accepted(unique: String, change: (String) -> String = { it }) =
            runCatching { Manifest.parse(change(moods(unique = unique))) }
                .onFailure { assertEquals(RefusalCode.PACKAGE_BAD_MANIFEST, (it as Refusal).code) }.isSuccess
        assertTrue(accepted("""["day"]"""))
        assertTrue(accepted("""["day","meal"]"""))
        assertFalse("not described", accepted("""["date"]"""))
        assertFalse("not required", accepted("""["note"]"""))
        assertFalse("a number", accepted("""["score"]"""))
        assertFalse("nothing", accepted("[]"))
        assertFalse("twice", accepted("""["day","day"]"""))
        assertFalse(
            "one moment can be written in several ways",
            accepted("""["day"]""") { it.replace("\"date\"", "\"date-time\"") },
        )
    }

    @Test
    fun `the app's own screen can't save a second item`() = runTest {
        val app = install()
        val first = save(app, "2026-01-01")
        val refusal = assertRefused(RefusalCode.ITEM_EXISTS) { save(app, "2026-01-01") }
        assertEquals("Another Mood already has the same Day. Nothing was saved.", refusal.message)
        val second = save(app, "2026-01-02")
        assertRefused(RefusalCode.ITEM_EXISTS) { edit(app, second, 1, "2026-01-01") }
        edit(app, first, 1, "2026-01-01", score = 5)
        edit(app, first, 2, "2026-01-03")
        edit(app, second, 1, "2026-01-01")
        assertEquals(listOf("2026-01-01", "2026-01-03"), days(app))
        assertEquals("A refused save leaves no trace", 5, gateway.activity().size)
    }

    @Test
    fun `several fields count together`() = runTest {
        val app = install(unique = """["day","meal"]""")
        save(app, "2026-01-01", meal = "lunch")
        save(app, "2026-01-01", meal = "dinner")
        val refusal = assertRefused(RefusalCode.ITEM_EXISTS) { save(app, "2026-01-01", meal = "lunch") }
        assertTrue(refusal.message, "the same Day and meal" in refusal.message)
    }

    @Test
    fun `each app and each type counts alone`() = runTest {
        save(install(), "2026-01-01")
        save(install(id = "dev.miniapp.other", name = "Other"), "2026-01-01")
    }

    @Test
    fun `a full app is searched to the end`() = runTest {
        val app = install()
        save(app, "first")
        repeat(1_100) { save(app, "day $it") }
        assertRefused(RefusalCode.ITEM_EXISTS) { save(app, "first") }
    }

    @Test
    fun `an assistant that may read is told which item exists`() = runTest {
        val app = install()
        allow(app, read = true)
        val id = save(app, "2026-01-01")
        val add = assertRefused(RefusalCode.ITEM_EXISTS) { add(app, "2026-01-01") }
        assertTrue(add.forAssistant, id in add.forAssistant && "version 1" in add.forAssistant)
        assertFalse("People don't need the ID", id in add.message)

        val other = save(app, "2026-01-02")
        val change = assertRefused(RefusalCode.ITEM_EXISTS) {
            gateway.callTool(app.appId, "change-mood", mood("2026-01-01", "_id" to other, "_version" to 1))
        }
        assertTrue(id in change.forAssistant)
    }

    @Test
    fun `without read access the assistant can't tell whether a value is taken`() = runTest {
        val app = install()
        allow(app, read = false)
        val id = save(app, "2026-01-01")
        val appSaw = mutableListOf<String>()
        toolCode = { call ->
            val made = call.session.writer!!.create("mood", mood(day))
            appSaw += "${made.kind} ${made.type} ${made.after!!.version} ${made.before}"
            JsonObject(mapOf("text" to JsonPrimitive("Anything the app may say")))
        }
        for (tool in listOf("add-mood", "add")) {
            val (taken, free) = listOf("2026-01-01", "2026-01-02").map {
                day = it
                val input = if (tool == "add") JsonObject(emptyMap()) else mood(it)
                gateway.callTool(app.appId, tool, input) as ToolOutcome.NeedsConfirmation
            }
            assertEquals(free.forAssistant, taken.forAssistant)
            assertEquals(free.change.changeId.length, taken.change.changeId.length)
            assertEquals(free.change.expiresAt, taken.change.expiresAt)

            // Only the person is told, on the approval.
            assertNull(free.change.conflict)
            assertEquals("Another Mood already has the same Day.", taken.change.conflict)
            assertTrue(listOf("already", id).none { it in taken.forAssistant.toString() })

            val refusal = assertRefused(RefusalCode.ITEM_EXISTS) { gateway.confirm(taken.change.changeId) }
            assertEquals(Refusal.NOT_SAVED, refusal.forAssistant)
            gateway.cancel(taken.change.changeId)
        }
        assertEquals("The app's own code can't tell either", 1, appSaw.toSet().size)
        assertEquals(1, gateway.activity().size)
    }

    @Test
    fun `without read access, changing an item to a taken value looks the same too`() = runTest {
        val app = install()
        allow(app, read = false)
        save(app, "2026-01-01")
        val id = save(app, "2026-01-02")
        toolCode = {
            it.session.writer!!.update(id, 1, mood(day))
            JsonObject(emptyMap())
        }
        val (taken, free) = listOf("2026-01-01", "2026-01-03").map {
            day = it
            gateway.callTool(app.appId, "add", JsonObject(emptyMap())) as ToolOutcome.NeedsConfirmation
        }
        assertEquals(free.forAssistant, taken.forAssistant)
        assertNull(free.change.conflict)
        assertTrue("already" in taken.change.conflict!!)
    }

    @Test
    fun `an app's own tool that gives up passes on which item exists`() = runTest {
        val app = install()
        allow(app, read = true)
        val id = save(app, "2026-01-01")
        toolCode = {
            runCatching { it.session.writer!!.create("mood", mood("2026-01-01")) }
            JsonObject(mapOf("isError" to JsonPrimitive(true)))
        }
        val refusal = assertRefused(RefusalCode.ITEM_EXISTS) {
            gateway.callTool(app.appId, "add", JsonObject(emptyMap()))
        }
        assertTrue(id in refusal.forAssistant)
    }

    @Test
    fun `turning read access off while a tool runs hides which item exists`() = runTest {
        val app = install()
        save(app, "2026-01-01")
        for (onAgain in listOf(false, true)) {
            allow(app, read = true)
            toolCode = {
                val told = runCatching { it.session.writer!!.create("mood", mood("2026-01-01")) }.exceptionOrNull()
                assertEquals(RefusalCode.ITEM_EXISTS, (told as Refusal).code)
                allow(app, read = false)
                if (onAgain) allow(app, read = true)
                JsonObject(mapOf("isError" to JsonPrimitive(true)))
            }
            val refusal = assertRefused(RefusalCode.TOOL_FAILED) {
                gateway.callTool(app.appId, "add", JsonObject(emptyMap()))
            }
            assertTrue(refusal.forAssistant, "already" !in refusal.forAssistant)
        }
    }

    @Test
    fun `one tool call is checked as a whole`() = runTest {
        val app = install()
        allow(app, read = true)
        val old = save(app, "2026-01-01")
        toolCode = {
            val writer = it.session.writer!!
            writer.create("mood", mood("2026-01-05"))
            assertRefused(RefusalCode.ITEM_EXISTS) { writer.create("mood", mood("2026-01-05")) }
            writer.delete(old, 1)
            writer.create("mood", mood("2026-01-01"))
            JsonObject(emptyMap())
        }
        val change =
            (gateway.callTool(app.appId, "add", JsonObject(emptyMap())) as ToolOutcome.NeedsConfirmation).change
        assertEquals(3, change.changes.size)
        gateway.confirm(change.changeId)
        assertEquals(listOf("2026-01-01", "2026-01-05"), days(app))
        gateway.undo(change.changeId)
        assertEquals(listOf("2026-01-01"), days(app))
    }

    @Test
    fun `an item saved while a change was waiting still counts`() = runTest {
        val app = install()
        allow(app, read = false)
        val waiting = (add(app, "2026-01-01") as ToolOutcome.NeedsConfirmation).change
        assertNull(waiting.conflict)
        val id = save(app, "2026-01-01")
        val refusal = assertRefused(RefusalCode.ITEM_EXISTS) { gateway.confirm(waiting.changeId) }
        assertTrue("The person is told why", "already" in refusal.message)
        assertEquals(Refusal.NOT_SAVED, refusal.forAssistant)
        assertEquals(listOf("2026-01-01"), days(app))
        assertEquals(1, gateway.activity().size)

        // The person can make room and approve after all.
        gateway.openScreen(app.appId).writer!!.delete(id, 1)
        gateway.confirm(waiting.changeId)
        assertEquals(listOf("2026-01-01"), days(app))
    }

    @Test
    fun `undo can't bring back a second item`() = runTest {
        val app = install()
        val first = save(app, "2026-01-01")
        gateway.openScreen(app.appId).writer!!.delete(first, 1)
        val deletion = gateway.activity().first().changeId
        val second = save(app, "2026-01-01")
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(deletion) }
        assertTrue(refusal.message, "Another Mood already has the same Day" in refusal.message)
        assertEquals(1, days(app).size)
        assertNull(gateway.activity().first { it.changeId == deletion }.undoneAt)

        gateway.openScreen(app.appId).writer!!.delete(second, 1)
        gateway.undo(deletion)
        assertEquals(listOf("2026-01-01"), days(app))
    }

    @Test
    fun `undo keeps to the rule when the description can't be read any more, and says why`() = runTest {
        val app = install()
        val first = save(app, "2026-01-01")
        gateway.openScreen(app.appId).writer!!.delete(first, 1)
        val deletion = gateway.activity().first().changeId
        save(app, "2026-01-01")
        val stricter = app.manifestText.replace("\"tools\":", "\"notAllowedAnyMore\": 1, \"tools\":")
        store.transaction { it.putApp(app.copy(manifestText = stricter)) }
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(deletion) }
        assertEquals("This can't be undone. Another Mood already has the same Day.", refusal.message)
        // Taking back the second one makes room.
        gateway.undo(gateway.activity().first().changeId)
        gateway.undo(deletion)
        assertEquals(1, store.read { it.recordUsage(app.appId) }.count)
    }

    @Test
    fun `an update that adds the rule keeps older doubles, which can still be edited or removed`() = runTest {
        val app = install(unique = null)
        val one = save(app, "2026-01-01")
        val two = save(app, "2026-01-01")
        allow(app, read = true)
        install(versionCode = 2)
        assertEquals("The rule is something new to agree to", AssistantAccess(), gateway.assistantAccess(app.appId))
        assertEquals(2, days(app).size)
        assertRefused(RefusalCode.ITEM_EXISTS) { save(app, "2026-01-01") }
        edit(app, one, 1, "2026-01-01", score = 3)
        gateway.undo(gateway.activity().first().changeId)
        edit(app, two, 1, "2026-01-02")
        assertRefused(RefusalCode.ITEM_EXISTS) { edit(app, two, 2, "2026-01-01") }
    }

    @Test
    fun `the assistant hears about the rule before it adds anything`() {
        val add = Manifest.parse(moods()).tool("add-mood")!!
        assertEquals("Adds one Mood. No two may have the same day.", add.description)
        assertEquals("Adds one Mood.", Manifest.parse(moods(unique = null)).tool("add-mood")!!.description)
    }

    private fun moods(
        id: String = "dev.miniapp.moods",
        name: String = "Moods",
        versionCode: Int = 1,
        unique: String? = """["day"]""",
    ): String {
        val rule = unique?.let { "\"unique\": $it," }.orEmpty()
        val type = """{"name": "mood", "title": "Mood", $rule "schema": {
            "type": "object", "required": ["day", "meal"], "additionalProperties": false, "properties": {
              "day": {"type": "string", "title": "Day"${if (unique == null || "day" in unique) FORMAT else ""}},
              "meal": {"type": "string"}, "note": {"type": "string"}, "score": {"type": "integer"}}}}"""
        val text = manifestText(id, name, versionCode, tools = "[${toolText("add", readOnly = false)}]")
        return JsonObject(
            json.parseToJsonElement(text) as JsonObject + ("dataTypes" to json.parseToJsonElement("[$type]")),
        ).toString()
    }

    private suspend fun install(
        id: String = "dev.miniapp.moods",
        name: String = "Moods",
        versionCode: Int = 1,
        unique: String? = """["day"]""",
    ): InstalledApp {
        // The days in these tests are plain text, so that thousands are easy to make.
        val bytes = TestPackage(moods(id, name, versionCode, unique).replace(PLAIN_FORMAT, "")).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
    }

    private suspend fun allow(app: InstalledApp, read: Boolean) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = read, change = true))

    private suspend fun save(app: InstalledApp, day: String, meal: String = "any") =
        gateway.openScreen(app.appId).writer!!.create("mood", mood(day, meal = meal)).recordId

    private suspend fun edit(app: InstalledApp, id: String, version: Long, day: String, score: Int = 1) =
        gateway.openScreen(app.appId).writer!!.update(id, version, mood(day, "score" to score))

    private suspend fun add(app: InstalledApp, day: String) = gateway.callTool(app.appId, "add-mood", mood(day))

    private suspend fun days(app: InstalledApp) = gateway.openScreen(app.appId).reader.list("mood", 100).records
        .map { it.data.getValue("day").jsonPrimitive.content }.sorted()

    private fun mood(day: String, vararg more: Pair<String, Any>, meal: String = "any") = JsonObject(
        mapOf("day" to JsonPrimitive(day), "meal" to JsonPrimitive(meal)) + more.associate { (name, value) ->
            name to if (value is Number) JsonPrimitive(value) else JsonPrimitive(value.toString())
        },
    )

    private suspend fun assertRefused(code: RefusalCode, block: suspend () -> Unit): Refusal {
        try {
            block()
        } catch (e: Refusal) {
            assertEquals(e.message, code, e.code)
            return e
        }
        throw AssertionError("Expected $code")
    }

    private companion object {
        const val FORMAT = """, "format": "date""""
        const val PLAIN_FORMAT = ""","format":"date""""
    }
}
