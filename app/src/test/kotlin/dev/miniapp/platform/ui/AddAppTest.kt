package dev.miniapp.platform.ui

import android.content.ContextWrapper
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.playground.ReadyApps
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
    private val gateway = Gateway(store, FakeFiles(), { error("Not used") }, clock)

    /** What the Playground has now. Reading it can be held up. */
    private var version = 1
    private val mayRead = CountDownLatch(1)

    private fun pack(version: Int) = TestPackage(
        """{"formatVersion":1,"id":"test.notes","name":"Notes","version":"$version","versionCode":$version,"access":[],"dataTypes":[],"tools":[]}""",
    ).build(signer)

    private fun model() = AddViewModel(
        ContextWrapper(null), Installer(store, gateway, reader, clock), gateway,
        ReadyApps(reader, object : ReadyApps.Files {
            override fun names() = listOf("notes.miniapp")
            override fun open(name: String) = mayRead.await().let { pack(version).inputStream() }
        }),
        CoroutineScope(Dispatchers.Default),
    )

    @Before
    fun setMain() = Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))

    @After
    fun resetMain() = Dispatchers.resetMain()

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
    fun theAssistantIsMentionedForANewAppAndNotForAnUpdate() = runBlocking<Unit> {
        mayRead.countDown()
        model().let {
            it.add()
            assertEquals("Notes", it.new.value?.name)
            it.introduced()
            assertNull(it.new.value)
        }
        version = 2
        model().let {
            it.add()
            assertNull(it.new.value)
        }
        val app = gateway.apps().single()
        assertEquals(2, app.versionCode)
        assertFalse("nothing was allowed on the way", gateway.assistantAccess(app.appId).run { read || change })
    }
}
