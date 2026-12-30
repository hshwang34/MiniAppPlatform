package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A remix may still have the addresses that someone else chose. The platform asks about them in stronger words, and
 * can only do that if the mark is not lost between the builder and the install.
 */
class RemixTest {
    private fun ready(remix: Boolean) = BuilderEvent.Ready(
        id = 9,
        name = "Run planner",
        appId = "dev.miniapp.made.a1b2c3d4e5f6",
        version = 3,
        file = BuilderEvent.PackageFile(
            "f_dddddddddddddddddddddddddddddddd",
            "run-planner-3.miniapp",
            1,
            "0".repeat(64),
        ),
        resetsAccess = false,
        remix = remix,
    )

    @Test
    fun `a remix is handed to the platform as one`() {
        val app = finishedApp(ready(remix = true), byteArrayOf(1))
        assertTrue(app.remix)
        assertEquals("dev.miniapp.made.a1b2c3d4e5f6", app.packageId)
        assertEquals(3, app.version)
    }

    @Test
    fun `an app the person described is handed over as their own`() {
        assertFalse(finishedApp(ready(remix = false), byteArrayOf(1)).remix)
    }
}
