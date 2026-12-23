package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorOutcome
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.IAssistantDoor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.ToolCall
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantDoorTest {
    private val signer = TestSigner()
    private val store = InMemoryStore()

    private class TestCaller(override var alive: Boolean = true) : Caller {
        val results = mutableListOf<DoorResult>()
        val decisions = mutableListOf<DoorDecision>()
        override fun result(result: DoorResult) { if (alive) results += result }
        override fun decision(decision: DoorDecision) { if (alive) decisions += decision }
        val outcome get() = decisions.single().outcome
    }

    /**
     * One start of the platform. Making a second one on the same store is a restart. Its time moves only in
     * [pass], because the test's own time jumps ahead whenever the gateway works on another thread.
     */
    private inner class Platform(private val screenOpens: Boolean = true) {
        private val time = TestScope()
        private val clock = object : Clock {
            override fun wallMillis() = time.currentTime
            override fun monotonicMillis() = time.currentTime
        }
        var toolCode: suspend (ToolCall) -> JsonObject = { JsonObject(emptyMap()) }
        var screens = 0
        val gateway = Gateway(store, FakeFiles(), { toolCode(it) }, clock)
        val door: AssistantDoor = AssistantDoor(gateway, clock, time, ::openScreen)

        private fun openScreen() {
            screens++
            if (screenOpens) door.shown(door.waiting.value!!.changeId)
        }

        suspend fun install(
            name: String, read: Boolean = false, change: Boolean = false, unique: Boolean = false,
        ): InstalledApp {
            val id = name.lowercase().filter { it.isLetter() }
            val pkg = TestPackage(MANIFEST.replace("\$id", id).replace("\$name", name)
                .replace("\$unique", if (unique) """"unique": ["text"],""" else "")).build(signer)
            val app = gateway.install(PackageReader(listOf(signer.publicKey)).read(pkg.inputStream()))
            gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))
            return app
        }

        suspend fun add(app: InstalledApp, text: String, caller: TestCaller = TestCaller()): TestCaller {
            door.call(app.appId, "add-note", """{"text":"$text"}""", caller)
            time.runCurrent()
            return caller
        }

        suspend fun find(app: InstalledApp): String {
            val caller = TestCaller()
            door.call(app.appId, "find-note", "{}", caller)
            return caller.results.single().result.toString()
        }

        suspend fun answerFor(appId: String, tool: String): DoorResult {
            val caller = TestCaller()
            door.call(appId, tool, inputFor(tool), caller)
            return caller.results.single()
        }

        suspend fun toolNames(app: InstalledApp) =
            door.tools(app.appId).tools.map { it.jsonObject.getValue("name").jsonPrimitive.content }

        fun pass(millis: Long) = time.advanceTimeBy(millis)

        val changeId get() = door.waiting.value!!.changeId
    }

    // What it can see

    @Test
    fun `lists only allowed apps and counts the others`() = runTest {
        val platform = Platform()
        val notes = platform.install("Notes", read = true)
        platform.install("Therapy")
        val apps = platform.door.apps()
        assertEquals(listOf(DoorApp(notes.appId, "Notes", canRead = true, canChange = false)), apps.apps)
        assertEquals(1, apps.others)
        assertFalse("Therapy" in Door.json.encodeToString(apps))
    }

    @Test
    fun `offers only the tools that access allows`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes")
        val all = listOf("find-note", "add-note", "change-note", "delete-note", "read", "clear")
        val expected = mapOf(
            AssistantAccess() to emptyList(),
            AssistantAccess(read = true) to listOf("find-note", "read"),
            AssistantAccess(change = true) to listOf("add-note", "clear"),
            AssistantAccess(read = true, change = true) to all,
        )
        for ((access, names) in expected) {
            platform.gateway.setAssistantAccess(app.appId, access)
            assertEquals(names, platform.toolNames(app))
            // The list and the gateway have to agree, whichever of them is changed later.
            for (name in all - names.toSet()) {
                val caller = TestCaller()
                platform.door.call(app.appId, name, inputFor(name), caller)
                val answer = caller.results.single()
                assertEquals(name, DoorStatus.REFUSED, answer.status)
                if (access == AssistantAccess()) assertEquals(platform.answerFor("unknown", name), answer)
                else assertTrue(name, "in Access" in answer.message!!)
            }
        }
        assertEquals(emptyList<String>(), platform.door.tools("unknown").tools)
    }

    @Test
    fun `an app that is off can't be told from one that never existed`() = runTest {
        val platform = Platform()
        val app = platform.install("Therapy", read = true, change = true)
        platform.gateway.setAssistantAccess(app.appId, AssistantAccess())
        for (tool in listOf("find-note", "add-note", "read", "clear", "no-such-tool")) {
            val answer = platform.answerFor(app.appId, tool)
            assertEquals(tool, platform.answerFor("unknown", tool), answer)
            assertFalse("Therapy" in Door.json.encodeToString(answer))
        }
        assertEquals(platform.door.tools("unknown"), platform.door.tools(app.appId))
        assertEquals(0, platform.screens)
    }

    @Test
    fun `turning everything off while a tool runs hides the app too`() = runTest {
        val platform = Platform()
        val app = platform.install("Therapy", read = true)
        platform.toolCode = {
            platform.gateway.setAssistantAccess(app.appId, AssistantAccess())
            JsonObject(emptyMap())
        }
        assertEquals(platform.answerFor("unknown", "read"), platform.answerFor(app.appId, "read"))
    }

    private fun inputFor(tool: String) = when (tool) {
        "add-note" -> """{"text":"x"}"""
        "change-note", "delete-note" -> """{"_id":"x","_version":1}"""
        else -> "{}"
    }

    // Confirming

    @Test
    fun `the assistant's side offers no way to decide a change`() {
        val methods = IAssistantDoor::class.java.declaredMethods.map { it.name }.toSet()
        assertEquals(setOf("version", "listApps", "listTools", "callTool", "outcome"), methods)
    }

    @Test
    fun `calling every tool with the ticket never saves a waiting change`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val ticket = platform.add(app, "tea").results.single().ticket!!
        for (tool in platform.toolNames(app) + listOf("confirm", "approve", "undo")) {
            for (input in listOf("""{"changeId":"$ticket"}""", """{"_id":"$ticket","_version":1}""", "{}")) {
                platform.door.call(app.appId, tool, input, TestCaller())
            }
        }
        platform.door.outcome(ticket)
        assertEquals(emptyList<Any>(), platform.gateway.activity())
        assertNotNull(platform.door.waiting.value)
    }

    @Test
    fun `a change is saved only after the tap, and the assistant hears it`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val caller = platform.add(app, "tea")
        assertEquals(DoorStatus.WAITING, caller.results.single().status)
        assertEquals(1, platform.screens)
        assertFalse("tea" in platform.find(app))
        assertEquals(emptyList<Any>(), caller.decisions)

        assertNull(platform.door.approve(platform.changeId))
        assertEquals(DoorOutcome.APPROVED, caller.outcome)
        assertTrue("tea" in platform.find(app))
        platform.pass(120_000)
        assertEquals("told once", 1, caller.decisions.size)
    }

    @Test
    fun `what waits is described to the person and not to the assistant`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", change = true)
        val caller = platform.add(app, "tea")
        assertNull(caller.results.single().result)
        assertFalse("tea" in Door.json.encodeToString(caller.results.single()))
        assertEquals("tea", platform.door.waiting.value!!.preview.single().fields.single().after!!.text)
    }

    @Test
    fun `leaving the screen declines`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val caller = platform.add(app, "tea")
        val id = platform.changeId
        platform.door.leave(id)
        assertEquals(DoorOutcome.DECLINED, caller.outcome)
        assertNotNull("too late", platform.door.approve(id))
        assertFalse("tea" in platform.find(app))
    }

    @Test
    fun `an unanswered change expires`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val caller = platform.add(app, "tea")
        val id = platform.changeId
        platform.pass(Gateway.CONFIRM_WITHIN_MILLIS + 1)
        assertEquals(DoorOutcome.EXPIRED, caller.outcome)
        assertNotNull(platform.door.approve(id))
        assertFalse("tea" in platform.find(app))
    }

    @Test
    fun `a screen that Android never opened declines soon`() = runTest {
        val platform = Platform(screenOpens = false)
        val caller = platform.add(platform.install("Notes", change = true), "tea")
        platform.pass(AssistantDoor.SHOW_WITHIN_MILLIS + 1)
        assertEquals(DoorOutcome.NOT_SHOWN, caller.outcome)
        assertNull(platform.door.waiting.value)
    }

    @Test
    fun `one change at a time, and the next one works after a decision`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        platform.add(app, "tea")
        val second = platform.add(app, "milk")
        assertEquals("CHANGE_WAITING", second.results.single().code)
        assertEquals(1, platform.screens)
        assertTrue("reading still works", "structuredContent" in platform.find(app))
        platform.door.leave(platform.changeId)
        assertEquals(DoorStatus.WAITING, platform.add(app, "milk").results.single().status)
    }

    @Test
    fun `a refused or empty change does not block the next one`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val refused = TestCaller()
        platform.door.call(app.appId, "add-note", """{"wrong":1}""", refused)
        assertEquals(DoorStatus.REFUSED, refused.results.single().status)
        assertNull("the reason's code stays here", refused.results.single().code)
        platform.door.call(app.appId, "clear", "{}", TestCaller())
        platform.toolCode = { error("broken") }
        val failed = TestCaller()
        platform.door.call(app.appId, "clear", "{}", failed)
        assertEquals("FAILED", failed.results.single().code)
        assertEquals(DoorStatus.WAITING, platform.add(app, "tea").results.single().status)
    }

    // Access

    @Test
    fun `turning access off blocks a change that is on the screen`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val caller = platform.add(app, "tea")
        platform.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        platform.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        assertNotNull(platform.door.approve(platform.changeId))
        assertFalse("tea" in platform.find(app))

        // The person is told why. The assistant can't tell it from a no.
        val declined = platform.add(app, "milk")
        platform.door.leave(platform.changeId)
        assertEquals(DoorOutcome.DECLINED, declined.outcome)
        assertEquals(declined.decisions, caller.decisions)
    }

    @Test
    fun `only the person learns that an item exists when the assistant may not read`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", change = true, unique = true)
        platform.add(app, "tea")
        assertNull(platform.door.approve(platform.changeId))

        val taken = platform.add(app, "tea")
        assertNotNull("the person sees it", platform.door.waiting.value!!.conflict)
        platform.door.leave(platform.changeId)
        val tapped = platform.add(app, "tea")
        assertNotNull("the person is told why", platform.door.approve(platform.changeId))
        val declined = platform.add(app, "milk")
        platform.door.leave(platform.changeId)

        fun heard(caller: TestCaller) = caller.results.map { it.copy(ticket = null) } to caller.decisions
        assertEquals(DoorOutcome.DECLINED, declined.outcome)
        assertEquals(heard(declined), heard(taken))
        assertEquals(heard(declined), heard(tapped))
    }

    @Test
    fun `with read access the assistant hears which item exists, in the words meant for it`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true, unique = true)
        platform.add(app, "tea")
        assertNull(platform.door.approve(platform.changeId))
        val answer = platform.add(app, "tea").results.single()
        assertEquals(DoorStatus.REFUSED, answer.status)
        assertTrue(answer.message, "Offer to change that one" in answer.message!!)
        assertNull(answer.code)
        assertNull(platform.door.waiting.value)
    }

    // When either app stops

    @Test
    fun `the person can still decide after the assistant has stopped`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val caller = platform.add(app, "tea")
        val ticket = caller.results.single().ticket!!
        caller.alive = false
        assertNull(platform.door.approve(platform.changeId))
        assertTrue("tea" in platform.find(app))
        assertEquals(DoorOutcome.APPROVED, platform.door.outcome(ticket).outcome)
    }

    @Test
    fun `a change is dropped when the assistant stopped before anyone saw it`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        platform.add(app, "tea", TestCaller(alive = false))
        assertEquals(0, platform.screens)
        assertNull(platform.door.waiting.value)
        assertEquals(DoorStatus.WAITING, platform.add(app, "milk").results.single().status)
    }

    @Test
    fun `after a restart of the platform, an undecided change was not saved`() = runTest {
        val before = Platform()
        val app = before.install("Notes", read = true, change = true)
        val ticket = before.add(app, "tea").results.single().ticket!!
        assertEquals(DoorOutcome.WAITING, before.door.outcome(ticket).outcome)
        val after = Platform()
        assertEquals(DoorOutcome.NOT_SAVED, after.door.outcome(ticket).outcome)
        assertNotNull(after.door.approve(ticket))
        assertFalse("tea" in after.find(app))
    }

    @Test
    fun `after a restart of the platform, a saved change is known as saved`() = runTest {
        val before = Platform()
        val app = before.install("Notes", read = true, change = true)
        val ticket = before.add(app, "tea").results.single().ticket!!
        before.door.approve(ticket)
        assertEquals(DoorOutcome.APPROVED, Platform().door.outcome(ticket).outcome)
    }

    @Test
    fun `asking about someone's own save by touch reveals nothing`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        ScreenBridge(platform.gateway.openScreen(app.appId)).onMessage(
            """{"jsonrpc":"2.0","id":1,"method":"records/create","params":{"type":"note","data":{"text":"typed"}}}""",
        )
        val touch = platform.gateway.activity().single().changeId
        assertEquals(DoorOutcome.NOT_SAVED, platform.door.outcome(touch).outcome)
    }

    // Input

    @Test
    fun `refuses input that is unreadable, too deep or too long`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true, change = true)
        val deep = """{"text":""" + "[".repeat(5_000) + "]".repeat(5_000) + "}"
        val long = """{"text":"${"x".repeat(Door.MAX_TEXT)}"}"""
        for (input in listOf("", "[]", "{", deep, long)) {
            val caller = TestCaller()
            platform.door.call(app.appId, "add-note", input, caller)
            assertEquals("INVALID_INPUT", caller.results.single().code)
        }
        // Brackets inside a text are not depth.
        assertEquals(DoorStatus.WAITING, platform.add(app, "[".repeat(60)).results.single().status)
    }

    @Test
    fun `an answer that does not fit through the door is refused`() = runTest {
        val platform = Platform()
        val app = platform.install("Notes", read = true)
        platform.toolCode = { JsonObject(mapOf("x" to JsonPrimitive("x".repeat(Door.MAX_TEXT)))) }
        val caller = TestCaller()
        platform.door.call(app.appId, "read", "{}", caller)
        assertEquals("RESULT_TOO_LONG", caller.results.single().code)
    }

    private companion object {
        const val MANIFEST = """
{"formatVersion": 1, "id": "dev.miniapp.${'$'}id", "name": "${'$'}name", "version": "1.0", "versionCode": 1,
 "access": [{"capability":"records","reason":"Save your notes."}],
 "dataTypes": [{"name": "note", "title": "Note", ${'$'}unique "schema": {
   "type": "object", "properties": {"text": {"type": "string", "maxLength": 100}},
   "required": ["text"], "additionalProperties": false}}],
 "tools": [
   {"name":"read","description":"Reads.","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}},
   {"name":"clear","description":"Clears.","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":true}}]}
"""
    }
}
