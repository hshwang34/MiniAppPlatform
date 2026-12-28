package dev.miniapp.platform.connections

import dev.miniapp.assistant.door.Door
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
 * How the main process reaches the online one when it asks for something outside: which class it binds to, and what a
 * lost connection leaves behind.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CompanionConnectionTest {
    private class FakeDoor : ConnectionsPort {
        override fun call(requestId: String, request: String, reply: (String?) -> Unit) = Unit
        override fun get(requestId: String, request: String, reply: (String?) -> Unit) = Unit
        override fun cancel(requestId: String) = Unit
    }

    /** Android, as far as binding goes. It connects at once to [door], unless told otherwise. */
    private class FakeBinding : CompanionBinding {
        var door: FakeDoor? = FakeDoor()
        var gives = true
        var answers = true
        val asked = mutableListOf<Pair<String, String>>()
        val links = mutableListOf<CompanionBinding.Link>()
        var unbound = 0

        override fun bind(packageName: String, className: String, link: CompanionBinding.Link): Boolean {
            asked += packageName to className
            links += link
            if (gives && answers) link.connected(door)
            return gives
        }

        override fun unbind(link: CompanionBinding.Link) {
            unbound++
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

    private val binding = FakeBinding()
    private val timer = FakeTimer()
    private val connection = CompanionConnection(binding, timer)

    // The named class

    @Test
    fun `only the one named class in our own package is asked for`() = runTest {
        connection.find()
        assertEquals(listOf(Door.PACKAGE to ConnectionsDoor.SERVICE_CLASS), binding.asked)
        assertEquals("dev.miniapp.companion.connections.ConnectionsService", ConnectionsDoor.SERVICE_CLASS)
    }

    @Test
    fun `one connection serves the requests that follow, without asking Android again`() = runTest {
        val first = connection.find() as Found.Ready
        val second = connection.find() as Found.Ready
        assertSame(first.port, second.port)
        assertEquals(1, binding.asked.size)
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
    fun `an online part that never connects is waited for only so long`() = runTest {
        binding.answers = false
        val found = async { connection.find() }
        advanceUntilIdle()
        assertSame(Found.Unreachable, found.await())
        assertTrue(testScheduler.currentTime >= CompanionConnection.CONNECT_MILLIS)
        assertEquals(1, binding.unbound)
    }

    // A connection that was lost

    @Test
    fun `after the online process stopped, the next request connects again`() = runTest {
        val first = connection.find() as Found.Ready
        // Android says the other side is gone.
        binding.links.single().gone()
        assertEquals(1, binding.unbound)
        binding.door = FakeDoor()
        val again = connection.find() as Found.Ready
        assertNotSame(first.port, again.port)
        assertEquals(2, binding.asked.size)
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
