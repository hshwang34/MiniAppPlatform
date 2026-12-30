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

/**
 * @param words the sentence it was made from, or null if it isn't known. The Playground never shows it.
 * @param tagline what kind of app it is, in two or three words, or null if nobody wrote one.
 * @param pictures its first screen, for light and for dark. The one can stand in for the other.
 * @param widget its small widget with example data, as Home would show it.
 */
class Ready(
    val pkg: VerifiedPackage,
    val words: String?,
    val tagline: String?,
    private val pictures: Pair<String?, String?>,
    private val widget: String?,
    private val files: ReadyApps.Files,
    val open: () -> InputStream,
) {
    /** What a search looks in. It includes [words], although no card shows them. */
    val searched get() = listOfNotNull(pkg.manifest.name, tagline, words, pkg.manifest.about).joinToString(" ")

    /** A PNG file, or null if there is none. */
    fun picture(dark: Boolean): InputStream? =
        (if (dark) pictures.second ?: pictures.first else pictures.first ?: pictures.second)?.let(files::open)

    /** A PNG file for its card, which says the name below. A first screen has the name in it too, so it comes second. */
    fun cover(dark: Boolean): InputStream? = widget?.let(files::open) ?: picture(dark)
}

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

    suspend fun all(): List<Ready> =
        once.withLock { known ?: withContext(Dispatchers.IO) { read() }.also { known = it } }

    suspend fun find(packageId: String): Ready? = all().find { it.pkg.manifest.id == packageId }

    private fun read(): List<Ready> {
        val names = files.names()
        fun texts(name: String): Map<String, String> = if (name !in names) emptyMap() else try {
            Json.decodeFromString(files.open(name).use { it.readBytes().decodeToString() })
        } catch (_: SerializationException) {
            emptyMap()
        }
        val words = texts(WORDS)
        val taglines = texts(TAGLINES)
        // The taglines are in the order the apps are shown in. Apps without one come last.
        val order = taglines.keys.withIndex().associate { (i, id) -> id to i }
        return names.filter { it.endsWith(".miniapp") }.sorted().mapNotNull { name ->
            try {
                val pkg = files.open(name).use(reader::read)
                val id = pkg.manifest.id
                fun picture(end: String) = "$id$end".takeIf { it in names }
                Ready(
                    pkg,
                    words[id]?.takeIf(String::isNotBlank),
                    taglines[id]?.takeIf(String::isNotBlank),
                    picture(".png") to picture("-dark.png"),
                    picture("-widget.png"),
                    files,
                ) { files.open(name) }
            } catch (_: Refusal) {
                null
            } catch (_: IOException) {
                null
            }
        }.distinctBy { it.pkg.manifest.id }.sortedBy { order[it.pkg.manifest.id] ?: Int.MAX_VALUE }
    }

    /** The folder that the build puts into the app. */
    class Assets(private val context: Context) : Files {
        override fun names() = context.assets.list(FOLDER).orEmpty().toList()
        override fun open(name: String): InputStream = context.assets.open("$FOLDER/$name")
    }

    private companion object {
        const val FOLDER = "gallery"
        const val WORDS = "words.json"
        const val TAGLINES = "taglines.json"
    }
}
