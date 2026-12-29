package dev.miniapp.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeDraftTest {
    /** Lowercase is a small tile and uppercase a wide one. The draft is "+". */
    private fun order(tiles: String, across: Int = 2) =
        tiles.map { HomeTile("$it", "", "", wide = it.isUpperCase()) }.withDraft(HomeTile("+", "", ""), across).joinToString("") { it.id }

    @Test
    fun `the draft takes the first place that would stay open, or the end`() {
        assertEquals("Lscq+W", order("LscqW"))
        assertEquals("a+B", order("aB"))
        assertEquals("abC+", order("abC"))
        assertEquals("abc+", order("abc"))
        assertEquals("+", order(""))
        assertEquals("with one tile in a row there is no gap", "aBc+", order("aBc", across = 1))
        assertEquals("ab+Cd", order("abCd", across = 3))
    }

    @Test
    fun `without a draft nothing changes`() {
        val tiles = listOf(HomeTile("a", "", ""))
        assertEquals(tiles, tiles.withDraft(null, 2))
    }
}
