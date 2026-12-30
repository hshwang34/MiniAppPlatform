package dev.miniapp.screens

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesTest {
    private val files = listOf(
        "litertlm-android-0.21.0.txt",
        "instrument-sans-OFL.txt",
        "jakarta.inject-api-2.0.1.txt",
        "third-party.txt",
        "somewhere",
    )

    private fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun theLibrariesComeFirstAndEveryTextHasAName() = assertEquals(
        listOf("Libraries in this app", "Instrument Sans", "jakarta.inject-api 2.0.1", "litertlm-android 0.21.0"),
        Licenses(files) { "" }.all.map { it.title },
    )

    @Test
    fun aTextIsReadOnlyWhenItIsOpened() = runBlocking {
        val read = mutableListOf<String>()
        val licenses = Licenses(files) {
            read += it
            "Some terms"
        }
        licenses.all
        assertEquals(emptyList<String>(), read)
        assertEquals(listOf("Some terms"), licenses.open("third-party.txt"))
        assertEquals(listOf("third-party.txt"), read)
    }

    @Test
    fun aTextThatCantBeReadIsSaid() =
        runBlocking { assertNull(Licenses(files) { throw IOException() }.open("third-party.txt")) }

    @Test
    fun aTextIsCutAtItsEmptyLines() =
        assertEquals(listOf("  A title", "One\ntwo", "Three"), partsOf("\n  A title\r\n\r\nOne\ntwo\n \n\nThree\n"))

    @Test
    fun aLongLineIsCutBetweenWords() {
        val text = "word ".repeat(1_500)
        val parts = partsOf(text)
        assertTrue(parts.size > 1 && parts.all { it.length <= LONGEST_PART })
        assertEquals(words(text), parts.flatMap(::words))
    }

    @Test
    fun aLineWithoutSpacesIsCutToo() {
        val text = "x".repeat(5_000)
        val parts = partsOf(text)
        assertTrue(parts.all { it.length <= LONGEST_PART })
        assertEquals(text, parts.joinToString(""))
    }

    /** The texts that the app really carries. */
    @Test
    fun noWordOfARealLicenseIsLost() {
        val texts = File("../licenses").listFiles { file -> file.extension == "txt" }!!
        assertTrue(texts.isNotEmpty())
        for (file in texts) {
            val parts = partsOf(file.readText())
            assertTrue(file.name, parts.all { it.length <= LONGEST_PART })
            assertEquals(file.name, words(file.readText()), parts.flatMap(::words))
        }
    }
}
