package dev.miniapp.studio.connection

import dev.miniapp.studio.connection.BuilderEvent.DraftPart
import dev.miniapp.studio.connection.BuilderEvent.DraftScreen
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test for each rule in the contract's "Showing a draft safely" that is about numbers. */
class DraftsTest {
    private val picture = Picture("f_" + "1".repeat(32), 824, 1830, "A list")

    private fun part(id: String, x: Int, y: Int, width: Int, height: Int, leadsTo: String? = null) =
        DraftPart(id, x, y, width, height, leadsTo)

    private fun draft(vararg screens: DraftScreen) =
        BuilderEvent.Draft(1, Step.DESIGNING, "v1", null, "Plants", "Pots", screens.toList())

    private fun left(vararg parts: DraftPart) =
        draft(DraftScreen("one", "One", picture, parts.toList())).safe().screens.single().parts.map { it.id }

    private fun png(width: Int, height: Int, size: Int = 100) = ByteArray(size).also {
        ByteBuffer.wrap(it).putLong(PNG_SIGNATURE).putInt(13).put("IHDR".toByteArray()).putInt(width).putInt(height)
    }

    @Test
    fun `a part that reaches outside its picture is ignored`() {
        val fits = part("fits", 0, 0, 824, 1830)
        assertEquals(
            listOf("fits"),
            left(
                fits, part("wide", 1, 0, 824, 10), part("high", 0, 1830, 10, 1), part("before", -1, 0, 10, 10),
                part("above", 0, -5, 10, 10), part("empty", 5, 5, 0, 10), part("backwards", 50, 50, -10, 10),
                // Added together as plain integers, these would come out negative.
                part("huge", Int.MAX_VALUE, 0, Int.MAX_VALUE, 10), part("huge too", 0, 10, 10, Int.MAX_VALUE),
            ),
        )
    }

    @Test
    fun `a part that leads to a screen that isn't there is ignored`() {
        assertEquals(
            listOf("here", "nowhere"),
            left(part("here", 0, 0, 9, 9, "one"), part("gone", 0, 0, 9, 9, "two"), part("nowhere", 0, 0, 9, 9)),
        )
        // Also when that screen itself can't be shown.
        val huge = picture.copy(width = 1_649)
        val shown = draft(
            DraftScreen("one", "One", picture, listOf(part("door", 0, 0, 9, 9, "two"))),
            DraftScreen("two", "Two", huge),
        ).safe()
        assertEquals(listOf("one"), shown.screens.map { it.id })
        assertTrue(shown.screens.single().parts.isEmpty())
    }

    @Test
    fun `a small part inside a large one comes after it, so that a tap finds it`() {
        assertEquals(
            listOf("page", "row", "tick"),
            left(part("tick", 20, 20, 5, 5), part("page", 0, 0, 800, 1800), part("row", 10, 10, 700, 90)),
        )
    }

    @Test
    fun `there is no more than the contract allows`() {
        val many = List(100) { part("p$it", 0, 0, 5, 5) }
        val shown =
            draft(*Array(12) { DraftScreen("s$it", "S", picture, many) }).copy(ideas = List(9) { "Idea $it" }).safe()
        assertEquals(8, shown.screens.size)
        assertEquals(80, shown.screens.first().parts.size)
        assertEquals(3, shown.ideas.size)
    }

    @Test
    fun `two screens or parts with one name count once`() {
        val shown =
            draft(
                DraftScreen("one", "One", picture, listOf(part("a", 0, 0, 9, 9), part("a", 5, 5, 9, 9))),
                DraftScreen("one", "Other", picture),
            ).safe()
        assertEquals("One", shown.screens.single().title)
        assertEquals(1, shown.screens.single().parts.size)
    }

    @Test
    fun `a picture is checked before it is opened`() {
        assertTrue(picture.fits(png(824, 1830)))
        assertFalse("another size than announced", picture.fits(png(825, 1830)))
        assertFalse("far larger inside", picture.fits(png(60_000, 60_000)))
        assertFalse("too short", picture.fits(png(824, 1830).copyOf(20)))
        assertFalse("nothing", picture.fits(ByteArray(0)))
        assertFalse("too many bytes", picture.fits(png(824, 1830, 4 * 1024 * 1024 + 1)))
        for (other in listOf(
            "<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
            "<!doctype html><script></script>",
            "GIF89a",
        )) {
            assertFalse(other, picture.fits(other.padEnd(100).toByteArray()))
        }
        val jpeg = png(824, 1830).also { it[0] = 0xff.toByte() }
        assertFalse(picture.fits(jpeg))
    }

    @Test
    fun `a picture that is too large is never asked for`() {
        assertTrue(picture.copy(width = 1_648, height = 3_660).isUsable)
        for (wrong in listOf(
            picture.copy(width = 1_649),
            picture.copy(height = 3_661),
            picture.copy(width = 0),
            picture.copy(height = -1),
            picture.copy(fileId = "../project.json"),
        )) {
            assertFalse("$wrong", wrong.isUsable)
            assertFalse("$wrong", wrong.fits(png(wrong.width, wrong.height)))
        }
    }
}
