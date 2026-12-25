package dev.miniapp.platform

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Reply
import dev.miniapp.platform.connections.CompanionBroker
import dev.miniapp.platform.connections.CompanionConnection
import dev.miniapp.platform.connections.Found
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The way out as it really is: Android's binding to the companion's service, its version, and one request and its
 * answer across the two apps. The companion's test build answers from the made-up answers packed with the catalog and
 * holds no web client, so nothing here goes live.
 *
 * These need the companion's test build on the phone, signed like this app. Without it they are skipped, and say so.
 * What happens with an app that someone else signed is in `CompanionConnectionTest`, which needs no second app.
 */
@RunWith(AndroidJUnit4::class)
class CompanionServiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val connection = CompanionConnection(context)
    private val broker = CompanionBroker(connection::find, done = connection::done)

    private fun needsCompanion() = assumeTrue(
        "The companion's test build (${Door.COMPANION_PACKAGE}) is not installed, so this was skipped",
        OtherApp.find(context, Door.COMPANION_PACKAGE) == OtherApp.TRUSTED,
    )

    @Test
    fun theCompanionIsFoundBoundAndOfTheSameVersion() = runBlocking<Unit> {
        needsCompanion()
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
        needsCompanion()
        val values = Json.parseToJsonElement("""{"latitude":52.52,"longitude":13.4,"days":2}""").jsonObject
        val reply = withTimeout(TIMEOUT) { broker.call("weather", "forecast", values) }
        assertTrue("answered $reply", reply is Reply.Ok)
        // What came back fits the catalog, as the gateway will ask of it.
        val operation = Catalog.standard.block("weather")!!.operation("forecast")!!
        assertEquals(null, operation.problemWithAnswer((reply as Reply.Ok).data))
    }

    @Test
    fun whatTheCompanionRefusesComesBackAsAFailureAndNotAsData() = runBlocking<Unit> {
        needsCompanion()
        // Not in the catalog. The companion checks that again by itself.
        val unknown = withTimeout(TIMEOUT) { broker.call("weather", "no_such_operation", Json.parseToJsonElement("{}").jsonObject) }
        assertEquals(Reply.Failed, unknown)
        // The test build has no web client, so an address of an app's own gets nothing.
        val own = withTimeout(TIMEOUT) { broker.get("https://api.example.org/v1/fixtures", listOf("https://api.example.org/v1/")) }
        assertEquals(Reply.Failed, own)
    }

    @Test
    fun anAppThatSomeoneElseSignedIsToldApartOnThisPhone() {
        // Android's own package is on every phone, can be seen by every app and is signed by someone else. No
        // connection is tried with an app that is found like this.
        assertEquals(OtherApp.OTHER_SIGNER, OtherApp.find(context, "android"))
        assertEquals(OtherApp.MISSING, OtherApp.find(context, "dev.miniapp.nobody.has.this"))
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
