package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an assistant may do with apps that read private data or have an address of their own. */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantRightsTest {
    private val empty = JsonObject(emptyMap())
    private val kinds = setOf("health.steps", "health.sleep")

    private fun text(value: String) = JsonObject(mapOf("text" to JsonPrimitive(value)))

    private suspend fun Phone.propose(app: InstalledApp, value: String): PendingChange {
        toolCode = { it.session.writer!!.create("note", text(value)); empty }
        return (gateway.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change
    }

    private suspend fun Phone.allowAssistant(app: InstalledApp) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))

    private suspend fun Phone.notes(app: InstalledApp) = gateway.openScreen(app.appId).reader.list("note", 100).records

    // An own address

    @Test
    fun `no assistant changes an app that has an address of its own`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        phone.allowAssistant(app)
        var ran = false
        phone.toolCode = { ran = true; it.session.writer!!.create("note", text("copied")); empty }
        val refusal = assertRefusal(RefusalCode.ASSISTANT_CHANGE_OFF) { phone.gateway.callTool(app.appId, "add", text("copied")) }
        assertTrue("address" in refusal.message.orEmpty())
        // The app's code did not even run.
        assertFalse(ran)
        assertTrue(phone.notes(app).isEmpty())
        // Reading is as before, and the person's own changes too.
        phone.toolCode = { empty }
        assertTrue(phone.gateway.callTool(app.appId, "read", empty) is ToolOutcome.Completed)
        phone.gateway.openScreen(app.appId).writer!!.create("note", text("by hand"))
        assertEquals(1, phone.notes(app).size)
    }

    @Test
    fun `it makes no difference whether the person allowed the address`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        phone.allowAssistant(app)
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = false)
        assertRefusal(RefusalCode.ASSISTANT_CHANGE_OFF) { phone.gateway.callTool(app.appId, "add", text("copied")) }
    }

    @Test
    fun `a change that waits is not saved once the app has an address of its own`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        phone.allowAssistant(app)
        val change = phone.propose(app, "copied")
        // The same revision with another description can't happen by installing. The save checks all the same.
        val withAddress = manifestText(access = "[$RECORDS,$WEB]", formatVersion = 2)
        phone.store.transaction { it.putApp(app.copy(manifestText = withAddress)) }
        assertRefusal(RefusalCode.ASSISTANT_CHANGE_OFF) { phone.gateway.confirm(change.changeId) }
        assertTrue(phone.notes(app).isEmpty())
    }

    // What an assistant read

    @Test
    fun `an app the assistant changes after it read private data is marked too`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        val other = phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")
        for (app in listOf(diary, notes, other)) phone.allowAssistant(app)
        phone.allow(diary, "health")

        // Before it read anything private, a change marks nothing.
        phone.gateway.confirm(phone.propose(other, "plain").changeId)
        assertTrue(phone.facts(other).privateKinds.isEmpty())

        phone.toolCode = { empty }
        phone.gateway.callTool(diary.appId, "read", empty)
        phone.gateway.confirm(phone.propose(notes, "8421 steps").changeId)
        assertEquals(kinds, phone.facts(notes).privateKinds)
        assertTrue(phone.gateway.hiddenFromOutsideAssistant(notes.appId))

        // Reading the marked copy carries it on, also after the first app is gone.
        phone.gateway.assistantConversationEnded()
        phone.gateway.remove(diary.appId)
        phone.toolCode = { empty }
        phone.gateway.callTool(notes.appId, "read", empty)
        phone.gateway.confirm(phone.propose(other, "8421 steps").changeId)
        assertEquals(kinds, phone.facts(other).privateKinds)
    }

    @Test
    fun `a change that was proposed while the assistant held private data marks the app, whenever it is saved`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        for (app in listOf(diary, notes)) phone.allowAssistant(app)
        phone.allow(diary, "health")
        phone.toolCode = { empty }
        phone.gateway.callTool(diary.appId, "read", empty)
        val change = phone.propose(notes, "8421 steps")
        phone.gateway.assistantConversationEnded()
        phone.gateway.confirm(change.changeId)
        assertEquals(kinds, phone.facts(notes).privateKinds)
    }

    @Test
    fun `the end of the conversation ends what the assistant carries`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        for (app in listOf(diary, notes)) phone.allowAssistant(app)
        phone.allow(diary, "health")
        phone.toolCode = { empty }
        phone.gateway.callTool(diary.appId, "read", empty)
        phone.gateway.assistantConversationEnded()
        phone.gateway.confirm(phone.propose(notes, "plain").changeId)
        assertTrue(phone.facts(notes).privateKinds.isEmpty())
    }

    @Test
    fun `an app the assistant may not read gives it nothing to carry`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        phone.allowAssistant(notes)
        phone.allow(diary, "health")
        assertRefusal(RefusalCode.ASSISTANT_READ_OFF) { phone.gateway.callTool(diary.appId, "read", empty) }
        phone.gateway.confirm(phone.propose(notes, "plain").changeId)
        assertTrue(phone.facts(notes).privateKinds.isEmpty())
    }

    @Test
    fun `what the assistant carries outlives a restart of the process`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        val other = phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")
        for (app in listOf(diary, notes, other)) phone.allowAssistant(app)
        phone.allow(diary, "health")
        phone.toolCode = { empty }
        phone.gateway.callTool(diary.appId, "read", empty)

        // The conversation goes on in a new process.
        val after = phone.restarted()
        suspend fun add(app: InstalledApp, value: String) {
            phone.toolCode = { it.session.writer!!.create("note", text(value)); empty }
            after.confirm((after.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change.changeId)
        }
        add(notes, "8421 steps")
        assertEquals(kinds, phone.facts(notes).privateKinds)
        // Only the end of the conversation ends it, in whichever process.
        after.assistantConversationEnded()
        assertTrue(phone.store.read { it.carried() }.isEmpty())
        add(other, "plain")
        assertTrue(phone.facts(other).privateKinds.isEmpty())
    }

    @Test
    fun `a mark that the app got while the tool ran is carried too`() = runTest {
        val phone = Phone(backgroundScope)
        val diary = phone.install(RECORDS, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        for (app in listOf(diary, notes)) phone.allowAssistant(app)
        // While the tool reads, the app gets private data from somewhere else.
        phone.toolCode = {
            phone.store.transaction { tx -> tx.putFacts(diary.appId, tx.facts(diary.appId).copy(privateKinds = kinds)) }
            empty
        }
        phone.gateway.callTool(diary.appId, "read", empty)
        assertEquals(kinds, phone.store.read { it.carried() })
        phone.gateway.confirm(phone.propose(notes, "8421 steps").changeId)
        assertEquals(kinds, phone.facts(notes).privateKinds)
    }

    // Undo

    @Test
    fun `no assistant undoes a change in an app that has an address of its own by now`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        phone.allowAssistant(app)
        val receipt = phone.gateway.confirm(phone.propose(app, "copied").changeId, "request-1")
        // What was saved is then deleted by the assistant, and an update gives the app an address.
        val withAddress = manifestText(access = "[$RECORDS,$WEB]", formatVersion = 2)
        phone.store.transaction { it.putApp(app.copy(manifestText = withAddress)) }
        val attempts = listOf<suspend () -> Any>(
            { phone.gateway.undoLastRequest() }, { phone.gateway.undoLastRequest(only = "request-1") },
        )
        for (attempt in attempts) {
            val refusal = assertRefusal(RefusalCode.UNDO_NOT_POSSIBLE) { attempt() }
            assertTrue("Activity" in refusal.message.orEmpty())
        }
        assertEquals(1, phone.notes(app).size)
        // The person still can, where the change is shown.
        phone.gateway.undo(receipt.changeId)
        assertTrue(phone.notes(app).isEmpty())
    }

    @Test
    fun `the person's own tap on the platform's notice still undoes there`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        phone.allowAssistant(app)
        phone.gateway.confirm(phone.propose(app, "copied").changeId, "request-1")
        val withAddress = manifestText(access = "[$RECORDS,$WEB]", formatVersion = 2)
        phone.store.transaction { it.putApp(app.copy(manifestText = withAddress)) }
        assertEquals(1, phone.notes(app).size)
        // The assistant can't, and the person can.
        assertRefusal(RefusalCode.UNDO_NOT_POSSIBLE) { phone.gateway.undoLastRequest() }
        assertEquals(listOf("Notes"), phone.gateway.undoRequest("request-1").map { it.appName })
        assertTrue(phone.notes(app).isEmpty())
    }

    // The older assistant, whose answers leave the phone

    @Test
    fun `the outside assistant sees no app that holds or may hold private data`() = runTest {
        val phone = Phone(backgroundScope)
        val weather = phone.install(RECORDS, WEATHER, id = "dev.miniapp.weather", name = "Weather")
        val diary = phone.install(RECORDS, HEALTH, id = "dev.miniapp.diary", name = "Diary")
        val notes = phone.install(RECORDS)
        assertFalse(phone.gateway.hiddenFromOutsideAssistant(weather.appId))
        assertFalse(phone.gateway.hiddenFromOutsideAssistant(notes.appId))
        // Declaring is enough: nobody was asked yet, and it could hold some from the next moment on.
        assertTrue(phone.gateway.hiddenFromOutsideAssistant(diary.appId))
        phone.store.transaction { it.putFacts(notes.appId, it.facts(notes.appId).copy(privateKinds = kinds)) }
        assertTrue(phone.gateway.hiddenFromOutsideAssistant(notes.appId))
        assertTrue(phone.gateway.hiddenFromOutsideAssistant("made-up"))
        phone.store.transaction { it.putApp(weather.copy(manifestText = "{}")) }
        assertTrue(phone.gateway.hiddenFromOutsideAssistant(weather.appId))
    }
}
