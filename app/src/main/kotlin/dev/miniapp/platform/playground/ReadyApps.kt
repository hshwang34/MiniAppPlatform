package dev.miniapp.platform.playground

import android.content.Context
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.VerifiedPackage
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** @param words the sentence it was made from, or null if it isn't known. */
class Ready(val pkg: VerifiedPackage, val words: String?, val open: () -> InputStream)

/**
 * The apps that come with this build. Each one is a real package, and goes through the same checks as any other.
 * One that fails them is left out.
 */
class ReadyApps(private val reader: PackageReader, private val files: Files) {
    /** Where the packages are. */
    interface Files {
        fun names(): List<String>
        fun open(name: String): InputStream
    }

    private val once = Mutex()
    private var known: List<Ready>? = null

    suspend fun all(): List<Ready> = once.withLock { known ?: withContext(Dispatchers.IO) { read() }.also { known = it } }

    suspend fun find(packageId: String): Ready? = all().find { it.pkg.manifest.id == packageId }

    private fun read(): List<Ready> {
        val names = files.names()
        val words: Map<String, String> = if (WORDS !in names) emptyMap() else try {
            Json.decodeFromString(files.open(WORDS).use { it.readBytes().decodeToString() })
        } catch (_: SerializationException) {
            emptyMap()
        }
        return names.filter { it.endsWith(".miniapp") }.sorted().mapNotNull { name ->
            try {
                val pkg = files.open(name).use(reader::read)
                Ready(pkg, words[pkg.manifest.id]?.takeIf(String::isNotBlank)) { files.open(name) }
            } catch (_: Refusal) {
                null
            } catch (_: IOException) {
                null
            }
        }.distinctBy { it.pkg.manifest.id }.sortedBy { it.words == null } // A card says more with its sentence.
    }

    /** The folder that the build puts into the app. */
    class Assets(private val context: Context) : Files {
        override fun names() = context.assets.list(FOLDER).orEmpty().toList()
        override fun open(name: String): InputStream = context.assets.open("$FOLDER/$name")
    }

    private companion object {
        const val FOLDER = "gallery"
        const val WORDS = "words.json"
    }
}
