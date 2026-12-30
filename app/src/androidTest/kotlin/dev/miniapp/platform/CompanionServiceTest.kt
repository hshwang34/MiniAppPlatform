package dev.miniapp.platform

import android.app.ActivityManager
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Reply
import dev.miniapp.platform.connections.CompanionBroker
import dev.miniapp.platform.connections.CompanionConnection
import dev.miniapp.platform.connections.Found
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The way out as it really is: Android's binding to the service in the online process, and one request and its answer
 * across the two processes. The test build answers from the made-up answers packed with the catalog and holds no web
 * client, so nothing here goes live.
 */
@RunWith(AndroidJUnit4::class)
class CompanionServiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val connection = CompanionConnection(context)
    private val broker = CompanionBroker(connection::find, done = connection::done)

    @Test
    fun theOnlinePartIsFoundAndBound() = runBlocking<Unit> {
        val found = withTimeout(TIMEOUT) { connection.find() }
        connection.done()
        assertTrue("found $found", found is Found.Ready)
        // The second request uses the connection that is there.
        val again = withTimeout(TIMEOUT) { connection.find() }
        connection.done()
        assertSame((found as Found.Ready).port, (again as Found.Ready).port)
    }

    @Test
    fun aRequestForAListedServiceIsAnsweredThroughTheRealDoor() = runBlocking<Unit> {
        val values = Json.parseToJsonElement("""{"latitude":52.52,"longitude":13.4,"days":2}""").jsonObject
        val reply = withTimeout(TIMEOUT) { broker.call("weather", "forecast", values) }
        assertTrue("answered $reply", reply is Reply.Ok)
        // What came back fits the catalog, as the gateway will ask of it.
        val operation = Catalog.standard.block("weather")!!.operation("forecast")!!
        assertEquals(null, operation.problemWithAnswer((reply as Reply.Ok).data))
    }

    @Test
    fun whatTheCompanionRefusesComesBackAsAFailureAndNotAsData() = runBlocking<Unit> {
        // Not in the catalog. The online part checks that again by itself.
        val unknown =
            withTimeout(TIMEOUT) {
                broker.call("weather", "no_such_operation", Json.parseToJsonElement("{}").jsonObject)
            }
        assertEquals(Reply.Failed, unknown)
        // The test build has no web client, so an address of an app's own gets nothing.
        val own =
            withTimeout(TIMEOUT) {
                broker.get("https://api.example.org/v1/fixtures", listOf("https://api.example.org/v1/"))
            }
        assertEquals(Reply.Failed, own)
    }

    /** The online process can end at any time, also in the middle of an answer. */
    @Test
    fun afterTheOnlineProcessStoppedTheNextRequestIsAnswered() = runBlocking<Unit> {
        val values = Json.parseToJsonElement("""{"latitude":52.52,"longitude":13.4,"days":2}""").jsonObject
        assertTrue(withTimeout(TIMEOUT) { broker.call("weather", "forecast", values) } is Reply.Ok)
        val before = online()
        Process.killProcess(before)
        withTimeout(TIMEOUT) { while (onlineOrNull() == before) delay(50) }
        // Android may not have said yet that the old one is gone. Then that request fails, and the next is answered.
        val reply = withTimeout(TIMEOUT) {
            var last = broker.call("weather", "forecast", values)
            if (last !is Reply.Ok) last = broker.call("weather", "forecast", values)
            last
        }
        assertTrue("answered $reply", reply is Reply.Ok)
        assertNotEquals(before, online())
        assertNotEquals("it is a process of its own", Process.myPid(), online())
    }

    private fun online() = checkNotNull(onlineOrNull()) { "The online process isn't running" }

    private fun onlineOrNull() = context.getSystemService(ActivityManager::class.java).runningAppProcesses
        .find { it.processName == "${context.packageName}:online" }?.pid

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
