package dev.miniapp.platform.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolSummaryTest {
    private fun tools(count: Int, changing: Int) = List(count) { "Tool ${it + 1}" to (it < changing) }

    @Test
    fun aShortListStaysAList() {
        assertNull(toolSummary(emptyList()))
        assertNull(toolSummary(tools(4, 2)))
    }

    @Test
    fun aSummaryAlwaysSaysHowManyChangeSomething() {
        assertEquals("Tool 1, Tool 2, Tool 3 and 9 more. 8 of the 12 change what you saved.", toolSummary(tools(12, 8)))
        assertEquals("Tool 1, Tool 2, Tool 3 and 2 more. One of the 5 changes what you saved.", toolSummary(tools(5, 1)))
        assertEquals("Tool 1, Tool 2, Tool 3 and 2 more. None of them changes what you saved.", toolSummary(tools(5, 0)))
        assertEquals("Tool 1, Tool 2, Tool 3 and 2 more. All of them change what you saved.", toolSummary(tools(5, 5)))
        // One that comes late in the list still counts.
        assertEquals("a, b, c and 2 more. One of the 5 changes what you saved.", toolSummary(listOf("a", "b", "c", "d").map { it to false } + ("Delete all" to true)))
    }
}
