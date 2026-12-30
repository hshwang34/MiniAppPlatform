package dev.miniapp.platform.playground

import dev.miniapp.core.PackageReader
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.screens.Idea
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaygroundTest {
    private val signer = TestSigner()

    private fun pack(id: String, by: TestSigner = signer) = TestPackage(
        """{"formatVersion":1,"id":"$id","name":"$id","version":"1","versionCode":1,"access":[],"dataTypes":[],"tools":[]}""",
    ).build(by)

    private fun ready(files: Map<String, ByteArray>) = ReadyApps(
        PackageReader(listOf(signer.publicKey)),
        object : ReadyApps.Files {
            override fun names() = files.keys.toList()
            override fun open(name: String) = files[name]?.inputStream() ?: throw IOException("Gone")
        },
    )

    @Test
    fun onlyPackagesWithATrustedSignatureAreShown() = runTest {
        val good = pack("test.good")
        val apps = ready(
            mapOf(
                "a.miniapp" to good,
                "b.miniapp" to pack("test.stranger", TestSigner()),
                "c.miniapp" to good.copyOf(good.size / 2),
                "notes.txt" to "x".encodeToByteArray(),
                "words.json" to """{"test.good":"Count my tea.","test.missing":"Made up."}""".encodeToByteArray(),
            ),
        ).all()
        assertEquals(listOf("test.good" to "Count my tea."), apps.map { it.pkg.manifest.id to it.words })
        assertArrayEquals(good, apps.single().open().readBytes())
    }

    @Test
    fun aSentenceThatIsNotKnownIsLeftOut() = runTest {
        assertNull(ready(mapOf("a.miniapp" to pack("test.a"))).all().single().words)
        assertNull(
            ready(mapOf("a.miniapp" to pack("test.a"), "words.json" to "broken".encodeToByteArray())).all()
                .single().words,
        )
        assertEquals(emptyList<Ready>(), ready(emptyMap()).all())
    }

    @Test
    fun appsComeInTheOrderOfTheirTaglines() = runTest {
        val apps = ready(
            mapOf(
                "a.miniapp" to pack("test.a"),
                "b.miniapp" to pack("test.b"),
                "c.miniapp" to pack("test.c"),
                "taglines.json" to """{"test.c":"Plant care","test.b":" "}""".encodeToByteArray(),
            ),
        ).all()
        assertEquals(
            listOf("test.c" to "Plant care", "test.b" to null, "test.a" to null),
            apps.map { it.pkg.manifest.id to it.tagline },
        )
    }

    @Test
    fun anAppIsFoundByItsTaglineToo() = runTest {
        val apps =
            ready(
                mapOf(
                    "a.miniapp" to pack("test.a"),
                    "b.miniapp" to pack("test.b"),
                    "taglines.json" to """{"test.b":"Sleep tracking"}""".encodeToByteArray(),
                ),
            ).all()
        assertEquals(listOf("test.b"), apps.about("how did I sleep") { it.searched }.map { it.pkg.manifest.id })
    }

    @Test
    fun anIdeaThatSomebodyMadeIsNoIdeaAnyMore() {
        assertEquals(IDEAS.size, ideasBeside(emptyList()).size)
        val left = ideasBeside(listOf("thirsty plants", "Something else")).map(Idea::name)
        assertEquals(IDEAS.size - 1, left.size)
        assertTrue("Thirsty Plants" !in left)
    }

    @Test
    fun taglinesAreShortAndNotTheSentence() {
        for (idea in IDEAS.map {
            it.idea
        }) assertTrue(
            idea.name,
            idea.tagline.split(" ").size in 1..3 && idea.tagline != idea.words && !idea.tagline.endsWith("."),
        )
    }

    @Test
    fun anAppHasThePicturesOfItsOwnId() = runTest {
        val files =
            mapOf(
                "a.miniapp" to pack("test.a"),
                "test.a.png" to "light".encodeToByteArray(),
                "test.other-dark.png" to "x".encodeToByteArray(),
            )
        fun Ready.look(dark: Boolean) = picture(dark)?.use { it.readBytes().decodeToString() }
        val one = ready(files).all().single()
        assertEquals("light", one.look(dark = false))
        assertEquals("a light one is better than none", "light", one.look(dark = true))
        assertEquals(
            "dark",
            ready(files + ("test.a-dark.png" to "dark".encodeToByteArray())).all().single().look(dark = true),
        )
        val none = ready(files - "test.a.png").all().single()
        assertNull(none.look(dark = true))
    }

    @Test
    fun aCardShowsTheWidgetBeforeTheFirstScreen() = runTest {
        val files = mapOf("a.miniapp" to pack("test.a"), "test.a.png" to "screen".encodeToByteArray())
        suspend fun cover(files: Map<String, ByteArray>) =
            ready(files).all().single().cover(dark = false)?.use { it.readBytes().decodeToString() }
        assertEquals("screen", cover(files))
        assertEquals("widget", cover(files + ("test.a-widget.png" to "widget".encodeToByteArray())))
    }

    @Test
    fun ideasAreFoundByWhatTheyAreAbout() {
        fun find(query: String) = IDEAS.map { it.idea }.about(query) { "${it.name} ${it.words}" }.map(Idea::name)
        assertEquals("Thirsty Plants", find("water my plants").first())
        assertTrue("Hungry Pets" in find("Which pet is hungry?"))
        assertEquals(
            "a word that every request has says nothing",
            emptyList<String>(),
            find("show me something for every day"),
        )
        assertEquals(emptyList<String>(), find("who walked the dog"))
        assertEquals(emptyList<String>(), find("  "))
    }

    @Test
    fun aNameIsFoundByTheStartOfAnyOfItsWords() {
        fun find(query: String) =
            IDEAS.map { it.idea }.about(query, { it.name }) { "${it.name} ${it.tagline} ${it.words}" }.map(Idea::name)
        assertEquals(setOf("Good Days", "Guitar Days", "Laundry Day"), find("day").toSet())
        assertEquals(setOf("Good Days", "Guitar Days", "Laundry Day"), find("Days").toSet())
        assertEquals("one letter is enough", listOf("Guitar Days", "Good Days", "Eight Glasses"), find("g"))
        assertEquals("a name that starts with it comes first", "Tea Shelf", find("tea").first())
        assertEquals("the words in any order", listOf("Good Days"), find("days go"))
        assertEquals("the name before what it is about", listOf("Herb Wheel", "Where Next"), find("wheel"))
        assertEquals("a sentence is no name", emptyList<String>(), find("show me something for every day"))
        assertEquals(emptyList<String>(), find("x"))
    }

    @Test
    fun aNameFitsBestFromItsStart() {
        assertEquals(2, nameFit("good d", "Good Days"))
        assertEquals(1, nameFit("days", "Good Days"))
        assertEquals(0, nameFit("good night", "Good Days"))
        assertEquals(0, nameFit(" ", "Good Days"))
        assertEquals(0, nameFit("day", ""))
    }

    @Test
    fun theClosestIsTheOneThatWasNamed() {
        val ideas = IDEAS.map { it.idea }
        fun closest(query: String) = ideas.closest(query, { "${it.name} ${it.words}" }, { it.name }) { false }?.name
        assertEquals("Laundry Day", closest("laundry"))
        assertEquals("Thirsty Plants", closest("t"))
        assertNull(closest("q"))
    }

    @Test
    fun aBetterIdeaComesBeforeAnAppThatHardlyFits() {
        val all = listOf("idea: books I lent", "app: books I read", "app: books and films I read")
        fun closest(query: String) = all.closest(query, { it }) { it.startsWith("app") }
        assertEquals("idea: books I lent", closest("lent my books"))
        assertEquals("of two that fit equally well, the one to try", "app: books I read", closest("books"))
        assertNull(closest("water the plants"))
    }

    @Test
    fun ideasHaveTheirOwnIdsAndStayDrawings() {
        assertEquals(IDEAS.size, IDEAS.map { it.idea.id }.distinct().size)
        assertTrue(IDEAS.none { it.design.inked })
        // An ID of a package has a dot, so an idea can never take the place of an app.
        assertTrue(IDEAS.none { '.' in it.idea.id })
    }
}
