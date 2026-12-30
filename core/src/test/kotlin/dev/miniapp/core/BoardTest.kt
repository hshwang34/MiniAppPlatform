package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class BoardTest {
    private val clock = FakeClock()
    private val signer = TestSigner()
    private val store = InMemoryStore()
    private val gateway = Gateway(store, FakeFiles(), { JsonObject(emptyMap()) }, clock)

    @Test
    fun `the first app is wide and later ones follow it in the order they came`() = runTest {
        for (id in listOf("c", "a", "b")) install(id)
        assertEquals(listOf("c" to TileSize.WIDE, "a" to TileSize.SMALL, "b" to TileSize.SMALL), board())
    }

    @Test
    fun `an update keeps the tile's place and size`() = runTest {
        install("b")
        install("a")
        clock.advance(1_000)
        install("b", versionCode = 2)
        assertEquals(listOf("b" to TileSize.WIDE, "a" to TileSize.SMALL), board())
    }

    @Test
    fun `apps from before the board existed are shown, and stay put when another arrives`() = runTest {
        store.transaction { tx -> for (id in listOf("m", "n")) tx.putApp(app(id)) }
        assertEquals(listOf("m" to TileSize.WIDE, "n" to TileSize.SMALL), board())
        install("a")
        assertEquals(listOf("m" to TileSize.WIDE, "n" to TileSize.SMALL, "a" to TileSize.SMALL), board())
    }

    @Test
    fun `a chosen order and size are kept, and a tile without an app is left out`() {
        val saved = listOf(Tile("b", TileSize.SMALL), Tile("gone", TileSize.WIDE), Tile("a", TileSize.WIDE))
        val expected = listOf(Tile("b", TileSize.SMALL), Tile("a", TileSize.WIDE), Tile("c", TileSize.SMALL))
        assertEquals(expected, arrange(saved, listOf("a", "b", "c").map(::app)))
    }

    @Test
    fun `a tile moves to a place, and beyond an end means that end`() = runTest {
        for (id in listOf("a", "b", "c")) install(id)
        suspend fun moved(name: String, to: Int): String {
            gateway.moveTile(idOf(name), to)
            return board().joinToString("") { it.first }
        }
        assertEquals("bac", moved("a", 1))
        assertEquals("bac", moved("a", 1))
        assertEquals("cba", moved("c", 0))
        assertEquals("cab", moved("b", 99))
        assertEquals("bca", moved("b", -5))
        // Sizes go along with their tiles.
        assertEquals(listOf("b" to TileSize.SMALL, "c" to TileSize.SMALL, "a" to TileSize.WIDE), board())
    }

    @Test
    fun `a new size changes one tile and no place`() = runTest {
        for (id in listOf("a", "b", "c")) install(id)
        gateway.resizeTile(idOf("b"), TileSize.WIDE)
        gateway.resizeTile(idOf("a"), TileSize.SMALL)
        assertEquals(listOf("a" to TileSize.SMALL, "b" to TileSize.WIDE, "c" to TileSize.SMALL), board())
    }

    @Test
    fun `an app installed between two steps keeps its tile`() = runTest {
        for (id in listOf("a", "b")) install(id)
        gateway.moveTile(idOf("b"), 0)
        install("c")
        gateway.moveTile(idOf("a"), 0)
        assertEquals(listOf("a", "b", "c"), board().map { it.first })
    }

    @Test
    fun `an unknown app changes nothing`() = runTest {
        install("a")
        val before = store.read { it.tiles() }
        for (change in listOf<suspend () -> Unit>(
            { gateway.moveTile("x", 0) },
            { gateway.resizeTile("x", TileSize.SMALL) },
        )) {
            try {
                change()
                fail("Expected a refusal")
            } catch (_: Refusal) {
                // Expected.
            }
        }
        assertEquals(before, store.read { it.tiles() })
    }

    @Test
    fun `rows keep the order, and a tile is never wider than the board`() {
        val sizes = listOf(TileSize.WIDE, TileSize.SMALL, TileSize.WIDE, TileSize.SMALL, TileSize.SMALL)
        val board = sizes.mapIndexed { i, size -> BoardApp(app("$i"), size, 0) }
        fun rows(columns: Int) = board.rows(columns).map { row -> row.joinToString("") { it.app.appId } }
        assertEquals(listOf("0", "1", "2", "34"), rows(4))
        assertEquals(listOf("0", "1", "2", "3", "4"), rows(2))
        assertEquals(listOf("01", "23", "4"), rows(6))
        assertEquals(emptyList<String>(), emptyList<BoardApp>().rows(4))
    }

    private suspend fun install(name: String, versionCode: Int = 1) {
        val bytes = TestPackage(manifestText("dev.miniapp.$name", name, versionCode)).build(signer)
        gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
    }

    private fun app(id: String) = InstalledApp(id, "dev.miniapp.$id", id, "1", 1, "r1", "s", "{}", 0)

    private suspend fun idOf(name: String) = gateway.apps().single { it.name == name }.appId

    private suspend fun board() = gateway.board().map { it.app.name to it.size }
}
