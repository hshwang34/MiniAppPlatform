package dev.miniapp.platform.ui

import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    @Test
    fun anAppWhoseDescriptionCantBeReadStillHasItsAccessScreen() = runTest {
        val store = InMemoryStore()
        val app = InstalledApp("a", "test.a", "Old", "1", 1, "r1", "s", "{}", 0)
        store.transaction { it.putApp(app) }
        val gateway = Gateway(store, FakeFiles(), { error("Not used") }, FakeClock())
        // From here the person can remove it, and turn the assistant's access off.
        assertEquals(AppAccess(app, manifest = null, AssistantAccess()), gateway.accessOf("a"))
    }

    private fun manifest(basic: String, tools: String = "") = Manifest.parse(
        """{"formatVersion":1,"id":"test.a","name":"Days","version":"1","versionCode":1,"access":[{"capability":"records","reason":"r"}],
            "dataTypes":[{"name":"day","title":"Day","basicTools":[$basic],"schema":{"type":"object","properties":{"text":{"type":"string"}},"additionalProperties":false}}],
            "tools":[$tools]}""",
    )

    private val ownAction =
        """{"name":"mark","title":"Mark today","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":false}}"""
    private val all = """"find","add","change","delete""""

    /** As the gateway decides: an add needs no reading, the platform's change and delete do, an app's own action doesn't. */
    @Test
    fun changesWithoutReadingAreSaidAsWhatTheyAre() {
        val changeOnly = AssistantAccess(change = true)
        assertEquals("Without reading, it can only add items, with Undo in Activity.", changesLine(changeOnly, manifest(all), "Days"))
        assertEquals(
            "Without reading, it can only add items and use Days's own actions, with Undo in Activity.",
            changesLine(changeOnly, manifest(all, ownAction), "Days"),
        )
        assertEquals(
            "Without reading, it can only use Days's own actions, with Undo in Activity.",
            changesLine(changeOnly, manifest(""""find","change"""", ownAction), "Days"),
        )
        assertEquals("Without reading, it can't change anything.", changesLine(changeOnly, manifest(""""find","delete""""), "Days"))
        assertEquals("Days has nothing the assistant can change.", changesLine(changeOnly, null, "Days"))
    }

    /** Before the switch is on, the same facts are told as what it would allow. */
    @Test
    fun whileOffTheSwitchSaysWhatItWouldAllow() {
        assertEquals("Without reading, it could only add items, with Undo in Activity.", changesLine(AssistantAccess(), manifest(all), "Days"))
        assertEquals("Without reading, it couldn't change anything.", changesLine(AssistantAccess(), manifest(""""find","delete""""), "Days"))
        assertEquals(
            "It would save at once, deletions too, and you could undo in Activity.",
            changesLine(AssistantAccess(read = true), manifest(all), "Days"),
        )
    }

    @Test
    fun withReadingTheSwitchSaysAllOfIt() {
        val both = AssistantAccess(read = true, change = true)
        assertEquals("It saves at once, deletions too, and you can undo in Activity.", changesLine(both, manifest(all), "Days"))
        assertEquals("Days has nothing the assistant can change.", changesLine(both, null, "Days"))
    }

    /** The sentence and the tools the assistant is really offered can't drift apart. */
    @Test
    fun theSentenceMatchesWhatTheGatewayAllows() = runTest {
        val store = InMemoryStore()
        val text = """{"formatVersion":1,"id":"test.a","name":"Days","version":"1","versionCode":1,"access":[{"capability":"records","reason":"r"}],
            "dataTypes":[{"name":"day","title":"Day","schema":{"type":"object","properties":{"text":{"type":"string"}},"additionalProperties":false}}],"tools":[]}"""
        val app = InstalledApp("a", "test.a", "Days", "1", 1, "r1", "s", text, 0)
        store.transaction { it.putApp(app) }
        val gateway = Gateway(store, FakeFiles(), { error("Not used") }, FakeClock())
        gateway.setAssistantAccess("a", AssistantAccess(change = true))
        val tools = Manifest.parse(text).offeredTools.associate { it.title to it.name }
        fun args(json: String) = Json.parseToJsonElement(json).jsonObject
        assertTrue("an add is taken", gateway.callTool("a", tools.getValue("Add Day"), args("""{"text":"x"}""")) is ToolOutcome.NeedsConfirmation)
        for (title in listOf("Find Day", "Change Day", "Delete Day")) {
            val refused = runCatching { gateway.callTool("a", tools.getValue(title), args("{}")) }.exceptionOrNull()
            assertEquals(title, RefusalCode.ASSISTANT_READ_OFF, (refused as? Refusal)?.code)
        }
    }
}
