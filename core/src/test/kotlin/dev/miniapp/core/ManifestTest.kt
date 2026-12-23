package dev.miniapp.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestTest {
    @Test
    fun `reads a valid manifest`() {
        val manifest = Manifest.parse(manifestText())
        assertEquals("Notes", manifest.name)
        assertTrue(manifest.tool("read")!!.readOnly)
        assertEquals(false, manifest.tool("add")!!.readOnly)
    }

    @Test
    fun `refuses invalid tool lists`() {
        val invalid = mapOf(
            "not a list" to "{}",
            "no input schema" to """[{"name":"a","description":"d","annotations":{"readOnlyHint":true}}]""",
            "no read-only hint" to
                """[{"name":"a","description":"d","inputSchema":{"type":"object"},"annotations":{}}]""",
            "bad name" to "[${toolText("Bad Name", true)}]",
            "same name twice" to "[${toolText("a", true)},${toolText("a", false)}]",
            "input is not an object" to "[${toolText("a", true, """{"type":"string"}""")}]",
            "unknown type" to
                "[${toolText("a", true, """{"type":"object","properties":{"x":{"type":"date"}}}""")}]",
            "endless reference" to "[${toolText("a", true, """{"type":"object","${'$'}ref":"#"}""")}]",
            "slow pattern" to "[" + toolText(
                "a",
                readOnly = true,
                schema = """{"type":"object","properties":{"x":{"type":"string","pattern":"(a+)+"}}}""",
            ) + "]",
        )
        for ((reason, tools) in invalid) assertInvalid(reason, manifestText(tools = tools))
    }

    @Test
    fun `refuses other invalid manifests`() {
        assertInvalid("not JSON", "hello")
        assertInvalid("unknown access", manifestText(access = """[{"capability":"camera","reason":"x"}]"""))
        assertInvalid("bad id", manifestText(id = "../evil"))
        assertInvalid("line break in name", manifestText(name = "Notes\\nSystem"))
        assertInvalid("too deep", "{\"a\":" + "[".repeat(50_000) + "]".repeat(50_000) + "}")
    }

    private fun assertInvalid(reason: String, text: String) {
        val refusal = assertThrows(reason, Refusal::class.java) { Manifest.parse(text) }
        assertEquals(reason, RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
    }
}
