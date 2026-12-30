package dev.miniapp.platform.assistant

import dev.miniapp.assistant.DoorNotice
import dev.miniapp.assistant.PhoneAnswers
import dev.miniapp.assistant.PhoneDoor
import dev.miniapp.assistant.PhoneEvent
import dev.miniapp.assistant.PhoneStep
import dev.miniapp.assistant.UndoAnswer
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.harness.Call
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.Prompt
import dev.miniapp.harness.Ran
import dev.miniapp.harness.Situation
import dev.miniapp.harness.search.Embedder
import dev.miniapp.harness.search.InMemoryVectors
import dev.miniapp.harness.search.Kind
import dev.miniapp.phonemodel.ModelState
import dev.miniapp.phonemodel.NoModel
import dev.miniapp.phonemodel.PhoneModel
import dev.miniapp.phonemodel.SearchModel
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** From a typed request to what is saved, with the real gateway and harness. Only the model's raw text is made up. */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneAssistantTest {
    private val signer = TestSigner()
    private val store = InMemoryStore()
    private val clock = FakeClock()

    private class FakeModel : PhoneModel {
        var state = ModelState.READY
        var startFails = false
        var replies = ArrayDeque<suspend (Prompt) -> String>()
        val prompts = mutableListOf<Prompt>()
        override var isLoaded = false
        override fun state() = state
        override suspend fun load() {
            if (state != ModelState.READY) throw NoModel(state)
            check(!startFails)
            isLoaded = true
        }
        override suspend fun generate(prompt: Prompt): String {
            prompts += prompt
            return replies.removeFirst()(prompt)
        }
    }

    /** Without a file until [embedder] is set. */
    private class FakeSearchModel : SearchModel {
        var embedder: Embedder? = null
        var prepared = 0
        override var loaded: Embedder? = null
        override suspend fun prepare() {
            prepared++
            loaded = embedder
        }
    }

    private class FakeEmbedder : Embedder {
        val texts = CopyOnWriteArrayList<Pair<Kind, String>>()
        override val name = "made up"
        override suspend fun embed(texts: List<String>, kind: Kind): List<FloatArray> {
            this.texts += texts.map { kind to it }
            return texts.map { text -> FloatArray(1024) { i -> (text.hashCode() shr (i % 31) and 1) + 0.5f } }
        }
    }

    private inner class Phone(test: TestScope) {
        val model = FakeModel()
        val vectors = InMemoryVectors()
        val searchModel = FakeSearchModel()
        var locked = false
        val notices = mutableListOf<Pair<String, String>>()
        val undone = mutableListOf<String>()
        val gateway = Gateway(store, FakeFiles(), { throw AssertionError("The app's code ran") }, clock)
        val scope =
            CoroutineScope(
                test.backgroundScope.coroutineContext + SupervisorJob() + StandardTestDispatcher(test.testScheduler),
            )
        val assistant = PhoneAssistant(
            gateway, model, scope, { locked },
            notice = { request, all -> notices += request to all.joinToString(". ") { it.inWords() } },
            undone = { all -> undone += all.joinToString(". ") { it.inWords() } },
            clock = clock, now = { ZonedDateTime.parse("2026-12-16T20:45:00Z[UTC]") },
            search = { tools -> PhoneSearch(tools, vectors, gateway, searchModel, scope) },
        )

        val door =
            PanelDoor(
                gateway,
                assistant,
                scope,
                { locked },
                undone = { all -> undone += all.joinToString(". ") { it.inWords() } },
            )

        suspend fun install(read: Boolean = true, change: Boolean = true, name: String = "Notes"): InstalledApp {
            val manifest = MANIFEST.replace("\$id", name.lowercase()).replace("\$name", name).replace("\$unique", "")
            val app =
                gateway.install(
                    PackageReader(listOf(signer.publicKey)).read(TestPackage(manifest).build(signer).inputStream()),
                )
            gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))
            return app
        }

        suspend fun saved(app: InstalledApp) = store.read {
            it.records(app.appId, "note", 100, RecordPosition.START)
        }.map { it.data.getValue("text").jsonPrimitive.content }

        /** The model answers with these, one for each time it is asked. */
        fun willSay(vararg texts: String) = texts.forEach { text -> model.replies += { text } }

        /** Without any doubt it is asked for once. */
        fun willAdd(text: String) = willSay(add(text))

        private var asks = 0
        private val all = mutableListOf<List<PhoneEvent>>()
        fun ask(words: String): List<PhoneEvent> = mutableListOf<PhoneEvent>().also { events ->
            all += events
            assistant.ask("ask-${asks++}", words) { events += it }
        }

        fun allAnswered() = all.all { it.lastOrNull()?.isLast == true }
    }

    private fun add(text: String) =
        "<tool_call>\n<function=notes__add-note>\n<parameter=text>\n$text\n</parameter>\n</function>\n</tool_call>"
    private val find = "<tool_call><function=notes__find-note></function></tool_call>"
    private val undo = "<tool_call><function=assistant__undo_last></function></tool_call>"

    /** Reading saved items uses other threads, so the test's own clock alone doesn't tell when all is done. */
    private fun TestScope.waitUntil(condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        runCurrent()
        while (!condition()) {
            check(System.nanoTime() < end) { "It took too long." }
            Thread.sleep(1)
            runCurrent()
        }
    }

    private fun phoneTest(test: suspend TestScope.(Phone) -> Unit) = runTest { test(Phone(this)) }

    @Test fun `a request is saved at once, with a notice, and the answer follows`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals(listOf("tea"), phone.saved(notes))
        val request = phone.gateway.activity().single().requestId!!
        assertEquals(listOf(request to "Added Note “tea” to Notes"), phone.notices)
        assertEquals(PhoneStep.LOADING, events[1].step)
        val changed = events.single { it.step == PhoneStep.CHANGED }
        assertEquals(DoorNotice("Added Note “tea”", "to Notes", deletes = false, undoes = request), changed.notice)
        assertEquals(PhoneEvent(PhoneStep.ANSWERED, "Added Note “tea” to Notes.", changed = true), events.last())
    }

    @Test fun `the model gets the words of the measurements`() = phoneTest { phone ->
        phone.install()
        phone.willSay("Hello.")
        phone.ask("Hi")
        waitUntil(phone::allAnswered)
        val system = phone.model.prompts.single().system
        // From phone-agent/eval/large/days.py.
        assertTrue(
            system,
            system.endsWith("\nToday is Wednesday, 16 December 2026, and it is 20:45. The time zone is UTC."),
        )
    }

    @Test fun `what was looked up stays here, and only the answer goes out`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("the secret garden")
        phone.ask("Add a note: the secret garden")
        waitUntil(phone::allAnswered)
        phone.willSay(find, "You have one note.")
        val events = phone.ask("How many notes do I have?")
        waitUntil(phone::allAnswered)
        assertTrue("the model has it", "secret" in phone.model.prompts.last().toString())
        assertEquals(PhoneEvent(PhoneStep.ANSWERED, "You have one note."), events.last())
        assertTrue(events.dropLast(1).all { it == PhoneEvent(it.step) })
        assertFalse("secret" in events.joinToString { "$it" })
        assertEquals(1, phone.saved(notes).size)
    }

    @Test fun `without read access the panel hears that something was saved, but not what`() = phoneTest { phone ->
        phone.install(read = false)
        phone.willAdd("tea")
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals("Added Note", events.single { it.notice != null }.notice!!.title)
        assertFalse("tea" in events.joinToString())
        assertTrue("the person sees it", "tea" in phone.notices.single().second)
    }

    @Test fun `it takes back what it saved, and tells both`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        phone.ask("Add a note: tea")
        phone.willSay(undo)
        val events = phone.ask("Undo that")
        waitUntil(phone::allAnswered)
        assertEquals(emptyList<String>(), phone.saved(notes))
        assertEquals(listOf("Added Note “tea” to Notes"), phone.undone)
        assertEquals(1, phone.notices.size)
        assertNull(events.single { it.notice != null }.notice!!.undoes)
        assertTrue(events.last().changed)
    }

    /** The harness doesn't repeat an undo either, so the limit is tried without it. */
    @Test fun `one request undoes once`() = runTest {
        var undone = 0
        val limited = UndoesOnce { _, _, _ ->
            undone++
            Ran.Done(JsonObject(emptyMap()))
        }
        val call = Call(GatewayTools.UNDO.name, JsonObject(emptyMap()))
        val situation = Situation("Undo that", emptyList(), emptyList(), emptyList())
        assertTrue(limited.run("one", call, situation) is Ran.Done)
        assertTrue(limited.run("one", call, situation) is Ran.Refused)
        assertEquals(1, undone)
        assertTrue(limited.run("two", call, situation) is Ran.Done)
        assertTrue(
            "other tools have no such limit",
            limited.run("two", Call("notes/add-note", call.values), situation) is Ran.Done,
        )
    }

    @Test fun `Undo in the notice works, and the assistant's memory follows`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        val undo = backgroundScope.async { phone.door.undoShown(events.firstNotNullOf { it.notice }.undoes!!) }
        waitUntil { undo.isCompleted }
        assertEquals(emptyList<String>(), phone.saved(notes))
        phone.willSay("You're welcome.")
        phone.ask("Thanks")
        waitUntil(phone::allAnswered)
        val prompt = phone.model.prompts.last().messages.toString()
        assertTrue(prompt, "That was taken back." in prompt)
        assertFalse(prompt, "_version" in prompt)
    }

    @Test fun `nothing is changed on a locked phone`() = phoneTest { phone ->
        val notes = phone.install()
        phone.locked = true
        phone.willSay(add("tea"), add("tea"), "The phone is locked.")
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals(emptyList<String>(), phone.saved(notes))
        assertEquals(emptyList<Any>(), phone.notices)
        assertFalse(events.last().changed)
    }

    @Test fun `an app that is off is not known to the model`() = phoneTest { phone ->
        val notes = phone.install(read = false, change = false)
        phone.willSay("I can't do that.")
        phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertFalse("notes__" in phone.model.prompts.single().tools.toString())
        assertEquals(emptyList<String>(), phone.saved(notes))
    }

    @Test fun `turning access off while the model thinks stops the change`() = phoneTest { phone ->
        val notes = phone.install()
        phone.model.replies += {
            phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = true))
            add("tea")
        }
        phone.willSay("I may not do that.", "I may not do that.")
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals(emptyList<String>(), phone.saved(notes))
        assertFalse(events.last().changed)
    }

    @Test fun `what it read from an app is neither told nor kept once read access is off`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("the secret garden")
        phone.ask("Add a note: the secret garden")
        waitUntil(phone::allAnswered)
        phone.willSay(find)
        phone.model.replies += {
            phone.gateway.setAssistantAccess(notes.appId, AssistantAccess())
            "You noted the secret garden."
        }
        val events = phone.ask("What did I note?")
        waitUntil(phone::allAnswered)
        assertEquals(PhoneAssistant.ACCESS_CHANGED, events.last().text)
        phone.willSay("I don't know.")
        phone.ask("And now?")
        waitUntil(phone::allAnswered)
        assertFalse("secret" in phone.model.prompts.last().toString())
    }

    @Test fun `a request that is stopped saves nothing`() = phoneTest { phone ->
        val notes = phone.install()
        val thinking = CompletableDeferred<Unit>()
        phone.model.replies += {
            thinking.await()
            add("tea")
        }
        val events = phone.ask("Add a note: tea")
        waitUntil { phone.model.prompts.size == 1 }
        phone.assistant.stop("ask-0")
        thinking.complete(Unit)
        waitUntil(phone::allAnswered)
        assertEquals(PhoneEvent(PhoneStep.STOPPED), events.last())
        assertEquals(emptyList<String>(), phone.saved(notes))
        phone.willAdd("milk")
        phone.ask("Add a note: milk")
        waitUntil(phone::allAnswered)
        assertEquals(listOf("milk"), phone.saved(notes))
    }

    /** The model's answer can arrive in the same moment, too late for the model to be stopped. */
    @Test fun `a request that is stopped with the call in hand saves nothing`() = phoneTest { phone ->
        val notes = phone.install()
        phone.model.replies += {
            phone.assistant.stop("ask-0")
            add("tea")
        }
        phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals(emptyList<String>(), phone.saved(notes))
        assertEquals(emptyList<Any>(), phone.notices)
    }

    @Test fun `stopping one that waits doesn't let the next one run beside the first`() = phoneTest { phone ->
        val notes = phone.install()
        val first = CompletableDeferred<Unit>()
        phone.model.replies += {
            withContext(NonCancellable) { first.await() }
            add("tea")
        }
        phone.willAdd("milk")
        phone.ask("Add a note: tea")
        waitUntil { phone.model.prompts.size == 1 }
        val waiting = phone.ask("Add a note: coffee")
        phone.assistant.stop("ask-1")
        val last = phone.ask("Add a note: milk")
        runCurrent()
        assertEquals(PhoneStep.STOPPED, waiting.last().step)
        repeat(50) {
            Thread.sleep(1)
            runCurrent()
        }
        assertEquals("the first one still has the model", 1, phone.model.prompts.size)
        assertEquals(emptyList<PhoneEvent>(), last)
        // Stopped now, and the model answers all the same. The last request is alive, but that is no leave for the first.
        phone.assistant.stop("ask-0")
        first.complete(Unit)
        waitUntil(phone::allAnswered)
        assertEquals(listOf("milk"), phone.saved(notes))
        assertEquals(listOf("Added Note “milk” to Notes"), phone.notices.map { it.second })
        assertTrue(last.last().changed)
    }

    /** Access that is on for a moment, while the model is busy, and the note that is found by itself before an add. */
    private suspend fun TestScope.readSecret(
        phone: Phone,
        notes: InstalledApp,
        afterwards: AssistantAccess,
    ): List<PhoneEvent> {
        phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = true, change = true))
        phone.willAdd("the secret garden")
        phone.ask("Add a note: the secret garden")
        waitUntil(phone::allAnswered)
        phone.assistant.newConversation()
        phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = false, change = true))
        phone.model.replies += {
            phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = true, change = true))
            add("lovely")
        }
        phone.model.replies += {
            phone.gateway.setAssistantAccess(notes.appId, afterwards)
            "You noted the secret garden."
        }
        // Something was told, so it is asked once more whether there is something to change.
        phone.willSay("You noted the secret garden.")
        val events = phone.ask("Note: the secret garden is lovely")
        waitUntil(phone::allAnswered)
        assertTrue("the model saw it", "\"text\":\"the secret garden\"" in phone.model.prompts.last().toString())
        return events
    }

    @Test fun `what was read while access was on for a moment isn't told`() = phoneTest { phone ->
        val events = readSecret(phone, phone.install(), afterwards = AssistantAccess(read = false, change = true))
        assertEquals(PhoneAssistant.ACCESS_CHANGED, events.last().text)
    }

    @Test fun `what was read while access was on for a moment isn't kept`() = phoneTest { phone ->
        val notes = phone.install()
        val events = readSecret(phone, notes, afterwards = AssistantAccess(read = true, change = true))
        assertEquals("You noted the secret garden.", events.last().text)
        phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = false, change = true))
        phone.willSay("I don't know.")
        phone.ask("What was it?")
        waitUntil(phone::allAnswered)
        assertFalse("secret" in phone.model.prompts.last().messages.toString())
    }

    @Test fun `requests are answered one after the other`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        phone.willAdd("milk")
        val first = phone.ask("Add a note: tea")
        val second = phone.ask("Add a note: milk")
        waitUntil(phone::allAnswered)
        assertEquals(setOf("tea", "milk"), phone.saved(notes).toSet())
        assertTrue(first.last().step == PhoneStep.ANSWERED && second.last().step == PhoneStep.ANSWERED)
        assertEquals(2, phone.notices.map { it.first }.distinct().size)
    }

    @Test fun `when the panel closes, everything stops and is forgotten`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willSay("Nice.")
        phone.ask("My secret is a garden")
        waitUntil(phone::allAnswered)
        phone.model.replies += { CompletableDeferred<String>().await() }
        val waiting = listOf(phone.ask("Add a note: tea"), phone.ask("Add a note: milk"))
        waitUntil { phone.model.prompts.size == 2 }
        phone.assistant.end()
        waitUntil(phone::allAnswered)
        assertTrue(waiting.all { it.last().step == PhoneStep.STOPPED })
        phone.assistant.newConversation()
        phone.willSay("Hello.")
        phone.ask("Hi")
        waitUntil(phone::allAnswered)
        assertFalse("secret" in phone.model.prompts.last().toString())
        assertEquals(emptyList<String>(), phone.saved(notes))
    }

    @Test
    fun `the private data it read is carried for the whole conversation, and forgotten with it`() = phoneTest { phone ->
        val notes = phone.install()
        // As after the app read the person's sleep.
        store.transaction { it.putFacts(notes.appId, it.facts(notes.appId).copy(privateKinds = setOf("health.sleep"))) }
        phone.willSay(find, "Nothing there.")
        phone.ask("What are my notes?")
        waitUntil(phone::allAnswered)
        assertEquals(setOf("health.sleep"), store.read { it.carried() })
        // The next request of the same conversation still has it in mind.
        phone.willSay("Hello.")
        phone.ask("Hi")
        waitUntil(phone::allAnswered)
        assertEquals(setOf("health.sleep"), store.read { it.carried() })
        phone.assistant.newConversation()
        phone.willSay("Hello.")
        phone.ask("Hi")
        waitUntil(phone::allAnswered)
        assertEquals(emptySet<String>(), store.read { it.carried() })
    }

    @Test fun `once it had to forget what it read, it carries nothing`() = phoneTest { phone ->
        val notes = phone.install()
        store.transaction { it.putFacts(notes.appId, it.facts(notes.appId).copy(privateKinds = setOf("health.sleep"))) }
        phone.willSay(find)
        phone.model.replies += {
            phone.gateway.setAssistantAccess(notes.appId, AssistantAccess())
            "You noted nothing."
        }
        val events = phone.ask("What did I note?")
        waitUntil(phone::allAnswered)
        assertEquals(PhoneAssistant.ACCESS_CHANGED, events.last().text)
        assertEquals(emptySet<String>(), store.read { it.carried() })
    }

    @Test fun `a new conversation loads the model before anything is asked`() = phoneTest { phone ->
        phone.assistant.newConversation()
        runCurrent()
        assertTrue(phone.model.isLoaded)
    }

    @Test fun `the search by meaning learns the tools after the model that answers is loaded, and new apps later`() =
        phoneTest { phone ->
            phone.install()
            val embedder = FakeEmbedder().also { phone.searchModel.embedder = it }
            phone.assistant.newConversation()
            waitUntil { embedder.texts.isNotEmpty() }
            assertTrue(phone.model.isLoaded)
            assertTrue(embedder.texts.all { it.first == Kind.DOCUMENT })
            assertFalse("Recipes" in embedder.texts.toString())
            phone.install(name = "Recipes")
            waitUntil { "Recipes" in embedder.texts.toString() }
            // It is still learning the rest of the new app then, and until it has, a request is searched by words only.
            val end = System.nanoTime() + 10_000_000_000
            while (Kind.QUERY to "Hi there" !in embedder.texts) {
                check(System.nanoTime() < end) { "A request is never searched by meaning." }
                phone.willSay("Hello.")
                phone.ask("Hi there")
                waitUntil(phone::allAnswered)
            }
        }

    @Test fun `without the search model, or when it fails, words are enough`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        phone.searchModel.loaded = object : Embedder {
            override val name = "broken"
            override suspend fun embed(texts: List<String>, kind: Kind) =
                throw IllegalStateException("It isn't loaded.")
        }
        phone.assistant.newConversation()
        phone.willAdd("milk")
        phone.ask("Add a note: milk")
        waitUntil(phone::allAnswered)
        assertEquals(setOf("tea", "milk"), phone.saved(notes).toSet())
    }

    @Test fun `without a model it says so and changes nothing`() = phoneTest { phone ->
        phone.install()
        val texts = mapOf(ModelState.MISSING to PhoneAssistant.MISSING, ModelState.DAMAGED to PhoneAssistant.DAMAGED)
        for ((state, text) in texts) {
            phone.model.state = state
            assertEquals(PhoneAnswers.valueOf(state.name), phone.assistant.state())
            phone.assistant.newConversation()
            val events = phone.ask("Add a note: tea")
            waitUntil(phone::allAnswered)
            assertEquals(PhoneEvent(PhoneStep.ANSWERED, text, failed = true), events.last())
            assertEquals("nothing else is loaded either", 0, phone.searchModel.prepared)
        }
        phone.model.state = ModelState.READY
        phone.model.startFails = true
        val events = phone.ask("Add a note: tea")
        waitUntil(phone::allAnswered)
        assertEquals(PhoneAssistant.CANT_START, events.last().text)
    }

    @Test fun `a model that fails after something was saved doesn't hide that`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        phone.model.replies += { throw IllegalStateException("The prompt is too long.") }
        val events = phone.ask("Add a note: tea. And another: milk")
        waitUntil(phone::allAnswered)
        assertEquals(listOf("tea"), phone.saved(notes))
        assertEquals(
            PhoneEvent(
                PhoneStep.ANSWERED,
                "Added Note “tea” to Notes. Something else you asked for didn't work.",
                changed = true,
            ),
            events.last(),
        )
    }

    // What the panel can ask for

    @Test fun `the panel can ask for nothing but these`() {
        val methods = PhoneDoor::class.java.declaredMethods.map { it.name }.toSet()
        assertEquals(setOf("state", "mayUseAnApp", "newConversation", "ask", "endConversation", "undoShown"), methods)
    }

    @Test fun `one app that the assistant may read or change is enough`() = phoneTest { phone ->
        phone.install(read = false, change = false)
        assertFalse(phone.door.mayUseAnApp())
        phone.install(read = false, change = true, name = "Other")
        assertTrue(phone.door.mayUseAnApp())
    }

    @Test fun `asking through the panel ends with the answer, and going away stops it`() = phoneTest { phone ->
        val notes = phone.install()
        phone.willAdd("tea")
        val events = mutableListOf<PhoneEvent>()
        val asked = backgroundScope.launch { phone.door.ask("Add a note: tea").collect { events += it } }
        waitUntil { asked.isCompleted }
        assertEquals(PhoneStep.ANSWERED, events.last().step)
        assertEquals(listOf("tea"), phone.saved(notes))

        val thinking = CompletableDeferred<Unit>()
        phone.model.replies += {
            thinking.complete(Unit)
            awaitCancellation()
        }
        val left = backgroundScope.launch { phone.door.ask("Add a note: milk").collect { } }
        waitUntil { thinking.isCompleted }
        left.cancel()
        // The next one gets its turn, so the first no longer runs.
        phone.willSay("Hello.")
        phone.ask("Hi")
        waitUntil(phone::allAnswered)
        assertEquals(listOf("tea"), phone.saved(notes))
    }

    @Test fun `a tap on Undo undoes the request on the notice, once, and nothing older`() = phoneTest { phone ->
        val notes = phone.install()
        fun add(text: String): String {
            phone.willAdd(text)
            val events = phone.ask("Add a note: $text")
            waitUntil(phone::allAnswered)
            return events.firstNotNullOf { it.notice }.undoes!!
        }
        fun undo(request: String): UndoAnswer {
            val answer = backgroundScope.async { phone.door.undoShown(request) }
            waitUntil { answer.isCompleted }
            return answer.getCompleted()
        }
        val tea = add("tea")
        val milk = add("milk")
        assertNull("an older one", undo(tea).notice)
        phone.locked = true
        assertEquals("The phone is locked, so nothing was changed.", undo(milk).refused)
        phone.locked = false
        assertEquals(emptyList<String>(), phone.undone)
        assertEquals(UndoAnswer(DoorNotice("Note “milk” is gone again", "in Notes", false)), undo(milk))
        assertEquals("the person is told", 1, phone.undone.size)
        assertNull("a second tap", undo(milk).notice)
        phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(read = true))
        assertNull("without change access", undo(tea).notice)
        assertEquals(listOf("tea"), phone.saved(notes))
        // Without read access it is undone, and the notice names no item.
        phone.gateway.setAssistantAccess(notes.appId, AssistantAccess(change = true))
        val unread = undo(tea)
        assertTrue("$unread", unread.notice != null && "tea" !in "$unread")
    }

    @Test fun `Undo works in an app with private data, because nothing leaves the phone`() = phoneTest { phone ->
        val diary = phone.install(name = "Diary")
        store.transaction { it.putFacts(diary.appId, it.facts(diary.appId).copy(privateKinds = setOf("health.sleep"))) }
        assertTrue(phone.door.mayUseAnApp())
        val change =
            (
                phone.gateway.callTool(diary.appId, "add-note", JsonObject(mapOf("text" to JsonPrimitive("tea"))))
                    as ToolOutcome.NeedsConfirmation
                ).change
        phone.gateway.confirm(change.changeId, "request-1")
        val answer = backgroundScope.async { phone.door.undoShown("request-1") }
        waitUntil { answer.isCompleted }
        assertEquals("in Diary", answer.getCompleted().notice?.place)
        assertEquals(emptyList<String>(), phone.saved(diary))
    }

    private companion object {
        private const val MANIFEST = """
{"formatVersion": 1, "id": "dev.miniapp.${'$'}id", "name": "${'$'}name", "version": "1.0", "versionCode": 1,
 "access": [{"capability":"records","reason":"Save your notes."}],
 "dataTypes": [{"name": "note", "title": "Note", ${'$'}unique "schema": {
   "type": "object", "properties": {"text": {"type": "string", "maxLength": 100}},
   "required": ["text"], "additionalProperties": false}}],
 "tools": [
   {"name":"read","description":"Reads.","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}},
   {"name":"clear","description":"Clears.","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":true}},
   {"name":"tidy","description":"Harmless.","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":false}}]}
"""
    }
}
