package dev.miniapp.companion.connections

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What passes through this package is a position, a search word or an answer about them. None of it may stay on the
 * phone, so the code that handles it must not even know how to write a file or a line of the log.
 */
class NothingKeptTest {
    private val sources = listOf("main", "live", "isolation")
        .map { File("src/$it/kotlin/dev/miniapp/companion/connections") }
        .flatMap { it.listFiles()?.toList().orEmpty() }

    private val writers = listOf(
        "android.util.Log", "println", "printStackTrace", "System.out", "System.err", "java.util.logging", "Logger",
        "java.io.File", "java.nio.file", "FileOutputStream", "FileWriter", "RandomAccessFile", "openFileOutput",
        "filesDir", "cacheDir", "getDir(", "SharedPreferences", "DataStore", "SQLite", "Room",
        "okhttp3.Cache", "Cache(", "CookieManager", "LoggingInterceptor", "EventListener",
    )

    @Test
    fun `all three kinds of builds are looked at`() {
        val names = sources.map { it.name }
        assertTrue("$names", names.containsAll(listOf("ConnectionsService.kt", "GuardedClient.kt", "StandInBroker.kt")))
    }

    @Test
    fun `nothing in this package can write to a file, the log or a cache`() {
        val found = sources.flatMap { file ->
            val code =
                file.readLines().map { it.trim() }.filterNot {
                    it.startsWith("//") || it.startsWith("*") || it.startsWith("/*")
                }
            writers.filter { writer -> code.any { writer in it } }.map { "${file.name}: $it" }
        }
        assertEquals(emptyList<String>(), found)
    }
}
