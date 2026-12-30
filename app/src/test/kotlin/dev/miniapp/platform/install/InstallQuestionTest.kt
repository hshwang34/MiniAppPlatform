package dev.miniapp.platform.install

import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Store
import dev.miniapp.core.Transaction
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.studio.door.InstallResult
import dev.miniapp.studio.door.StudioAnswer
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallQuestionTest {
    private val signer = TestSigner()
    private val memory = InMemoryStore()

    /** Runs once, in the middle of the next check. */
    @Volatile private var meanwhile: (() -> Unit)? = null
    private val store = object : Store by memory {
        override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
            meanwhile?.also { meanwhile = null }?.invoke()
            return memory.transaction(block)
        }
    }
    private val files = FakeFiles()
    private val clock = FakeClock()
    private val gateway = Gateway(store, files, { error("Not used") }, clock)
    private val installer =
        Installer(
            store,
            gateway,
            PackageReader(listOf(signer.publicKey)),
            clock,
            NewApps(object : NewApps.Kept {
                override fun read() = emptyList<String>()
                override fun write(appIds: List<String>) = Unit
            }),
        )

    private fun pack(
        version: Int,
        name: String = "Notes",
        id: String = "test.notes",
        reason: String = "Keep notes.",
        by: TestSigner = signer,
    ) = TestPackage(
        """{"formatVersion":1,"id":"$id","name":"$name","version":"$version.0","versionCode":$version,
            "access":[{"capability":"records","reason":"$reason"}],"dataTypes":[{"name":"note","title":"Note",
            "schema":{"type":"object","properties":{"text":{"type":"string"}},"additionalProperties":false}}],"tools":[]}""",
    ).build(by)

    private fun ask(bytes: ByteArray, id: String = "test.notes", version: Int = 1) =
        ask(id, version) { bytes.inputStream() }

    private fun ask(id: String, version: Int, open: () -> InputStream) =
        InstallQuestion(installer, CoroutineScope(Dispatchers.Default)).also { it.read(id, version, open) }

    private suspend fun InstallQuestion.shown() = withTimeout(5_000) { plan.filterNotNull().first() }
    private suspend fun InstallQuestion.answered() = withTimeout(5_000) { answer.filterNotNull().first() }
    private suspend fun InstallQuestion.accept(): StudioAnswer {
        install(shown())
        return answered()
    }

    private suspend fun versions() = gateway.apps().map { it.versionCode }

    private suspend fun assertRefused(question: InstallQuestion, words: String) {
        val answer = question.answered()
        assertEquals(InstallResult.REFUSED, answer.result)
        assertTrue(answer.message, words in answer.message!!)
        assertNull("nothing was asked", question.plan.value)
        assertEquals(emptyList<Int>(), versions())
    }

    @Test
    fun nothingIsInstalledBeforeTheTap() = runBlocking {
        val question = ask(pack(1))
        val plan = question.shown()
        assertNull(plan.replaces)
        assertFalse(plan.turnsAccessOff)
        assertEquals(emptyList<Int>(), versions())
        assertEquals("the check writes no files", 0, files.written.size)
        assertNull(question.answer.value)

        question.install(plan)
        val answer = question.answered()
        assertEquals(InstallResult.INSTALLED, answer.result)
        assertEquals("Notes" to 1, answer.app!!.name to answer.app!!.version)
        assertEquals(listOf(1), versions())
    }

    @Test
    fun leavingInstallsNothingAlsoWhenATapFollows() = runBlocking {
        val question = ask(pack(1))
        val plan = question.shown()
        assertTrue(question.leave())
        question.install(plan)
        assertEquals(InstallResult.DECLINED, question.answered().result)
        assertEquals(emptyList<Int>(), versions())
    }

    @Test
    fun leavingAfterTheTapDoesNotHideTheOutcome() = runBlocking {
        val question = ask(pack(1))
        question.install(question.shown())
        assertFalse(question.leave())
        assertEquals(InstallResult.INSTALLED, question.answered().result)
    }

    @Test
    fun leavingWhileItIsCheckedAgainIsANoWhenThereIsMoreToAsk() = runBlocking {
        val app = installer.install(installer.read { pack(1).inputStream() }).app
        val question = ask(pack(3, reason = "Something else."), version = 3)
        val before = question.shown()
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        meanwhile = { assertFalse(question.leave()) }
        question.install(before)
        assertEquals(InstallResult.DECLINED, question.answered().result)
        question.install(question.plan.value!!)
        assertEquals(listOf(1), versions())
    }

    @Test
    fun anotherIdOrVersionThanAskedForIsRefused() = runBlocking {
        assertRefused(ask(pack(1), id = "test.other"), "not the app")
        assertRefused(ask(pack(2), version = 1), "not the app")
    }

    @Test
    fun aFileThatIsGoneOrStopsHalfwayIsRefused() = runBlocking {
        assertRefused(ask("test.notes", 1) { throw FileNotFoundException() }, "can't be read any more")
        assertRefused(ask("test.notes", 1) { throw SecurityException() }, "can't be read any more")
        val half = pack(1).let { it.copyOf(it.size / 2) }
        assertRefused(
            ask("test.notes", 1) {
                object : InputStream() {
                    private val start = half.inputStream()
                    override fun read() = start.read().also { if (it < 0) throw IOException("Gone") }
                }
            },
            "can't be read any more",
        )
        assertRefused(ask(half), "damaged")
    }

    @Test
    fun aFileThatNeverEndsIsRefusedWithoutReadingItAll() = runBlocking {
        var read = 0L
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(into: ByteArray, offset: Int, length: Int) = length.also { read += it }
        }
        assertRefused(ask("test.notes", 1) { endless }, "too large")
        assertTrue("$read", read < 11L * 1024 * 1024)
    }

    @Test
    fun anUntrustedSignatureIsRefused() = runBlocking {
        assertRefused(ask(pack(1, by = TestSigner())), "not signed by a developer this phone trusts")
    }

    @Test
    fun theFileIsReadOnlyOnce() = runBlocking {
        var opened = 0
        val question =
            ask("test.notes", 1) { (if (opened++ == 0) pack(1) else pack(1, name = "Swapped")).inputStream() }
        assertEquals("Notes", question.accept().app!!.name)
        assertEquals(1, opened)
    }

    @Test
    fun anUpdateSaysWhatItReplacesAndWhetherAccessIsTurnedOff() = runBlocking {
        val app = installer.install(installer.read { pack(1).inputStream() }).app
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))

        val same = ask(pack(2), version = 2)
        assertEquals("1.0", same.shown().replaces!!.version)
        assertFalse(same.shown().turnsAccessOff)
        assertFalse(same.accept().accessTurnedOff)
        assertTrue(gateway.assistantAccess(app.appId).read)

        val different = ask(pack(3, reason = "Something else."), version = 3)
        assertTrue(different.shown().turnsAccessOff)
        assertTrue("the check itself turns nothing off", gateway.assistantAccess(app.appId).read)
        assertTrue(different.accept().accessTurnedOff)
        assertFalse(gateway.assistantAccess(app.appId).read)

        // Nothing to turn off any more.
        assertFalse(ask(pack(4), version = 4).shown().turnsAccessOff)
    }

    @Test
    fun olderAndEqualVersionsAreRefusedBeforeAsking() = runBlocking {
        installer.install(installer.read { pack(2).inputStream() })
        for ((version, words) in listOf(1 to "newer version", 2 to "already installed")) {
            val question = ask(pack(version), version = version)
            val answer = question.answered()
            assertEquals(InstallResult.REFUSED, answer.result)
            assertTrue(answer.message, words in answer.message!!)
            assertNull(question.plan.value)
        }
        assertEquals(listOf(2), versions())
    }

    @Test
    fun ifThePhoneChangedMeanwhileThePersonIsAskedAgain() = runBlocking {
        val app = installer.install(installer.read { pack(1).inputStream() }).app
        val question = ask(pack(3, reason = "Something else."), version = 3)
        val before = question.shown()
        assertFalse(before.turnsAccessOff)
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))

        question.install(before)
        val now = withTimeout(5_000) { question.plan.first { it != before } }!!
        assertTrue(now.turnsAccessOff)
        assertNull(question.answer.value)
        assertEquals(listOf(1), versions())
        question.install(before)
        assertEquals("a tap on the old question counts for nothing", listOf(1), versions())
        question.install(now)
        assertNotNull(question.answered().app)
        assertEquals(listOf(3), versions())
    }
}
