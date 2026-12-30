package dev.miniapp.harness.search

import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.harness.Call
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.Turn
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The search over apps that are really installed in the gateway. */
class ToolSearchTest {
    @get:Rule val folder = TemporaryFolder()
    private val signer = TestSigner()
    private val gateway =
        Gateway(InMemoryStore(), FakeFiles(), { throw AssertionError("The app's code ran") }, FakeClock())
    private val tools = GatewayTools(gateway, { true }) { _, _ -> }
    private val both = AssistantAccess(read = true, change = true)

    /** Knows that a stroll is a walk. The last number is what all texts share. */
    private class Meanings(override val name: String = "test") : Embedder {
        val asked = mutableListOf<String>()
        var broken = false
        private val topics =
            listOf(listOf("walk", "stroll"), listOf("tea", "sencha"), listOf("find", "show"), listOf("add", "save"))

        override suspend fun embed(texts: List<String>, kind: Kind): List<FloatArray> {
            if (broken) throw IllegalStateException("The model is gone")
            asked += texts
            return texts.map { text ->
                FloatArray(5) { i -> if (i == 4) 1f else if (topics[i].any { it in text.lowercase() }) 1f else 0.1f }
            }
        }
    }

    private val model = Meanings()
    private var loaded: Embedder? = model
    private val vectors = InMemoryVectors()
    private val average = floatArrayOf(0.1f, 0.1f, 0.1f, 0.1f, 1f)
    private val search = ToolSearch(tools, { loaded }, vectors, average)

    private fun manifest(app: String, type: String, words: String, code: Int) =
        """{"formatVersion": 1, "id": "dev.miniapp.$app",
        "name": "${app.replaceFirstChar { it.uppercase() }}", "version": "1.0", "versionCode": $code,
        "access": [{"capability": "records", "reason": "Saves them."}], "tools": [], "dataTypes": [{"name": "${type.lowercase()}", "title": "$type",
        $words "schema": {"type": "object", "properties": {"note": {"type": "string", "title": "Note", "maxLength": 100}},
        "required": ["note"], "additionalProperties": false}}]}"""

    private suspend fun install(
        app: String,
        type: String,
        words: String = "",
        code: Int = 1,
        access: AssistantAccess? = both,
    ): InstalledApp = gateway.install(
        PackageReader(listOf(signer.publicKey)).read(
            TestPackage(manifest(app, type, words, code)).build(signer).inputStream(),
        ),
    )
        .also { if (access != null) gateway.setAssistantAccess(it.appId, access) }

    @Test fun `an app without search words is found by its titles`() = runTest {
        install("steps", "Walk")
        install("cups", "Tea")
        loaded = null
        assertEquals("cups/delete-tea", search.rank("remove that tea").first())
        assertEquals("steps/add-walk", search.rank("save a new walk").first())
        // What the model gets ends with undo, and holds only the tools for what was asked.
        assertEquals(
            listOf("cups/change-tea", "assistant/undo_last"),
            search.find("Cups: correct the tea", emptyList()).map { it.name },
        )
    }

    @Test fun `search words find a tool and the model never sees them`() = runTest {
        install("steps", "Walk", """"search": {"add": {"tags": ["wandered"], "asks": ["the dog dragged me out"]}},""")
        install("cups", "Tea", """"alsoCalled": ["infusion"],""")
        loaded = null
        assertEquals(listOf("steps/add-walk"), search.rank("wandered around"))
        assertEquals(listOf("steps/add-walk"), search.rank("dog"))
        assertTrue(search.rank("infusions").all { it.startsWith("cups/") })
        val found = search.find("wandered", emptyList())
        assertFalse(listOf("wandered", "dragged").any { it in found.toString() })
    }

    @Test fun `a tool that the assistant may not use never appears`() = runTest {
        val walks = install("steps", "Walk")
        install("cups", "Tea")
        suspend fun walkTools(): Set<String> {
            assertTrue(search.learn())
            val ranked = search.rank("Steps: add, find, change or delete a walk") + search.rank(
                "a stroll",
                listOf(used("steps/add-walk")),
            )
            val listed = search.find("Steps: walk", emptyList()).map { it.name }
            assertTrue(ranked.containsAll(listed - "assistant/undo_last"))
            return ranked.filter { it.startsWith("steps/") }.toSet()
        }
        assertEquals(setOf("steps/find-walk", "steps/add-walk", "steps/change-walk", "steps/delete-walk"), walkTools())
        gateway.setAssistantAccess(walks.appId, AssistantAccess(read = true))
        assertEquals(setOf("steps/find-walk"), walkTools())
        gateway.setAssistantAccess(walks.appId, AssistantAccess(change = true))
        assertEquals(setOf("steps/add-walk"), walkTools())
        gateway.setAssistantAccess(walks.appId, AssistantAccess())
        assertEquals(emptySet<String>(), walkTools())
        // Without the vectors too, and at once.
        gateway.setAssistantAccess(walks.appId, both)
        assertTrue(search.rank("walk").isNotEmpty())
        gateway.setAssistantAccess(walks.appId, AssistantAccess())
        loaded = null
        assertEquals(emptyList<String>(), search.rank("walk"))
    }

    @Test fun `meaning finds what shares no word, once the vectors are there`() = runTest {
        install("steps", "Walk")
        install("cups", "Tea")
        assertEquals(emptyList<String>(), search.rank("went for a stroll"))
        assertTrue(search.learn())
        assertTrue(search.rank("went for a stroll").first().startsWith("steps/"))
        assertEquals(8, search.rank("went for a stroll").size)
    }

    @Test fun `only new texts are computed, and those of an app that left are forgotten`() = runTest {
        val walks = install("steps", "Walk")
        assertTrue(search.learn())
        assertEquals(5, model.asked.size) // four tools and the app
        model.asked.clear()

        install("cups", "Tea")
        assertTrue(search.learn())
        assertTrue(model.asked.size == 5 && model.asked.all { "Tea" in it || "Cups" in it })
        model.asked.clear()

        // Changed words turn the access off. Allowed again, only they are new.
        install(
            "steps",
            "Walk",
            """"search": {"add": {"when": "For when you were out.", "asks": ["been out"]}},""",
            code = 2,
            access = null,
        )
        assertEquals(AssistantAccess(), gateway.assistantAccess(walks.appId))
        gateway.setAssistantAccess(walks.appId, AssistantAccess(read = true, change = true))
        assertTrue(search.learn())
        assertEquals(setOf("For when you were out.", "been out"), model.asked.toSet())
        model.asked.clear()

        // The platform can't remove an app yet. An app without access leaves the search in the same way.
        gateway.setAssistantAccess(walks.appId, AssistantAccess())
        assertTrue(search.learn())
        assertEquals(emptyList<String>(), model.asked)
        val gone = VectorStore.key("test", "been out", Kind.QUERY)
        assertEquals(emptyMap<String, FloatArray>(), vectors.get(setOf(gone)))
    }

    @Test fun `without a working model the words still count`() = runTest {
        install("steps", "Walk")
        loaded = null
        assertFalse(search.learn())
        val byWords = search.rank("a walk")
        assertTrue(byWords.isNotEmpty())

        loaded = model
        assertTrue(search.learn())
        model.broken = true
        assertEquals(byWords, search.rank("a walk"))
        install("cups", "Tea")
        try {
            search.learn()
            fail("The caller has to know")
        } catch (_: IllegalStateException) {
        }
        assertTrue(search.rank("tea").first().startsWith("cups/"))

        // Another model can't use these vectors.
        loaded = object : Embedder {
            override val name = "short"
            override suspend fun embed(texts: List<String>, kind: Kind) = texts.map { floatArrayOf(1f) }
        }
        assertEquals(byWords, search.rank("a walk"))
    }

    @Test fun `stopping a request isn't taken for a broken model`() = runTest {
        install("steps", "Walk")
        assertTrue(search.learn())
        val waiting = CompletableDeferred<Unit>()
        loaded = object : Embedder {
            override val name = "test"
            override suspend fun embed(texts: List<String>, kind: Kind): List<FloatArray> {
                waiting.complete(Unit)
                awaitCancellation()
            }
        }
        var answered = false
        val request = launch {
            search.rank("a walk")
            answered = true
        }
        waiting.await()
        request.cancelAndJoin()
        assertFalse(answered)
    }

    @Test fun `the conversation gives a head start`() = runTest {
        install("steps", "Walk")
        install("cups", "Tea")
        loaded = null
        assertEquals(emptyList<String>(), search.rank("and another one"))
        val before = listOf(Turn.Person("I had one"), used("cups/add-tea"), Turn.Assistant("Saved."))
        assertEquals("cups/add-tea", search.rank("and another one", before).first())
    }

    @Test fun `vectors in a file are there again, also after a write that was cut off`() = runTest {
        val file = File(folder.root, "vectors")
        fun key(n: Int) = VectorStore.key("m", "$n", Kind.DOCUMENT)
        val keys = (1..3).map(::key).toSet()
        FileVectors(file).run {
            put(mapOf(key(1) to floatArrayOf(1f, -2.5f), key(2) to floatArrayOf(3f, 4f)))
            put(mapOf(key(3) to floatArrayOf(5f, 6f)))
        }
        val whole = file.length()
        val again = FileVectors(file)
        assertEquals(keys, again.get(keys).keys)
        assertArrayEquals(floatArrayOf(1f, -2.5f), again.get(keys).getValue(key(1)), 0f)
        again.keepOnly(setOf(key(1), key(3)))
        assertTrue(file.length() < whole)

        file.appendBytes(ByteArray(7))
        FileVectors(file).run {
            assertEquals(setOf(key(1), key(3)), get(keys).keys)
            put(mapOf(key(2) to floatArrayOf(7f, 8f)))
        }
        assertArrayEquals(floatArrayOf(7f, 8f), FileVectors(file).get(keys).getValue(key(2)), 0f)

        file.writeText("something else")
        assertEquals(emptyMap<String, FloatArray>(), FileVectors(file).get(keys))
        // Another model has vectors of another length.
        FileVectors(file).run {
            put(mapOf(key(1) to floatArrayOf(1f)))
            put(mapOf(key(2) to floatArrayOf(1f, 2f)))
        }
        assertEquals(setOf(key(2)), FileVectors(file).get(keys).keys)
    }

    @Test fun `the average that ships has the length of the model's vectors`() {
        val average = ToolSearch.lfm25RequestAverage()
        assertEquals(1024, average.size)
        assertTrue(average.all(Float::isFinite) && average.any { it != 0f })
    }

    private fun used(tool: String) = Turn.Used(Call(tool, JsonObject(emptyMap())), null)
}
