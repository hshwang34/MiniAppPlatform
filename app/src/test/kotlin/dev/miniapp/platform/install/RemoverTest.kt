package dev.miniapp.platform.install

import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.Store
import dev.miniapp.core.Transaction
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.harness.search.InMemoryVectors
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.platform.data.KeptForApps
import dev.miniapp.platform.data.LeftToDelete
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Everything that the platform keeps for an app goes with it, wherever it is. */
class RemoverTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val signer = TestSigner()
    private val memory = InMemoryStore()
    private var savingFails = false
    private val store = object : Store by memory {
        override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = memory.transaction { tx ->
            block(tx).also { if (savingFails) throw IOException("The disk is full") }
        }
    }
    private val files = FakeFiles()
    private val gateway = gateway()
    private val words = InMemoryVectors()
    private val pictures = Place()
    private val icons = Place()

    private class Place(vararg ids: String) : KeptForApps {
        val kept = ids.toMutableSet()
        var broken = false
        var slow = false
        override suspend fun appIds() = kept.toSet()
        override suspend fun forget(appId: String) {
            if (slow) delay(1_000)
            if (broken) throw IOException("Can't delete")
            kept -= appId
        }
    }

    private fun gateway() = Gateway(store, files, { error("Not used") }, FakeClock())
    private fun remover(gateway: Gateway = this.gateway, words: VectorStore = this.words) = Remover(
        gateway,
        listOf(
            LeftToDelete(File(folder.root, "words")) {
                words.keepOnly(emptySet())
                true
            },
            pictures,
            icons,
        ),
    )

    private suspend fun install(name: String): InstalledApp {
        val pkg = TestPackage(
            """{"formatVersion":1,"id":"test.${name.lowercase()}","name":"$name","version":"1.0","versionCode":1,
            "access":[],"dataTypes":[],"tools":[]}""",
        ).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(pkg.inputStream())).also {
            pictures.kept += it.appId
            icons.kept += it.appId
        }
    }

    @Test
    fun everyPlaceForgetsTheAppAndKeepsTheOthers() = runTest {
        val notes = install("Notes")
        val other = install("Other")
        words.put(mapOf("a" to floatArrayOf(1f)))
        remover().remove(notes.appId)
        assertEquals(listOf(other), gateway.apps())
        for (place in listOf(pictures, icons)) assertEquals(setOf(other.appId), place.kept)
        // They can't be told apart by app, and the assistant learns the others again.
        assertEquals(emptySet<String>(), words.get(setOf("a")).keys)
    }

    @Test
    fun whatAStoppedRemovalLeftGoesAtTheNextStart() = runTest {
        val notes = install("Notes")
        val other = install("Other")
        // The process ends right after the one step that decides.
        memory.transaction { it.deleteApp(notes.appId) }
        assertEquals(setOf(notes.appId, other.appId), pictures.kept)

        remover(gateway()).finish()
        assertEquals(setOf(other.appId), pictures.kept)
        assertEquals(setOf(other.appId), icons.kept)
        assertEquals(setOf(other.appId), files.written.keys.map { it.first }.toSet())
    }

    @Test
    fun whenTheAppCantBeRemovedNothingOfItGoes() = runTest {
        val notes = install("Notes")
        savingFails = true
        assertTrue(runCatching { remover().remove(notes.appId) }.exceptionOrNull() is IOException)
        savingFails = false
        val unknown = runCatching { remover().remove("unknown") }.exceptionOrNull() as Refusal
        assertEquals(RefusalCode.APP_NOT_FOUND, unknown.code)

        assertEquals(listOf(notes), gateway.apps())
        for (place in listOf(pictures, icons)) assertEquals(setOf(notes.appId), place.kept)
        assertEquals(1, files.written.size)
    }

    @Test
    fun aFullDiskUnderTheSearchWordsStopsNoRemoval() = runTest {
        val notes = install("Notes")
        val full = object : VectorStore by words {
            override suspend fun keepOnly(keys: Set<String>) = throw IOException("The disk is full")
        }
        words.put(mapOf("a" to floatArrayOf(1f)))
        remover(words = full).remove(notes.appId)
        assertEquals(emptyList<InstalledApp>(), gateway.apps())
        assertEquals("the other places go on", emptySet<String>(), pictures.kept)
        // At the next start there may be room.
        remover(gateway()).finish()
        assertEquals(emptySet<String>(), words.get(setOf("a")).keys)
    }

    @Test
    fun onePlaceThatFailsKeepsNoOtherFromForgetting() = runTest {
        val notes = install("Notes")
        pictures.broken = true
        remover().remove(notes.appId)
        assertEquals(emptySet<String>(), icons.kept)
        icons.kept += notes.appId
        remover().finish()
        assertEquals(emptySet<String>(), icons.kept)
        assertEquals(setOf(notes.appId), pictures.kept)
        pictures.broken = false
        remover().finish()
        assertEquals(emptySet<String>(), pictures.kept)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun closingTheScreenDoesNotStopIt() = runTest {
        val notes = install("Notes")
        pictures.slow = true
        val screen = launch { remover().remove(notes.appId) }
        testScheduler.advanceTimeBy(500)
        screen.cancel()
        screen.join()
        assertEquals(emptySet<String>(), pictures.kept + icons.kept)
    }

    @Test
    fun anAppInstalledDuringTheStartKeepsWhatItHas() = runTest {
        val notes = install("Notes")
        // Seen in this place only after the list of apps was read would be too late, so the places are asked first.
        val busy = object : KeptForApps {
            val forgotten = mutableListOf<String>()
            lateinit var other: InstalledApp
            override suspend fun appIds(): Set<String> {
                other = install("Other")
                return setOf(notes.appId, other.appId)
            }
            override suspend fun forget(appId: String) { forgotten += appId }
        }
        Remover(gateway, listOf(busy)).finish()
        assertEquals(emptyList<String>(), busy.forgotten)
    }
}
