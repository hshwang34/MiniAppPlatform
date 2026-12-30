package dev.miniapp.core

import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PackageReaderTest {
    private val signer = TestSigner()
    private val reader = PackageReader(listOf(signer.publicKey))
    private val good = TestPackage(manifestText(), mapOf("index.html" to bytes("hi"), "assets/a.js" to bytes("1")))

    @Test
    fun `accepts a signed package`() {
        val pkg = reader.read(good.build(signer).inputStream())
        assertEquals("dev.miniapp.notes", pkg.manifest.id)
        assertEquals(setOf("index.html", "assets/a.js"), pkg.webFiles.keys)
        assertArrayEquals(bytes("1"), pkg.webFiles["assets/a.js"])
    }

    /** To renew the files, run tools/package.mjs on the probe fixture and copy the package and public key. */
    @Test
    fun `accepts a package made by the packaging tool`() {
        fun resource(name: String) = javaClass.getResourceAsStream("/$name")!!
        val key = Base64.getDecoder().decode(resource("node-signed.pub").reader().readText().trim())
        val pkg = resource("node-signed.miniapp").use { PackageReader(listOf(key)).read(it) }
        assertEquals("Probe", pkg.manifest.name)
        assertEquals(setOf("index.html", "app.js"), pkg.webFiles.keys)
    }

    @Test
    fun `refuses a file changed after signing`() =
        assertRefused(RefusalCode.PACKAGE_CHANGED_FILE, rebuilt { it["web/assets/a.js"] = bytes("2") })

    @Test
    fun `refuses a manifest changed after signing`() = assertRefused(
        RefusalCode.PACKAGE_CHANGED_FILE,
        rebuilt { it["manifest.json"] = bytes(manifestText(name = "Other")) },
    )

    @Test
    fun `refuses an unknown signer`() = assertRefused(RefusalCode.PACKAGE_BAD_SIGNATURE, good.build(TestSigner()))

    @Test
    fun `refuses a changed hash list`() {
        val other = TestPackage(manifestText(), mapOf("index.html" to bytes("evil")))
        assertRefused(RefusalCode.PACKAGE_BAD_SIGNATURE, rebuilt { it["hashes.json"] = other.hashes() })
    }

    @Test
    fun `refuses a malformed signature`() =
        assertRefused(RefusalCode.PACKAGE_BAD_SIGNATURE, rebuilt { it["hashes.sig"] = bytes("short") })

    @Test
    fun `refuses a signature without the package context`() {
        val hashes = good.hashes()
        val wrongContext = signer.sign(bytes("other") + hashes)
        assertRefused(RefusalCode.PACKAGE_BAD_SIGNATURE, rebuilt { it["hashes.sig"] = wrongContext })
    }

    @Test
    fun `refuses a file missing from the hash list`() =
        assertRefused(RefusalCode.PACKAGE_UNLISTED_FILE, rebuilt { it["web/extra.js"] = bytes("x") })

    @Test
    fun `refuses missing files`() {
        for (path in listOf("web/assets/a.js", "hashes.json", "hashes.sig")) {
            assertRefused(RefusalCode.PACKAGE_MISSING_FILE, rebuilt { it.remove(path) })
        }
        val noIndex = TestPackage(manifestText(), mapOf("other.html" to bytes("x")))
        assertRefused(RefusalCode.PACKAGE_MISSING_FILE, noIndex.build(signer))
    }

    @Test
    fun `refuses unsafe paths even when signed`() {
        val paths = listOf("../evil.js", "/etc/evil", "a/../../evil", "a\\evil", ".hidden", "a//b", "a/")
        for (path in paths) {
            val pkg = TestPackage(manifestText(), mapOf("index.html" to bytes("x"), path to bytes("x")))
            assertRefused(RefusalCode.PACKAGE_UNSAFE_PATH, pkg.build(signer))
        }
        assertRefused(RefusalCode.PACKAGE_UNSAFE_PATH, rebuilt { it["other/file.js"] = bytes("x") })
    }

    @Test
    fun `refuses a page that embeds another page`() {
        val pages = listOf("<p><IFRAME></iframe>", "<template><iframe/></template>", "<object data=x>", "<embed>")
            .map(::bytes) + "<p>hi".toByteArray(Charsets.UTF_16)
        for (page in pages) {
            val pkg = TestPackage(manifestText(), mapOf("index.html" to page))
            assertRefused(RefusalCode.PACKAGE_UNSAFE_PAGE, pkg.build(signer))
            val widget = TestPackage(manifestText(), mapOf("index.html" to bytes("hi"), "widget.html" to page))
            assertRefused(RefusalCode.PACKAGE_UNSAFE_PAGE, widget.build(signer))
        }
        val fine =
            TestPackage(manifestText(), mapOf("index.html" to bytes("hi"), "widget.html" to bytes("<div id=root>")))
        assertEquals(setOf("index.html", "widget.html"), reader.read(fine.build(signer).inputStream()).webFiles.keys)
    }

    @Test
    fun `refuses duplicate entries`() {
        val caseOnly = TestPackage(manifestText(), mapOf("index.html" to bytes("a"), "Index.html" to bytes("b")))
        assertRefused(RefusalCode.PACKAGE_DUPLICATE_FILE, caseOnly.build(signer))

        // Same length, so the entry can be renamed in place to make an exact duplicate.
        val twin = TestPackage(manifestText(), mapOf("index.html" to bytes("a"), "index.htmX" to bytes("b")))
        val renamed = String(twin.build(signer), Charsets.ISO_8859_1).replace("web/index.htmX", "web/index.html")
        assertRefused(RefusalCode.PACKAGE_DUPLICATE_FILE, renamed.toByteArray(Charsets.ISO_8859_1))
    }

    @Test
    fun `refuses oversized content`() {
        val bigFile = ByteArray(PackageReader.MAX_FILE_BYTES + 1)
        assertRefused(RefusalCode.PACKAGE_TOO_LARGE, packageWith(mapOf("big.bin" to bigFile)))

        val maxFile = ByteArray(PackageReader.MAX_FILE_BYTES)
        assertRefused(RefusalCode.PACKAGE_TOO_LARGE, packageWith((1..5).associate { "f$it.bin" to maxFile }))

        val many = (1..PackageReader.MAX_FILES).associate { "f$it.txt" to bytes("") }
        assertRefused(RefusalCode.PACKAGE_TOO_LARGE, packageWith(many))

        assertRefused(RefusalCode.PACKAGE_TOO_LARGE, ByteArray(PackageReader.MAX_PACKAGE_BYTES + 1))
    }

    @Test
    fun `refuses damaged files`() {
        assertRefused(RefusalCode.PACKAGE_DAMAGED, bytes("not a zip"))
        assertRefused(RefusalCode.PACKAGE_DAMAGED, ByteArray(0))
        val whole = good.build(signer)
        assertRefused(RefusalCode.PACKAGE_DAMAGED, whole.copyOf(60))
    }

    @Test
    fun `refuses an invalid tool list`() = assertRefused(
        RefusalCode.PACKAGE_BAD_MANIFEST,
        TestPackage(manifestText(tools = "{}")).build(signer),
    )

    private fun packageWith(web: Map<String, ByteArray>) =
        TestPackage(manifestText(), mapOf("index.html" to bytes("x")) + web).build(signer)

    /** Signs the good package, then changes the files inside it. */
    private fun rebuilt(change: (MutableMap<String, ByteArray>) -> Unit): ByteArray {
        val hashes = good.hashes()
        val files = LinkedHashMap(good.content)
        files["hashes.json"] = hashes
        files["hashes.sig"] = signer.sign(hashes)
        change(files)
        return TestPackage.zip(files.toList())
    }

    private fun assertRefused(code: RefusalCode, bytes: ByteArray) {
        val refusal = assertThrows(Refusal::class.java) { reader.read(bytes.inputStream()) }
        assertEquals(code, refusal.code)
    }

    private fun bytes(text: String) = text.encodeToByteArray()
}
