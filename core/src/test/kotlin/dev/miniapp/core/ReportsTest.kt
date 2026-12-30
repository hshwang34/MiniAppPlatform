package dev.miniapp.core

import dev.miniapp.core.testing.FakeFiles
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What core goes on without is reported once. A refusal and a cancelled call never are. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportsTest {
    private val reports = mutableListOf<Pair<String, Throwable>>()
    private val broken = IOException("The disk is full")
    private var storeFails: Throwable? = null

    private fun TestScope.phone(files: AppFiles = FakeFiles()) = Phone(
        backgroundScope,
        wrap = { store ->
            object : Store by store {
                override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
                    storeFails?.let { throw it }
                    return store.transaction(block)
                }
            }
        },
        files = files,
        report = { where, error -> reports += where to error },
    )

    private fun assertReported(vararg expected: String) {
        assertEquals(expected.toList(), reports.map { it.first })
        // Coroutines may hand on a copy of the error, so that its stack is complete.
        assertTrue(reports.all { it.second is IOException && it.second.message == broken.message })
    }

    @Test
    fun `files that a removal can't delete are reported, and the app is gone`() = runTest {
        val phone = phone(object : AppFiles by FakeFiles() {
            override suspend fun keepOnly(appIds: Set<String>) = throw broken
        })
        phone.gateway.remove(phone.install().appId)
        assertReported("Gateway")
        assertEquals(emptyList<InstalledApp>(), phone.gateway.apps())
    }

    @Test
    fun `a request of a page that breaks is reported, and a refused one is not`() = runTest {
        val phone = phone()
        val page = phone.open(phone.install())
        page.refused("records/create", """{"type":"unknown","data":{}}""")
        assertReported()
        storeFails = broken
        val error = page.send("records/create", """{"type":"note","data":{"text":"tea"}}""")["error"].toString()
        assertTrue(error, "The platform could not finish this request." in error)
        assertReported("ScreenBridge")
    }

    @Test
    fun `a cancelled request of a page is passed on and not reported`() = runTest {
        val phone = phone()
        val page = phone.open(phone.install())
        storeFails = CancellationException("Left")
        val result = runCatching { page.send("records/create", """{"type":"note","data":{"text":"tea"}}""") }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertReported()
    }

    @Test
    fun `a service that breaks is reported, and one that says no or takes too long is not`() = runTest {
        val phone = phone()
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val page = phone.open(app)
        phone.broker.call = { _, _, _ -> Reply.Failed }
        val refused = page.ticket()
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(refused).reason)
        phone.broker.call = { _, _, _ -> awaitCancellation() }
        val slow = page.ticket()
        testScheduler.advanceTimeBy(Fetches.CALL_MILLIS + 1)
        assertEquals("SERVICE_FAILED", page.answer(slow).reason)
        assertReported()
        phone.broker.call = { _, _, _ -> throw broken }
        val failed = page.ticket()
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(failed).reason)
        assertReported("Fetches")
    }

    @Test
    fun `a call that breaks after its ticket is reported and answered`() = runTest {
        val phone = phone()
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val page = phone.open(app)
        val ticket = page.ticket()
        storeFails = broken
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(ticket).reason)
        assertReported("Calls")
    }
}
