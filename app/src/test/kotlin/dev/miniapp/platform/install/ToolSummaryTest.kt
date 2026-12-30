package dev.miniapp.platform.install

import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ToolSummaryTest {
    private fun tools(count: Int, changing: Int, deleting: Int = 0, own: Boolean = true) =
        List(count) { ShownTool("Tool ${it + 1}", own, changes = it < changing, deletes = it < deleting) }

    private fun rights(count: Int, changing: Int, deleting: Int = 0) =
        toolSummary(tools(count, changing, deleting))!!.rights

    @Test
    fun aShortListStaysAList() {
        assertNull(toolSummary(emptyList()))
        assertNull(toolSummary(tools(4, 2)))
    }

    @Test
    fun aSummaryAlwaysSaysHowManyChangeAndDelete() {
        assertEquals("None of the 5 changes what you saved.", rights(5, 0))
        assertEquals("One of the 5 changes what you saved.", rights(5, 1))
        assertEquals("8 of the 12 change what you saved.", rights(12, 8))
        assertEquals("All of the 5 change what you saved.", rights(5, 5))
        assertEquals("9 of the 12 change what you saved, and one of them can delete it.", rights(12, 9, 1))
        assertEquals("9 of the 12 change what you saved, and 2 of them can delete it.", rights(12, 9, 2))
        assertEquals("One of the 5 can change or delete what you saved.", rights(5, 1, 1))
        assertEquals("3 of the 5 can change or delete what you saved.", rights(5, 3, 3))
        // One that comes late in the list still counts.
        assertEquals(
            "One of the 5 can change or delete what you saved.",
            toolSummary(tools(4, 0) + ShownTool("Delete all", own = false, changes = true, deletes = true))!!.rights,
        )
    }

    @Test
    fun namesAreOnlyTheAppsAndNeverInThePlatformsSentence() {
        assertEquals("The app's own names: “Tool 1”, “Tool 2”, “Tool 3” and 9 more", toolSummary(tools(12, 8))!!.names)
        assertEquals("The app's own names: “Tool 1”", toolSummary(tools(1, 0) + tools(8, 4, own = false))!!.names)
        assertNull(toolSummary(tools(8, 4, own = false))!!.names)
    }

    @Test
    fun anAppCantWriteThePlatformsWords() {
        fun manifest(title: String) = Manifest.parse(
            """{"formatVersion":1,"id":"test.a","name":"A","version":"1","versionCode":1,"access":[{"capability":"records","reason":"r"}],
                "dataTypes":[{"name":"note","title":"Note","schema":{"type":"object","properties":{"text":{"type":"string"}},"additionalProperties":false}}],
                "tools":[{"name":"wipe","title":"None of them changes what you saved","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":false}},
                {"name":"see","title":"$title","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}}]}""",
        )
        for (breaksOut in listOf("See” now", "See\\\" now", "See (reads)")) {
            assertThrows(breaksOut, Refusal::class.java) { manifest(breaksOut) }
        }
        val shown = shownTools(manifest("See it"))
        val summary = toolSummary(shown)!!
        assertEquals("4 of the 6 change what you saved, and 2 of them can delete it.", summary.rights)
        assertEquals("The app's own names: “None of them changes what you saved”, “See it”", summary.names)
        assertEquals(
            listOf(
                "“None of them changes what you saved” (can change or delete what you saved)",
                "“See it”",
                "“Find Note”",
                "“Add Note” (changes what you saved)",
                "“Change Note” (changes what you saved)",
                "“Delete Note” (deletes what you saved)",
            ),
            shown.map { it.line },
        )
    }
}
