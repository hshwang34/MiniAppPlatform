package dev.miniapp.studio.connection

import org.junit.Assert.assertEquals
import org.junit.Test

/** The preview says what an app would use beside what it keeps, so the person reads it before approving. */
class PreviewUsesTest {
    private fun preview(uses: String) = ContractJson.decodeFromString<BuilderEvent>(
        """
        {"type":"preview","id":7,"at":"2026-12-22T09:07:00Z","step":"preview","name":"Run planner","version":1,
         "pictures":[],"stores":[],"tools":[],"resetsAccess":false,"choices":[{"id":"approve","label":"Approve"}]$uses}
        """,
    ) as BuilderEvent.Preview

    @Test
    fun `what the builder lists is kept as it was written`() {
        val uses = preview(""","uses":["Weather (Open-Meteo)","https://api.example.org/v1/"]""").uses
        assertEquals(listOf("Weather (Open-Meteo)", "https://api.example.org/v1/"), uses)
    }

    private fun ready(remix: String) = ContractJson.decodeFromString<BuilderEvent>(
        """
        {"type":"ready","id":9,"at":"2026-12-22T09:09:00Z","step":"ready","name":"Run planner","appId":"dev.miniapp.made.a1b2c3d4e5f6",
         "version":1,"package":{"fileId":"f_dddddddddddddddddddddddddddddddd","fileName":"run-planner-1.miniapp","bytes":1,
         "sha256":"0000000000000000000000000000000000000000000000000000000000000000"},"resetsAccess":false$remix}
        """,
    ) as BuilderEvent.Ready

    @Test
    fun `a finished app says when it is a remix, and is the person's own otherwise`() {
        assertEquals(true, ready(""","remix":true""").remix)
        assertEquals(false, ready("").remix)
    }

    @Test
    fun `an app that uses nothing, or an older builder, lists nothing`() {
        assertEquals(emptyList<String>(), preview("").uses)
    }
}
