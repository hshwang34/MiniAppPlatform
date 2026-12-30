package dev.miniapp.studio

import dev.miniapp.core.PackageReader
import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.OpensChoice
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.PictureLimits
import dev.miniapp.studio.connection.Step
import dev.miniapp.studio.connection.fits
import dev.miniapp.studio.http.HttpBuilderDoor
import java.io.File
import java.util.Base64
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Leads whole conversations with the real service and its prepared answers, over the real connection. It runs only
 * when the service does: start `npm run serve` in `builder/`, then run
 * `BUILDER_PAIRING=$PWD/builder/.studio/pairing.json ./gradlew :studio:testDebugUnitTest --tests '*LiveServiceTest' --rerun`.
 */
class LiveServiceTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val key = ProjectStore.newKey()
    private lateinit var connection: BuilderConnection
    private lateinit var store: ProjectStore
    private var following: Job? = null

    @Before
    fun pair() = runBlocking {
        val pairing = System.getenv("BUILDER_PAIRING")
        assumeTrue("The service isn't running", pairing != null)
        val code =
            Json.parseToJsonElement(File(pairing!!).readText()).jsonObject.getValue("token").jsonPrimitive.content
        val door = HttpBuilderDoor()
        val token = door.read(code)!!
        val known = (door.meet(token) as DoorAnswer.Proven).builder
        connection = door.connect { known }
        assertTrue("only prepared answers, which cost nothing", connection.status().isScripted)
        assertTrue(connection.status().designs)
        store = ProjectStore(folder.root)
    }

    private fun live(block: suspend () -> Unit) = runBlocking {
        try {
            withTimeout(3.minutes) { block() }
        } finally {
            withTimeout(10.seconds) { following?.cancelAndJoin() }
        }
    }

    /** On its own, because it never ends by itself. */
    private fun follow() {
        following = CoroutineScope(Dispatchers.IO).launch { ProjectSync(store, connection, key).run() }
    }

    private suspend fun act(action: Action) {
        store.update(key) { it.copy(outbox = it.outbox + Outgoing(ProjectStore.newKey(), action)) }
    }

    /** Sends as the screen does: only when it is the person's turn. */
    private suspend fun say(text: String, about: About? = null) {
        settled()
        act(Action.Say(text, about = about))
    }

    /**
     * What the person sees once it is their turn. The events of one answer arrive one by one, so a moment before the
     * last one it can already look like their turn. The service's own number says when everything is here.
     */
    private suspend fun settled(): Conversation {
        while (true) {
            val project = store.read(key)
            check(!project.gone && project.returned == null) { "Something was not taken" }
            val there = project.serverId?.let { connection.project(it) }
            if (
                there != null && !there.running && there.lastEventId == project.lastEventId &&
                project.outbox.isEmpty()
            ) {
                return Conversation(project).also {
                    assertTrue("the phone knows that it is the person's turn", it.canWrite)
                }
            }
            delay(50)
        }
    }

    private suspend inline fun <reified T : OpensChoice> choose(choice: String): T {
        val open = settled().open as T
        assertTrue(choice in open.choices.map { it.id })
        store.update(key) {
            it.copy(
                outbox = it.outbox + Outgoing(ProjectStore.newKey(), Action.Choose(open.id, choice)),
                approved = if (choice == BuilderEvent.Preview.APPROVE) it.approved + open.id else it.approved,
            )
        }
        return open
    }

    private suspend fun toTheFirstDraft(words: String) {
        act(Action.Say(words))
        choose<BuilderEvent.Ask>("a1")
        val ideas = choose<BuilderEvent.Layouts>("d2")
        assertEquals(Step.DESIGNING, ideas.step)
        for (idea in ideas.layouts) assertTrue(
            idea.picture.fits(connection.file(idea.picture.fileId, PictureLimits.BYTES)),
        )
    }

    private suspend fun finish() {
        val now = settled()
        assertTrue("finishing is offered", now.canFinish)
        act(Action.AskToBuild(now.drafts.last().version))
    }

    @Test
    fun `an app is shaped, built, approved and changed`() = live {
        follow()
        toTheFirstDraft("A shelf for my books")
        val first = settled()
        assertTrue(first.showsDraft)
        val draft = first.drafts.single()
        assertEquals("every screen can be shown", 2, draft.screens.size)
        for (screen in draft.screens) {
            assertTrue(screen.picture.fits(connection.file(screen.picture.fileId, PictureLimits.BYTES)))
            assertTrue("its parts can be tapped", screen.parts.isNotEmpty())
        }
        assertTrue("a part leads to the other screen", draft.screens[0].parts.any { it.leadsTo == draft.screens[1].id })

        say("Larger titles", About(draft.version, draft.screens[0].id, draft.screens[0].parts.first().id))
        assertEquals(2, settled().drafts.size)
        say("The first one was better", About(draft.version))
        val third = settled().drafts
        assertEquals(3, third.size)
        assertEquals("the change starts from the older one", draft.version, third.last().from)

        // Leaving and coming back, with nothing but what was saved.
        following!!.cancelAndJoin()
        store = ProjectStore(folder.root)
        follow()

        finish()
        choose<BuilderEvent.Proposal>(BuilderEvent.Proposal.NOT_YET)
        assertNull(
            "nothing is built",
            settled().items.firstOrNull { it is ChatItem.FromBuilder && it.event is BuilderEvent.Preview },
        )
        finish()
        val proposal = choose<BuilderEvent.Proposal>(BuilderEvent.Proposal.BUILD)
        assertTrue(proposal.statements.isNotEmpty())
        val preview = choose<BuilderEvent.Preview>(BuilderEvent.Preview.APPROVE)
        for (picture in preview.pictures) assertTrue(picture.fits(connection.file(picture.fileId, PictureLimits.BYTES)))

        val ready =
            store.project(key).first { it.events.last() is BuilderEvent.Ready }.events.last() as BuilderEvent.Ready
        assertTrue("it is what was approved here", store.read(key).allows(ready))
        val reader =
            PackageReader(listOf(Base64.getMimeDecoder().decode(File(System.getProperty("studio.key")!!).readText())))
        val manifest = reader.read(connection.file(ready.file.fileId, 10L * 1024 * 1024).inputStream()).manifest
        assertEquals(ready.appId to ready.version, manifest.id to manifest.versionCode)
        assertFalse(Conversation(store.read(key)).canFinish)

        val words =
            store.read(key).events.filterIsInstance<BuilderEvent.Said>().filter {
                it.from == BuilderEvent.Speaker.PERSON
            }.map { it.text }
        assertEquals(
            "only what the person wrote",
            listOf("A shelf for my books", "Larger titles", "The first one was better"),
            words,
        )

        say("Count the pages too")
        assertEquals(4, settled().drafts.size)
        finish()
        val next = settled().open as BuilderEvent.Proposal
        assertTrue("it says what will be different", next.changes.isNotEmpty())
    }

    @Test
    fun `a failed check asks for one decision, and a stop leaves the drawing`() = live {
        follow()
        toTheFirstDraft("A shelf [problem]")
        finish()
        choose<BuilderEvent.Proposal>(BuilderEvent.Proposal.BUILD)
        val question = settled().open as BuilderEvent.Question
        assertTrue(question.choices.size >= 2)
        act(Action.Cancel)
        val stopped =
            store.project(key).first { it.outbox.isEmpty() && it.events.last() is BuilderEvent.Stopped }.let(
                ::Conversation,
            )
        assertTrue(stopped.showsDraft)
        finish()
        assertTrue(settled().open is BuilderEvent.Proposal)
    }

    @Test
    fun `an unknown drawing is refused, and nothing changes`() = live {
        follow()
        toTheFirstDraft("A shelf")
        settled()
        val project = store.read(key)
        val refused =
            runCatching {
                connection.say(project.serverId!!, ProjectStore.newKey(), "Bigger", about = About("v99"))
            }.exceptionOrNull()
        assertTrue("$refused", refused is BuilderProblem.Refused)
        assertEquals(project.lastEventId, connection.project(project.serverId!!).lastEventId)
    }
}
