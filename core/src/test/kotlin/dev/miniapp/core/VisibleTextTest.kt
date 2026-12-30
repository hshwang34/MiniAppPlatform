package dev.miniapp.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisibleTextTest {
    @Test
    fun `marks characters that hide or move text`() {
        assertEquals("a⟦U+000A⟧Number: 1", visibleText("a\nNumber: 1"))
        assertEquals("⟦U+202E⟧abc", visibleText("\u202Eabc"))
        val hidden = "\u0000\t\r\u0085\u00AD\u034F\u061C\u115F\u180E\u200B\u200E\u2028\u2060\u2066\u2800\u3164\uFEFF" +
            "\uFFA0\uFE01\uE000"
        for (c in hidden) assertEquals("a⟦U+%04X⟧b".format(c.code), visibleText("a${c}b"))
        assertEquals("⟦U+E0041⟧", visibleText(String(Character.toChars(0xE0041))))
        assertEquals("a lone half of a pair", "⟦U+D800⟧", visibleText("\uD800"))
    }

    @Test
    fun `text cannot imitate a code`() = assertNotEquals(visibleText("\u200B"), visibleText("⟦U+200B⟧"))

    @Test
    fun `keeps everyday text readable`() {
        val fine = listOf(
            "Walk 30 min, café (déjà vu)",
            "שלום עולם",
            "مرحبا بالعالم",
            "می\u200Cخواهم", // Persian needs the non-joiner.
            "क्\u200Dष", // Hindi can use the joiner.
            "日本語　テキスト",
            "👩\u200D👩\u200D👧 👩🏽\u200D🚀 ❤\uFE0F\u200D🔥 🏳\uFE0F\u200D🌈 1\uFE0F⃣ 🇰🇷",
            "🏴" + "gbeng".map { String(Character.toChars(0xE0000 + it.code)) }.joinToString("") +
                String(Character.toChars(0xE007F)),
        )
        for (text in fine) assertEquals(text, visibleText(text))
    }

    @Test
    fun `joiners are marked where nothing needs them`() {
        assertEquals("a⟦U+200D⟧b", visibleText("a\u200Db"))
        assertEquals("a⟦U+200C⟧", visibleText("a\u200C"))
        assertEquals("a⟦U+FE0F⟧", visibleText("a\uFE0F"))
        assertEquals("👩⟦U+200D⟧a", visibleText("👩\u200Da"))
    }

    @Test
    fun `a pile of marks is marked`() {
        val pile = visibleText("a" + "\u0301".repeat(30))
        assertTrue(pile, pile.endsWith("⟦U+0301⟧"))
    }

    @Test
    fun `a hidden change is visible`() {
        for ((before, after) in listOf(
            "a" to "a\u200B",
            "a b" to "a\u00A0b",
            "\u00E9" to "e\u0301",
            "❤" to "❤\uFE0F",
            "می\u200Cخواهم" to "میخواهم",
        )) {
            val (first, second) = visiblePair(before, after)
            assertTrue("$first / $second", "⟦" in first + second)
            assertNotEquals(first, second)
        }
    }

    @Test
    fun `a preview shows each field apart, with safe names and kinds`() {
        val change = RecordChange(
            ChangeKind.UPDATE,
            "1",
            "note",
            "Note",
            before = snapshot("a" to JsonPrimitive("1"), "same" to JsonPrimitive("x")),
            after = snapshot("a" to JsonPrimitive(1), "same" to JsonPrimitive("x"), "b\n" to JsonPrimitive("y")),
        )
        val fields = change.preview(null).fields
        assertEquals(listOf("a", "same", "b⟦U+000A⟧"), fields.map { it.name })
        assertEquals(listOf(true, false, true), fields.map { it.changed })
        assertEquals(ValueKind.TEXT, fields[0].before!!.kind)
        assertEquals(ValueKind.NUMBER, fields[0].after!!.kind)
        assertEquals(null, fields[2].before)
        assertFalse(fields.any { "\n" in it.name })
    }

    @Test
    fun `a preview shows the app's titles, made safe`() {
        fun names(vararg titles: Pair<String, String>): List<String> {
            val properties = titles.associate { (key, title) ->
                key to JsonObject(mapOf("type" to JsonPrimitive("string"), "title" to JsonPrimitive(title)))
            }
            val type = DataType("note", "Note", JsonObject(mapOf("properties" to JsonObject(properties))))
            val data = snapshot("a" to JsonPrimitive("1"), "b" to JsonPrimitive("2"))
            return RecordChange(ChangeKind.CREATE, "1", "note", "Note", after = data).preview(type)
                .fields.map { it.name }
        }
        assertEquals(listOf("First", "b"), names("a" to "First"))
        assertEquals(listOf("First⟦U+000A⟧", "⟦U+202E⟧Second"), names("a" to "First\n", "b" to "\u202ESecond"))
        assertEquals("a title that shows nothing", listOf("a", "b"), names("a" to "\u200B", "b" to " "))
        assertEquals("titles that look the same", listOf("a", "b"), names("a" to "Same", "b" to "same\u200B"))
        assertEquals("a title that is another key", listOf("a", "b"), names("a" to "b"))
    }

    private fun snapshot(vararg data: Pair<String, JsonPrimitive>) = Snapshot(1, 0, JsonObject(data.toMap()))
}
