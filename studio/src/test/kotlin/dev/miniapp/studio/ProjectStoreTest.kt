package dev.miniapp.studio

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var time = 0L
    private fun open() = ProjectStore(folder.root) { ++time }
    private val key = ProjectStore.newKey()

    @Test
    fun `unsent words and photos survive a restart`() = runTest {
        val store = open()
        val photo = store.addPhoto(key, byteArrayOf(1, 2))
        store.update(key) { it.copy(draft = Draft("My year", listOf(photo))) }

        val again = open()
        assertEquals(Draft("My year", listOf(photo)), again.read(key).draft)
        assertArrayEquals(byteArrayOf(1, 2), again.photo(key, photo).readBytes())
        assertEquals("Not sent yet", again.read(key).status)
    }

    @Test
    fun `an empty project leaves nothing behind`() = runTest {
        val store = open()
        store.update(key) { it.copy(draft = Draft("My")) }
        assertEquals(1, store.all.first().size)
        store.update(key) { it.copy(draft = Draft("")) }
        assertEquals(0, store.all.first().size)
        assertFalse(File(folder.root, key).exists())
    }

    @Test
    fun `a chat that was opened and never written in is not kept`() = runTest {
        val store = open()
        // Opening a chat reads it, and leaving it saves its empty message field.
        store.read(key)
        store.update(key) { it.copy(draft = it.draft.copy(text = "  ")) }
        assertEquals(0, store.all.first().size)
        assertEquals(0, open().all.first().size)
        assertFalse(File(folder.root, key).exists())
    }

    @Test
    fun `a removed chat is gone from the phone and work that still follows it does not bring it back`() = runTest {
        val store = open()
        val other = ProjectStore.newKey()
        val photo = store.addPhoto(key, byteArrayOf(1))
        store.update(key) {
            it.copy(
                serverId = "p_1",
                firstWords = "My year",
                draft = Draft("More", listOf(photo)),
                installed = InstalledApp("a.b", "Year", 1),
            )
        }
        store.update(other) { it.copy(draft = Draft("Another")) }

        store.remove(key)
        assertEquals(listOf(other), store.all.first().map { it.key })
        assertFalse(File(folder.root, key).exists())
        // The builder's next event, or the last words of the message field, arrive after it.
        store.update(key) { it.copy(lastEventId = 7, draft = Draft("Late")) }
        store.file(key, "f_" + "c".repeat(32)) { byteArrayOf(5) }
        assertEquals(listOf(other), store.all.first().map { it.key })
        assertFalse(File(folder.root, key).exists())
        assertEquals(listOf(other), open().all.first().map { it.key })
    }

    @Test
    fun `whoever is cancelled while a change is written leaves the same in memory as on the phone`() = runTest {
        val store = open()
        store.update(key) { it.copy(serverId = "p_1", firstWords = "Before") }
        lateinit var writer: Job
        // Read only when the project is turned into text for its file, so the writer is cancelled in the middle of it.
        val cancels = object : AbstractSet<Int>() {
            override val size = 1
            override fun iterator(): Iterator<Int> {
                writer.cancel()
                return listOf(1).iterator()
            }
        }
        writer = launch(start = CoroutineStart.LAZY) {
            store.update(key) { it.copy(firstWords = "After", approved = cancels) }
        }
        writer.join()

        assertTrue(writer.isCancelled)
        assertEquals("After", open().read(key).firstWords)
        assertEquals("After", store.read(key).firstWords)
    }

    @Test
    fun `whoever is cancelled while a chat is removed leaves the same in memory as on the phone`() = runTest {
        val store = open()
        store.update(key) { it.copy(serverId = "p_1", firstWords = "My year") }
        val remover = launch(start = CoroutineStart.UNDISPATCHED) { store.remove(key) }
        remover.cancelAndJoin()

        // It was either too late to stop it, or nothing of it was done. Then the chat is there and can still change.
        val there = File(folder.root, key).exists()
        assertEquals(there, store.all.first().isNotEmpty())
        if (there) assertEquals("More", store.update(key) { it.copy(firstWords = "More") }.firstWords)
    }

    @Test
    fun `the newest change comes first and a damaged project hides only itself`() = runTest {
        val store = open()
        val other = ProjectStore.newKey()
        for (project in listOf(key, other, key)) store.update(project) { it.copy(draft = Draft(it.draft.text + "a")) }
        assertEquals(listOf(key, other), store.all.first().map { it.key })

        File(folder.root, "$other/project.json").writeText("{")
        assertEquals(listOf(key), open().all.first().map { it.key })
        assertTrue(File(folder.root, other).exists())
    }

    @Test
    fun `names from outside can't reach other folders`() = runTest {
        val store = open()
        assertThrows(IllegalArgumentException::class.java) { store.photo(key, "../../platform.db") }
        assertThrows(IllegalArgumentException::class.java) { store.photo("..", "a.jpg") }
        val problem = runCatching { store.file(key, "../secret") { ByteArray(0) } }.exceptionOrNull()
        assertTrue(problem is IllegalArgumentException)
    }

    @Test
    fun `a picture wanted large and small at the same time is loaded once`() = runTest {
        val store = open()
        val id = "f_" + "b".repeat(32)
        var loads = 0
        val arrives = CompletableDeferred<Unit>()
        val both =
            List(2) {
                async(UnconfinedTestDispatcher(testScheduler)) {
                    store.file(key, id) {
                        loads++
                        arrives.await()
                        byteArrayOf(5)
                    }
                }
            }
        // Both have looked for the kept file by now.
        withContext(Dispatchers.Default) { delay(100) }
        arrives.complete(Unit)
        for (bytes in both.awaitAll()) assertArrayEquals(byteArrayOf(5), bytes)
        assertEquals(1, loads)
    }

    @Test
    fun `a file is loaded once`() = runTest {
        var loads = 0
        val id = "f_" + "a".repeat(32)
        repeat(2) {
            open().file(key, id) {
                loads++
                byteArrayOf(5)
            }
        }
        assertEquals(1, loads)
    }
}
