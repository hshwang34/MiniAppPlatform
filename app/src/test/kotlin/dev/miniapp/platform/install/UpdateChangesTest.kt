package dev.miniapp.platform.install

import dev.miniapp.core.Manifest
import dev.miniapp.platform.connections.everything
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the question about an update names as new or gone, where it says that the assistant's access is turned off. */
class UpdateChangesTest {
    private val day =
        """{"name":"day","title":"Day","schema":{"type":"object","properties":{"mood":{"type":"string","title":"Mood"}},"additionalProperties":false}}"""
    private val dayWithNote =
        """{"name":"day","title":"Day","schema":{"type":"object","properties":{"mood":{"type":"string","title":"Mood"},"note":{"type":"string","title":"Note"}},"additionalProperties":false}}"""
    private val walk =
        """{"name":"walk","title":"Walk","schema":{"type":"object","properties":{"km":{"type":"number","title":"Distance"}},"additionalProperties":false}}"""
    private val clear =
        """{"name":"clear","title":"Clear all","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":false,"destructiveHint":true}}"""
    private val records = """{"capability":"records","reason":"Save your days."}"""
    private val weather =
        """{"capability":"block","name":"weather","operations":["forecast"],"reason":"Shows the weather."}"""

    private fun manifest(
        types: List<String>,
        tools: List<String> = emptyList(),
        access: List<String> = listOf(records),
        reason: String? = null,
    ) = Manifest.parse(
        """{"formatVersion":2,"id":"test.a","name":"A","version":"1","versionCode":1,"access":${(
            reason?.let {
                listOf(records.replace("Save your days.", it))
            } ?: access
            )},
            "dataTypes":$types,"tools":$tools}""",
        everything,
    )

    private fun changed(old: Manifest, new: Manifest) = changedInUpdate(old, new, everything)

    @Test
    fun aNewFieldIsNamedWithItsItem() =
        assertEquals("New: “Note” in “Day”.", changed(manifest(listOf(day)), manifest(listOf(dayWithNote))))

    @Test
    fun aNewKindOfItemIsNamedOnce() =
        assertEquals("New: “Walk”.", changed(manifest(listOf(day)), manifest(listOf(day, walk))))

    @Test
    fun whatIsGoneIsNamedToo() = assertEquals(
        "New: Weather (Open-Meteo). Gone: “Note” in “Day”, “Clear all” (can change or delete what you saved).",
        changed(manifest(listOf(dayWithNote), listOf(clear)), manifest(listOf(day), access = listOf(records, weather))),
    )

    @Test
    fun aDifferenceWithoutANameIsLeftToTheGeneralSentence() {
        assertNull(changed(manifest(listOf(day)), manifest(listOf(day), reason = "Something else.")))
        assertNull(changed(manifest(listOf(day)), manifest(listOf(day))))
    }
}
