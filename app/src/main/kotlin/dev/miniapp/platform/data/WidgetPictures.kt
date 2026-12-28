package dev.miniapp.platform.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.WidgetFacts
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Everything a picture of an app's widget was drawn for. The picture is right only while all of it is the same.
 *
 * @property stamp differs after every save and undo in the app.
 * @property date the local day, because a widget may say "today".
 * @property textSize in percent of the normal one.
 * @property wide the size the page was told. [width] and [height] are the picture's, in pixels.
 * @property where what shows the picture, if not the app's tile on Home: a widget on the phone's home screen has a
 * size of its own, and its picture must not take the place of the tile's.
 */
data class WidgetKey(
    val appId: String,
    val revision: String,
    val stamp: String,
    val date: String,
    val dark: Boolean,
    val textSize: Int,
    val wide: Boolean,
    val width: Int,
    val height: Int,
    val where: String = "",
) {
    /** One tile's picture in light or in dark. Only one is kept for each. */
    internal val place get() = "$where${if (wide) "wide" else "small"}-${if (dark) "dark" else "light"}"

    /** The same for every picture that shows the same saved items in the same version of the app. */
    val state get() = Triple(appId, revision, stamp)

    internal val fileName: String
        get() {
            val all = listOf(appId, revision, stamp, date, dark, textSize, wide, width, height, where).joinToString("\u0000")
            val hash = MessageDigest.getInstance("SHA-256").digest(all.encodeToByteArray())
            return place + "-" + hash.take(16).joinToString("") { "%02x".format(it) }
        }
}

/**
 * A kept picture of a widget.
 *
 * @property facts what the widget said about its picture. Cut and made visible before it came here.
 * @property current false for one that was drawn for something else. It may only be shown dimmed, while a new one is drawn.
 */
class KeptWidget(val file: File, val facts: WidgetFacts, val current: Boolean) {
    val label get() = facts.label

    /** The picture alone. */
    fun open(): InputStream = DataInputStream(file.inputStream().buffered()).also { input ->
        val words = input.readInt()
        if (words !in 0..WidgetPictures.LONGEST_FACTS_BYTES) throw IOException("Not a kept picture")
        input.readFully(ByteArray(words))
    }
}

/**
 * The pictures that apps drew for their tiles. They show what someone saved. So they stay in the platform's private
 * storage, are never backed up, and go when the app goes. Losing one does no harm: it is drawn again.
 */
@Singleton
class WidgetPictures(private val root: File) : KeptForApps {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "widgets"))

    private val lock = Mutex()
    /** Removed since the process started. A picture that was still being drawn when its app went is not kept. */
    private val gone = mutableSetOf<String>()
    private val _version = MutableStateFlow(0)
    /** Goes up whenever there is a new picture. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Keeps the picture for exactly [key], in place of the one this tile had in the same light or dark. */
    suspend fun keep(key: WidgetKey, facts: WidgetFacts, write: (OutputStream) -> Unit) = onDisk {
        if (key.appId in gone) return@onDisk
        val folder = File(root, key.appId)
        folder.mkdirs()
        // Under another name first, so a half written one is never shown.
        val draft = File(folder, "draft")
        DataOutputStream(draft.outputStream().buffered()).use { out ->
            val words = facts.encode().encodeToByteArray()
            out.writeInt(words.size)
            out.write(words)
            write(out)
        }
        val kept = File(folder, key.fileName)
        val older = folder.listFiles().orEmpty().filter { it.name.startsWith(key.place + "-") && it != kept }
        if (!draft.renameTo(kept)) throw IOException("Could not keep the picture")
        older.forEach { it.delete() }
        _version.update { it + 1 }
    }

    /**
     * The picture for [key], or the one this tile had before in the same light or dark, marked as not current. Null
     * if there is neither.
     */
    suspend fun find(key: WidgetKey): KeptWidget? = onDisk {
        val folder = File(root, key.appId)
        val exact = File(folder, key.fileName)
        val file = exact.takeIf { it.isFile }
            ?: folder.listFiles().orEmpty().filter { it.name.startsWith(key.place + "-") }.maxByOrNull { it.lastModified() }
            ?: return@onDisk null
        read(file, current = file == exact)
    }

    /** Null for half of a file, after a full disk, and for one from before widgets had buttons. Both are drawn again. */
    private fun read(file: File, current: Boolean): KeptWidget? = try {
        val words = DataInputStream(file.inputStream().buffered()).use { input ->
            val size = input.readInt()
            if (size !in 0..LONGEST_FACTS_BYTES) throw IOException("Not a kept picture")
            ByteArray(size).also(input::readFully).decodeToString()
        }
        KeptWidget(file, WidgetFacts.parse(words) ?: throw IOException("Not a kept picture"), current)
    } catch (_: IOException) {
        file.delete()
        null
    }

    /** What the app's small tile on Home last showed in light or in dark, or its wide one. Null if it never drew any. */
    suspend fun latest(appId: String, dark: Boolean): KeptWidget? = onDisk {
        val files = File(root, appId).listFiles().orEmpty()
        val look = if (dark) "dark" else "light"
        listOf("small-$look-", "wide-$look-").firstNotNullOfOrNull { place -> files.filter { it.name.startsWith(place) }.maxByOrNull { it.lastModified() } }
            ?.let { read(it, current = false) }
    }

    /** Deletes the pictures of every app that isn't here any more. */
    suspend fun keepOnly(appIds: Set<String>) = onDisk {
        root.listFiles().orEmpty().filter { it.name !in appIds }.forEach { it.deleteRecursively() }
    }

    override suspend fun appIds(): Set<String> = onDisk { root.list().orEmpty().toSet() }

    override suspend fun forget(appId: String) = onDisk {
        gone += appId
        File(root, appId).deleteRecursively()
        Unit
    }

    private suspend fun <T> onDisk(block: () -> T): T = lock.withLock { withContext(Dispatchers.IO) { block() } }

    internal companion object {
        /** More than any widget's facts ever need. */
        const val LONGEST_FACTS_BYTES = 32 * 1024
    }
}
