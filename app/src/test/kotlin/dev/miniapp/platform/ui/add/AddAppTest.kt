package dev.miniapp.platform.ui.add

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.core.ReadTransaction
import dev.miniapp.core.Store
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.install.InstallQuestion
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.playground.ReadyApps
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** From the tap on Add to the new app, and what the person is told on the way. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddAppTest {
    private val signer = TestSigner()
    private val reader = PackageReader(listOf(signer.publicKey))
    private val store = InMemoryStore()
    private val clock = FakeClock()
    private val kept = object : NewApps.Kept {
        var ids = emptyList<String>()
        override fun read() = ids
        override fun write(appIds: List<String>) { ids = appIds }
    }
    private var newApps = NewApps(kept)
    private val gateway = Gateway(store, FakeFiles(), { error("Not used") }, clock)

    /** What the Playground has now. Reading it can be held up. */
    private var version = 1
    private val mayRead = CountDownLatch(1)

    private fun pack(version: Int, reason: String? = null, id: String = "test.notes", name: String = "Notes") =
        TestPackage(
            """{"formatVersion":1,"id":"$id","name":"$name","version":"$version","versionCode":$version,
            "access":[${reason?.let { """{"capability":"records","reason":"$it"}""" }.orEmpty()}],"dataTypes":[],"tools":[]}""",
        ).build(signer)

    private fun model(gateway: Gateway = this.gateway) = AddViewModel(
        ContextWrapper(null),
        Installer(store, gateway, reader, clock, newApps),
        gateway,
        newApps,
        ReadyApps(
            reader,
            object : ReadyApps.Files {
                override fun names() = listOf("notes.miniapp")
                override fun open(name: String) = mayRead.await().let { pack(version).inputStream() }
            },
        ),
        CoroutineScope(Dispatchers.Default),
    ).also { models += it }
    private val models = mutableListOf<AddViewModel>()

    @Before
    fun setMain() = Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))

    /** A model still at work would look for the main thread after it is gone, and fail whichever test runs next. */
    @After
    fun resetMain() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private suspend fun <T> StateFlow<T>.waitFor(what: (T) -> Boolean) = withTimeout(5_000) { first(what) }

    private suspend fun AddViewModel.add() {
        fromPlayground("test.notes")
        val question = asked.waitFor { it != null }!!.question
        question.install(question.plan.waitFor { it != null }!!)
        added.waitFor { it != null }
    }

    @Test
    fun aTapIsAnsweredWhileTheAppIsChecked() = runBlocking<Unit> {
        val model = model()
        model.fromPlayground("test.notes")
        model.checking.waitFor { it }
        assertNull("there is no question yet", model.asked.value)
        mayRead.countDown()
        model.checking.waitFor { !it }
        assertTrue("the question took its place", model.asked.value!!.question.plan.value != null)
        assertEquals("asking installs nothing", 0, gateway.apps().size)
    }

    @Test
    fun anAppThatIsGoneIsSaid() = runBlocking<Unit> {
        mayRead.countDown()
        val model = model()
        model.fromPlayground("test.other")
        assertEquals("This app isn't here any more.", model.problem.waitFor { it != null })
        model.checking.waitFor { !it }
        assertNull(model.asked.value)
    }

    @Test
    fun theAssistantIsMentionedForANewAppFromStudio() = runBlocking<Unit> {
        // As InstallActivity does, which this model knows nothing about.
        val question =
            InstallQuestion(Installer(store, gateway, reader, clock, newApps), CoroutineScope(Dispatchers.Default))
        question.read("test.notes", 1) { pack(1).inputStream() }
        question.install(question.plan.waitFor { it != null }!!)
        question.answer.waitFor { it != null }
        // Android may end the platform while the person is still in Studio.
        newApps = NewApps(kept)
        val model = model()
        assertEquals("Notes", model.new.waitFor { it != null }?.name)
        model.introduced()
        model.new.waitFor { it == null }
        assertEquals("once is enough", emptyList<String>(), NewApps(kept).waiting.value)
    }

    @Test
    fun theAssistantIsMentionedUntilItMayUseTheApp() = runBlocking<Unit> {
        mayRead.countDown()
        val model = model()
        model.add()
        val app = model.new.waitFor { it != null }!!
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        model.new.waitFor { it == null }
        assertEquals("nothing is left to tell", emptyList<String>(), NewApps(kept).waiting.value)
    }

    /** Otherwise the same card comes back with another name, as if nothing had been saved. */
    @Test
    fun severalNewAppsAreCountedAndClosedTogether() = runBlocking<Unit> {
        val installer = Installer(store, gateway, reader, clock, newApps)
        for (name in listOf("Tea", "Bread", "Stones")) installer.install(
            installer.read { pack(1, id = "test.${name.lowercase()}", name = name).inputStream() },
        )
        val model = model()
        val first = model.new.waitFor { it != null }!!
        assertEquals(2, model.more.value)
        gateway.setAssistantAccess(first.appId, AssistantAccess(read = true))
        model.new.waitFor { it != null && it.appId != first.appId }
        assertEquals("allowing one gets on", 1, model.more.value)
        model.introduced()
        model.new.waitFor { it == null }
        assertEquals("closing it is for all it counted", emptyList<String>(), kept.ids)
    }

    @Test
    fun anUpdateThatTurnedAccessOffIsMentionedAsThat() = runBlocking<Unit> {
        val installer = Installer(store, gateway, reader, clock, newApps)
        val app = installer.install(installer.read { pack(1, "Keep notes.").inputStream() }).app
        newApps.introduced(listOf(app.appId))
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        // The same access as before: nothing was turned off, so there is nothing to tell.
        installer.install(installer.read { pack(2, "Keep notes.").inputStream() })
        assertEquals(emptyList<String>(), newApps.waiting.value)
        assertTrue(installer.install(installer.read { pack(3, "Something else.").inputStream() }).accessTurnedOff)
        // Android may end the platform while the person is still in Studio.
        newApps = NewApps(kept)
        val model = model()
        assertEquals("Notes", model.new.waitFor { it != null }?.name)
        assertEquals("it is not told as a new app", setOf(app.appId), model.turnedOff.value)
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        model.new.waitFor { it == null }
        assertEquals(emptySet<String>(), model.turnedOff.value)
        assertEquals("nothing is left to tell", emptyList<String>(), kept.ids)
    }

    /** The first look at the apps can take longer than the next one. Its answer is old by then and must not come last. */
    @Test
    fun aSlowLookAtTheAppsDoesNotReplaceANewerOne() = runBlocking<Unit> {
        val installer = Installer(store, gateway, reader, clock, newApps)
        suspend fun install(name: String) = installer
            .install(installer.read { pack(1, id = "test.${name.lowercase()}", name = name).inputStream() }).app
        val tea = install("Tea")
        val hasRead = CompletableDeferred<Unit>()
        val mayAnswer = CompletableDeferred<Unit>()
        val slow = object : Store by store {
            override suspend fun <T> read(block: suspend (ReadTransaction) -> T): T {
                val answer = store.read(block)
                if (hasRead.complete(Unit)) mayAnswer.await()
                return answer
            }
        }
        val model = model(Gateway(slow, FakeFiles(), { error("Not used") }, clock))
        hasRead.await()
        install("Bread")
        newApps.introduced(listOf(tea.appId))
        assertEquals("Bread", model.new.waitFor { it != null }?.name)
        mayAnswer.complete(Unit)
        val replaced = withTimeoutOrNull(500) { model.new.first { it?.name != "Bread" }.let { true } }
        assertNull("the older answer knows nothing of Bread", replaced)
    }

    @Test
    fun anAppThatIsGoneAgainIsNotMentioned() = runBlocking<Unit> {
        newApps.add("gone")
        val model = model()
        newApps.waiting.waitFor { it.isEmpty() }
        assertNull(model.new.value)
    }

    @Test
    fun theAssistantIsMentionedForANewAppAndNotForAnUpdate() = runBlocking<Unit> {
        mayRead.countDown()
        model().let {
            it.add()
            assertEquals("Notes", it.new.waitFor { app -> app != null }?.name)
            it.introduced()
            it.new.waitFor { app -> app == null }
        }
        version = 2
        model().let {
            it.add()
            assertEquals(emptyList<String>(), newApps.waiting.value)
        }
        val app = gateway.apps().single()
        assertEquals(2, app.versionCode)
        assertFalse("nothing was allowed on the way", gateway.assistantAccess(app.appId).run { read || change })
    }
}
