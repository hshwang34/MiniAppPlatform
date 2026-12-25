package dev.miniapp.platform.connections

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.connections.door.ConnectionsDoor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whom this app talks to when it asks for something outside. Each test stands for one defense, and fails when that
 * defense is taken out of [CompanionConnection]: the signer, the named class, the version, and what a lost
 * connection leaves behind.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CompanionConnectionTest {
    private class FakeDoor(var version: () -> Int = { ConnectionsDoor.VERSION }, val log: MutableList<String>) : CompanionDoor {
        override fun version(): Int {
            log += "version"
            return version.invoke()
        }
        override fun call(requestId: String, request: String, reply: (String?) -> Unit) {
            log += "call"
        }
        override fun get(requestId: String, request: String, reply: (String?) -> Unit) {
            log += "get"
        }
        override fun cancel(requestId: String) = Unit
    }

    /** Android, as far as binding goes. It connects at once to [door], unless told otherwise. */
    private class FakeBinding : CompanionBinding {
        val log = mutableListOf<String>()
        var door: FakeDoor? = FakeDoor(log = log)
        var gives = true
        var answers = true
        val asked = mutableListOf<Pair<String, String>>()
        val links = mutableListOf<CompanionBinding.Link>()
        var unbound = 0

        override fun bind(packageName: String, className: String, link: CompanionBinding.Link): Boolean {
            asked += packageName to className
            links += link
            log += "bind"
            if (gives && answers) link.connected(door)
            return gives
        }

        override fun unbind(link: CompanionBinding.Link) {
            unbound++
            log += "unbind"
        }
    }

    private class FakeTimer : IdleTimer {
        var waiting: (() -> Unit)? = null
        var millis = 0L
        override fun set(millis: Long, then: () -> Unit) {
            this.millis = millis
            waiting = then
        }
        override fun clear() {
            waiting = null
        }
    }

    private var signer = OtherApp.TRUSTED
    private val binding = FakeBinding()
    private val timer = FakeTimer()
    private val connection = CompanionConnection(binding, { signer }, timer)

    // The signer

    @Test
    fun `an app with the companion's name that someone else signed is never connected to`() = runTest {
        signer = OtherApp.OTHER_SIGNER
        assertSame(Found.OtherSigner, connection.find())
        signer = OtherApp.MISSING
        assertSame(Found.Missing, connection.find())
        // Not even asked for: binding would start the other app's code.
        assertTrue(binding.asked.isEmpty())
        assertTrue(binding.log.isEmpty())
    }

    @Test
    fun `the signer is looked at for every request, and an open connection to a replaced app is given up`() = runTest {
        val first = connection.find()
        assertTrue(first is Found.Ready)
        // Under the same name there is now another app. The port from before must not be handed out again.
        signer = OtherApp.OTHER_SIGNER
        assertSame(Found.OtherSigner, connection.find())
        assertEquals(1, binding.unbound)
        signer = OtherApp.MISSING
        assertSame(Found.Missing, connection.find())
        // Back again, it is a new connection, and its version is asked again.
        signer = OtherApp.TRUSTED
        val again = connection.find()
        assertTrue(again is Found.Ready)
        assertEquals(listOf("bind", "version", "unbind", "bind", "version"), binding.log)
    }

    // The named class

    @Test
    fun `only the one named class in the companion's package is asked for`() = runTest {
        connection.find()
        assertEquals(listOf(Door.COMPANION_PACKAGE to ConnectionsDoor.SERVICE_CLASS), binding.asked)
        assertEquals("dev.miniapp.companion.connections.ConnectionsService", ConnectionsDoor.SERVICE_CLASS)
        assertTrue(Door.COMPANION_PACKAGE.isNotBlank() && '*' !in Door.COMPANION_PACKAGE)
    }

    // The version

    @Test
    fun `the version is asked before anything is sent, and another version gets nothing`() = runTest {
        binding.door = FakeDoor({ ConnectionsDoor.VERSION + 1 }, binding.log)
        assertSame(Found.OtherVersion, connection.find())
        // Nothing was sent through it, and the connection was given up.
        assertEquals(listOf("bind", "version", "unbind"), binding.log)
        // Asked again the next time, so an update of the companion is noticed.
        binding.door = FakeDoor(log = binding.log)
        assertTrue(connection.find() is Found.Ready)
        assertEquals(listOf("bind", "version", "unbind", "bind", "version"), binding.log)
    }

    @Test
    fun `a companion that will not say its version is not used`() = runTest {
        binding.door = FakeDoor({ throw SecurityException("Not for you") }, binding.log)
        assertSame(Found.Unreachable, connection.find())
        assertEquals(1, binding.unbound)
    }

    @Test
    fun `one connection serves the requests that follow, without asking Android again`() = runTest {
        val first = connection.find() as Found.Ready
        val second = connection.find() as Found.Ready
        assertSame(first.port, second.port)
        assertEquals(listOf("bind", "version"), binding.log)
    }

    // No connection

    @Test
    fun `when Android gives no connection, or the service gives nothing, it says so and holds nothing`() = runTest {
        binding.gives = false
        assertSame(Found.Unreachable, connection.find())
        assertEquals(1, binding.unbound)
        binding.gives = true
        binding.door = null
        assertSame(Found.Unreachable, connection.find())
        assertEquals(2, binding.unbound)
    }

    @Test
    fun `a companion that never connects is waited for only so long`() = runTest {
        binding.answers = false
        val found = async { connection.find() }
        advanceUntilIdle()
        assertSame(Found.Unreachable, found.await())
        assertTrue(testScheduler.currentTime >= CompanionConnection.CONNECT_MILLIS)
        assertEquals(1, binding.unbound)
    }

    // A connection that was lost

    @Test
    fun `after the companion stopped or was updated, the next request connects again and asks its version again`() = runTest {
        val first = connection.find() as Found.Ready
        // Android says the other side is gone. What comes back under that name may be another version.
        binding.links.single().gone()
        assertEquals(1, binding.unbound)
        binding.door = FakeDoor({ ConnectionsDoor.VERSION + 1 }, binding.log)
        assertSame(Found.OtherVersion, connection.find())
        binding.door = FakeDoor(log = binding.log)
        val again = connection.find() as Found.Ready
        assertNotSame(first.port, again.port)
        assertEquals(3, binding.asked.size)
    }

    @Test
    fun `a late word from a connection that was given up changes nothing`() = runTest {
        connection.find()
        val old = binding.links.single()
        old.gone()
        val now = connection.find() as Found.Ready
        // The old connection's end arrives once more.
        old.gone()
        assertSame(now.port, (connection.find() as Found.Ready).port)
        assertEquals(1, binding.unbound)
    }

    // Idle

    @Test
    fun `the connection is given up a while after the last request, and not while one is under way`() = runTest {
        connection.find()
        connection.find()
        connection.done()
        assertEquals(null, timer.waiting)
        connection.done()
        assertEquals(CompanionConnection.IDLE_MILLIS, timer.millis)
        // A request that starts in the meantime keeps it.
        connection.find()
        assertEquals(null, timer.waiting)
        connection.done()
        timer.waiting!!.invoke()
        assertEquals(1, binding.unbound)
        // And the next request connects again.
        assertTrue(connection.find() is Found.Ready)
        assertEquals(2, binding.asked.size)
    }
}
