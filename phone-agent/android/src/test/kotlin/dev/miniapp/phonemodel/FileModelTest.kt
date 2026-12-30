package dev.miniapp.phonemodel

import dev.miniapp.harness.Prompt
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Loading, waiting, stopping and freeing, with real threads and a made-up model. */
class FileModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = modelFile("a model")
    private val opened = CopyOnWriteArrayList<FakeLoaded>()

    private class FakeLoaded : Loaded {
        val prompts = CopyOnWriteArrayList<String>()
        val atOnce = AtomicInteger()
        var most = 0
        @Volatile var closed = false
        @Volatile var stopped = false

        override fun answer(prompt: Prompt): String {
            check(!closed) { "It is closed." }
            most = maxOf(most, atOnce.incrementAndGet())
            prompts += prompt.system
            // The first call to stop comes too early on purpose.
            stopped = false
            while (prompt.system == "endless" && !stopped) Thread.sleep(5)
            Thread.sleep(5)
            atOnce.decrementAndGet()
            check(!stopped) { "It was stopped." }
            return "answer to ${prompt.system}"
        }

        override fun stop() { stopped = true }
        override fun close() {
            assertEquals("closed under a running answer", 0, atOnce.get())
            closed = true
        }
    }

    private fun prompt(text: String) =
        Prompt(text, JsonArray(emptyList()), JsonArray(emptyList()), JsonObject(emptyMap()), think = false)

    private fun model(idleMillis: Long = 60_000, open: () -> Loaded = { FakeLoaded().also(opened::add) }): FileModel {
        ModelFiles(folder.root).path(file).writeText("a model")
        return FileModel(ModelFiles(folder.root), file, scope, idleMillis) { open() }
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(5) }

    @After fun end() = scope.cancel()

    @Test fun `it is loaded on first use, once, and answers one prompt at a time`() = runBlocking {
        val model = model()
        assertFalse(model.isLoaded)
        val answers = (1..5).map { async(Dispatchers.Default) { model.generate(prompt("$it")) } }.awaitAll()
        assertEquals((1..5).map { "answer to $it" }, answers)
        assertTrue(model.isLoaded)
        assertEquals(1, opened.single().most)
    }

    @Test fun `a request that is cancelled stops the model, and the next one works`() = runBlocking {
        val model = model()
        val asked = launch(Dispatchers.Default) { model.generate(prompt("endless")) }
        until { opened.isNotEmpty() && "endless" in opened.single().prompts }
        withTimeout(5_000) { asked.cancelAndJoin() }
        assertEquals("answer to next", model.generate(prompt("next")))
        assertEquals(1, opened.size)
    }

    @Test fun `it is freed after a while without prompts, and loaded again when needed`() = runBlocking {
        val model = model(idleMillis = 50)
        model.generate(prompt("one"))
        until { opened.single().closed }
        assertFalse(model.isLoaded)
        model.generate(prompt("two"))
        assertEquals(2, opened.size)
    }

    @Test fun `when Android needs the memory, it is freed after the prompt under way`() = runBlocking {
        val model = model()
        val asked = launch(Dispatchers.Default) { runCatching { model.generate(prompt("endless")) } }
        until { opened.isNotEmpty() && "endless" in opened.single().prompts }
        model.letGo()
        delay(50)
        assertFalse(opened.single().closed)
        opened.single().stop()
        asked.join()
        until { opened.single().closed }
        assertFalse(model.isLoaded)
    }

    @Test fun `leaving while it loads keeps the loaded model for the next one`() = runBlocking {
        val mayOpen = CountDownLatch(1)
        val model = model {
            mayOpen.await()
            FakeLoaded().also(opened::add)
        }
        val asked = launch(Dispatchers.Default) { model.generate(prompt("one")) }
        until { model.state() == ModelState.LOADING }
        asked.cancel()
        mayOpen.countDown()
        asked.join()
        assertEquals(ModelState.READY, model.state())
        model.generate(prompt("two"))
        assertEquals(listOf("two"), opened.single().prompts)
    }

    @Test fun `what may only be used while it is loaded never loads itself`() = runBlocking {
        var loads = 0
        val kept = Kept(scope, 60_000) {
            loads++
            FakeLoaded()
        }
        assertTrue(runCatching { kept.use(mayLoad = false) { } }.exceptionOrNull() is IllegalStateException)
        assertEquals(0, loads)
        kept.use { }
        kept.use(mayLoad = false) { assertFalse(it.closed) }
        kept.free()
        assertFalse(kept.isLoaded)
        assertEquals(1, loads)
    }

    @Test fun `room is made before the model that answers is loaded`() = runBlocking {
        ModelFiles(folder.root).path(file).writeText("a model")
        val steps = mutableListOf<String>()
        val model =
            FileModel(ModelFiles(folder.root), file, scope, 60_000, makeRoom = {
                steps += "room"
            }) {
                steps += "open"
                FakeLoaded()
            }
        model.load()
        model.load()
        assertEquals(listOf("room", "open"), steps)
    }

    @Test fun `without a right file nothing is opened, and it works once the file is there`() = runBlocking {
        val model = model()
        val path = ModelFiles(folder.root).path(file)
        path.delete()
        assertEquals(ModelState.MISSING, (runCatching { model.load() }.exceptionOrNull() as NoModel).state)
        path.writeText("a modem")
        assertEquals(ModelState.DAMAGED, (runCatching { model.load() }.exceptionOrNull() as NoModel).state)
        assertTrue(opened.isEmpty())
        path.writeText("a model")
        path.setLastModified(5_000)
        model.load()
        assertTrue(model.isLoaded)
    }

    @Test fun `a failed start is an ordinary failure and can be tried again`() = runBlocking {
        var broken = true
        val model = model { if (broken) native { throw UnsatisfiedLinkError() } else FakeLoaded().also(opened::add) }
        assertTrue(runCatching { model.load() }.exceptionOrNull() is IllegalStateException)
        assertFalse(model.isLoaded)
        assertEquals(ModelState.READY, model.state())
        broken = false
        model.load()
        assertTrue(model.isLoaded)
    }
}
