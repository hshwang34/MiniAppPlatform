package dev.miniapp.platform.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LeftToDeleteTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val asked = mutableListOf<String>()
    private var works = true

    /** What a new process has. */
    private fun place(root: File = File(folder.root, "left")) = LeftToDelete(root) {
        asked += it
        works
    }

    @Test
    fun whatCantBeDeletedNowIsKnownAtTheNextStart() = runTest {
        works = false
        place().run {
            before("a")
            forget("a")
        }
        assertEquals(setOf("a"), place().appIds())
        works = true
        place().forget("a")
        assertEquals(emptySet<String>(), place().appIds())
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun aProcessThatEndsInBetweenLeavesItToTheNextStart() = runTest {
        place().before("a")
        assertEquals(setOf("a"), place().appIds())
    }

    @Test
    fun nothingIsLeftAfterADeletionThatWorked() = runTest {
        place().run {
            before("a")
            before("b")
            forget("a")
        }
        assertEquals(setOf("b"), place().appIds())
    }

    @Test
    fun aDiskThatTakesNoNoteDoesNotStopTheDeletion() = runTest {
        // A file where the folder should be.
        val full = place(folder.newFile("full"))
        assertTrue(runCatching { full.before("a") }.exceptionOrNull() is IOException)
        assertEquals(emptySet<String>(), full.appIds())
        full.forget("a")
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun aNoteThatHadNoRoomBeforeIsWrittenAfterTheRemovalMadeRoom() = runTest {
        for (failure in listOf(false, null)) {
            val blocked = folder.newFile()
            val place = LeftToDelete(blocked) { failure ?: throw IOException("Can't delete") }
            runCatching { place.before("a") }
            blocked.delete()
            runCatching { place.forget("a") }
            assertEquals(setOf("a"), place.appIds())
        }
    }
}
