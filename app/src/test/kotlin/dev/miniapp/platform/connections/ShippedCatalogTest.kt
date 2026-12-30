package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Gateway
import dev.miniapp.core.Manifest
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.ui.access.accessOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog as it ships holds health and own addresses back. No package that needs them gets in, and nothing a
 * person reads names them. Weather and location are released.
 */
class ShippedCatalogTest {
    private val shipped = Catalog.standard
    private val held = listOf("health", "steps", "sleep", "address", "example.org", "fixtures")

    private fun assertNamesNothingHeldBack(lines: List<String>) {
        val text = lines.joinToString(" ").lowercase()
        for (word in held) assertFalse("\"$word\" in: $text", word in text)
    }

    @Test
    fun `this version holds health and own addresses back`() {
        assertNull(shipped.block("health"))
        assertFalse(shipped.ownAddresses)
        assertEquals(listOf("weather", "location"), shipped.blocks.map { it.name })
    }

    @Test
    fun `a package that asks for health or an own address is refused at install`() = runTest {
        val phone = TestPhone(backgroundScope)
        // The gateway, the reader and the installer as the app that people get has them.
        val gateway = Gateway(phone.store, FakeFiles(), { error("No tool runs here") }, phone.clock)
        assertSame(shipped, gateway.catalog)
        val signer = TestSigner()
        val installer = Installer(
            phone.store,
            gateway,
            PackageReader(listOf(signer.publicKey), gateway.catalog),
            phone.clock,
            NewApps(object : NewApps.Kept {
                override fun read() = emptyList<String>()
                override fun write(appIds: List<String>) = Unit
            }),
        )
        assertSame(shipped, installer.catalog)
        for (asked in listOf(HEALTH, WEB)) {
            val bytes = TestPackage(manifestText(RECORDS, asked)).build(signer)
            val read = runCatching { installer.read { bytes.inputStream() } }.exceptionOrNull()
            assertTrue(
                "$asked: $read",
                read is Refusal && "This app needs a newer version of MiniApps." in read.message.orEmpty(),
            )
            // Also one that another reader let through.
            val passed = runCatching { gateway.install(phone.pack(RECORDS, asked)) }.exceptionOrNull()
            assertTrue(
                "$asked: $passed",
                passed is Refusal && "This app needs a newer version of MiniApps." in passed.message.orEmpty(),
            )
        }
        assertEquals(emptyList<Any>(), gateway.apps())
        assertNull("the person was asked", phone.asker.asked.firstOrNull())
    }

    @Test
    fun `the install question and the access screen name nothing that is held back`() {
        val manifest = Manifest.parse(manifestText(RECORDS, HEALTH, WEATHER, WEB), everything)
        val uses = usesLines(manifest, shipped)
        val reach = reachLines(manifest, shipped, AddressAnswer.NOT_ASKED)
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Weather (Open-Meteo). The app says: Shows the weather.",
            ),
            uses,
        )
        assertEquals(
            listOf(
                "It can reach only Weather (Open-Meteo). It can't reach anything else on the internet, your files or other apps.",
            ),
            reach,
        )
        assertNamesNothingHeldBack(uses + reach)
        // Control: with everything released, the same app's lines name both.
        val all =
            (usesLines(manifest, everything) + reachLines(manifest, everything, AddressAnswer.NOT_ASKED)).joinToString(
                " ",
            )
        assertTrue(all, "health" in all && ADDRESS in all)
    }

    @Test
    fun `location is released, so its lines are there and it installs`() = runTest {
        val where =
            """{"capability":"block","name":"location","operations":["current"],"reason":"Finds the forecast."}"""
        val manifest = Manifest.parse(manifestText(RECORDS, where, WEATHER), shipped)
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Your location, if you allow it. The app says: Finds the forecast.",
                "Weather (Open-Meteo). The app says: Shows the weather.",
            ),
            usesLines(manifest, shipped),
        )
        assertNamesNothingHeldBack(
            usesLines(manifest, shipped) + reachLines(manifest, shipped, AddressAnswer.NOT_ASKED),
        )
        val phone = TestPhone(backgroundScope)
        val gateway = Gateway(phone.store, FakeFiles(), { error("No tool runs here") }, phone.clock)
        val app = gateway.install(phone.pack(RECORDS, where, WEATHER))
        assertEquals(
            listOf("location", "weather"),
            gateway.accessOf(app.appId).outside!!.blocks.map { it.name }.sorted(),
        )
    }

    @Test
    fun `an app from before, which uses what is held back, shows no switch for it`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val gateway = Gateway(phone.store, FakeFiles(), { error("No tool runs here") }, phone.clock)
        val access = gateway.accessOf(app.appId)
        // Its description can't be read with this catalog, so the screen has only the way to remove it.
        assertNull(access.manifest)
        assertNull(access.outside)
    }
}
