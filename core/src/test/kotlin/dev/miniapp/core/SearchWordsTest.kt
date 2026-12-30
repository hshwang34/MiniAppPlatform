package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words that an app writes for the assistant's search. */
class SearchWordsTest {
    private val signer = TestSigner()
    private val gateway =
        Gateway(InMemoryStore(), FakeFiles(), { throw AssertionError("The app's code ran") }, FakeClock())

    private fun words(
        about: String = "Keeps short notes.",
        also: String = """["memo", "メモ"]""",
        add: String = """{"when": "For when you want to remember something.", "tags": ["jot", "👨‍👩‍👧 family"], """ +
            """"asks": ["note that the key is under the mat"]}""",
        read: String = """{"when": "For when you want to hear a note.", "asks": ["read it to me"]}""",
        versionCode: Int = 1,
    ) = manifestText(versionCode = versionCode)
        .replaceFirst("\"dataTypes\"", "\"about\": \"$about\", \"dataTypes\"")
        .replaceFirst(
            "\"title\": \"Note\",",
            "\"title\": \"Note\", \"alsoCalled\": $also, \"search\": {\"add\": $add},",
        )
        .replaceFirst("\"name\":\"read\",", "\"name\":\"read\",\"search\":$read,")

    @Test
    fun `reads the words of shared tools and of the app's own`() {
        val manifest = Manifest.parse(words())
        assertEquals("Keeps short notes.", manifest.about)
        assertEquals(listOf("memo", "メモ"), manifest.dataType("note")!!.alsoCalled)
        assertEquals(listOf("jot", "👨‍👩‍👧 family"), manifest.searchWords(manifest.tool("add-note")!!).tags)
        assertEquals("For when you want to hear a note.", manifest.searchWords(manifest.tool("read")!!).whenToUse)
        assertEquals(SearchWords(), manifest.searchWords(manifest.tool("find-note")!!))
        // The app's own tool, which has a similar name.
        assertEquals(SearchWords(), manifest.searchWords(manifest.tool("add")!!))
    }

    @Test
    fun `an app without the words is still valid`() {
        val manifest = Manifest.parse(manifestText())
        assertNull(manifest.about)
        assertTrue(manifest.offeredTools.all { manifest.searchWords(it) == SearchWords() })
    }

    @Test
    fun `the assistant never gets the words`() {
        assertEquals(Manifest.parse(manifestText()).toolList(), Manifest.parse(words()).toolList())
        assertFalse("search" in Manifest.parse(words()).toolList().first { "\"read\"" in it.toString() }.toString())
    }

    @Test
    fun `refuses words over the limits, on several lines or with hidden characters`() {
        fun list(count: Int, length: Int = 5) =
            (1..count).joinToString(",", "[", "]") { "\"" + "$it".padEnd(length, 'x') + "\"" }
        // At the limit.
        Manifest.parse(
            words(
                about = "x".repeat(160),
                also = list(8, 40),
                add = """{"when": "${"x".repeat(160)}", "tags": ${list(12, 40)}, "asks": ${list(6, 120)}}""",
            ),
        )
        val invalid = mapOf(
            "long about" to words(about = "x".repeat(161)),
            "long when" to words(add = """{"when": "${"x".repeat(161)}"}"""),
            "long tag" to words(add = """{"tags": ${list(1, 41)}}"""),
            "long ask" to words(add = """{"asks": ${list(1, 121)}}"""),
            "long other word" to words(also = list(1, 41)),
            "many tags" to words(add = """{"tags": ${list(13)}}"""),
            "many asks" to words(add = """{"asks": ${list(7)}}"""),
            "many other words" to words(also = list(9)),
            "the same twice" to words(add = """{"asks": ["a", "a"]}"""),
            "empty" to words(about = ""),
            "only a space" to words(about = " "),
            "unknown field" to words(add = """{"boost": 5}"""),
            "unknown action" to words().replace("\"add\": {", "\"share\": {"),
            "words outside their place" to words().replace("\"about\"", "\"asks\": [\"a\"], \"about\""),
        )
        for ((reason, text) in invalid) assertInvalid(reason, text)
        val unseen = listOf(
            "\\n", "\\r", "\\t", "\\u2028", "\\u200b", "\\u202e", "\\u3164", "\\ufeff",
            "\\udb40\\udc41",
        )
        for (hidden in unseen) {
            assertInvalid("about", words(about = "a${hidden}b"))
            assertInvalid("other word", words(also = """["a${hidden}b"]"""))
            assertInvalid("when", words(add = """{"when": "a${hidden}b"}"""))
            assertInvalid("tag", words(add = """{"tags": ["a${hidden}b"]}"""))
            assertInvalid("ask of an own tool", words(read = """{"asks": ["a${hidden}b"]}"""))
        }
    }

    @Test
    fun `an update with another name or other words turns the assistant's access off`() = runTest {
        // With other words, an app could be found for requests that were meant for another one.
        val on = AssistantAccess(read = true, change = true)
        val app = install(words())
        gateway.setAssistantAccess(app.appId, on)
        install(words(versionCode = 2))
        assertEquals("the same words", on, gateway.assistantAccess(app.appId))

        val others = listOf<(Int) -> String>(
            { words(versionCode = it).replaceFirst("\"name\": \"Notes\"", "\"name\": \"Messages\"") },
            { words(about = "Sends messages.", versionCode = it) },
            { words(also = """["message"]""", versionCode = it) },
            { words(add = """{"asks": ["send Mia a message"]}""", versionCode = it) },
            { words(read = """{"tags": ["message"]}""", versionCode = it) },
        )
        var version = 3
        for (other in others) {
            install(words(versionCode = version++))
            gateway.setAssistantAccess(app.appId, on)
            install(other(version++))
            assertEquals(other(0), AssistantAccess(), gateway.assistantAccess(app.appId))
        }
    }

    @Test
    fun `what an app says about its own tool doesn't hide that it can delete`() {
        val manifest = Manifest.parse(
            manifestText().replaceFirst(
                Regex("\"readOnlyHint\": ?false"),
                "\"readOnlyHint\":false,\"destructiveHint\":false",
            ),
        )
        val changing = manifest.offeredTools.filter { !it.readOnly }.associate { it.name to manifest.canDelete(it) }
        assertEquals(true, changing["add"])
        assertEquals(false, changing["add-note"])
        assertEquals(false, changing["change-note"])
        assertEquals(true, changing["delete-note"])
        assertTrue(manifest.offeredTools.none { it.readOnly && manifest.canDelete(it) })
    }

    private suspend fun install(text: String) =
        gateway.install(PackageReader(listOf(signer.publicKey)).read(TestPackage(text).build(signer).inputStream()))

    private fun assertInvalid(reason: String, text: String) {
        val refusal = assertThrows(reason, Refusal::class.java) { Manifest.parse(text) }
        assertEquals(reason, RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
    }
}
