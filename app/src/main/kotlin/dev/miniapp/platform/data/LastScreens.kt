package dev.miniapp.platform.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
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
 * A picture of what each app showed when the person left it, for its tile. There is one for light and one for dark.
 *
 * They show what someone saved. So they stay in the platform's private storage, are never backed up, and go when the
 * app goes. Losing one does no harm.
 */
@Singleton
class LastScreens(private val root: File) : KeptForApps {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "last-screens"))

    private val lock = Mutex()
    /** Removed since the process started. A picture that was still being made when its app went is not kept. */
    private val gone = mutableSetOf<String>()
    private val _version = MutableStateFlow(0)
    /** Goes up whenever there is a new picture. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /**
     * @param at when it was taken, from the same clock as the changes that it is compared with.
     * @param textSize the text size it was taken at, in percent of the normal one.
     */
    suspend fun keep(appId: String, dark: Boolean, at: Long, textSize: Int = NORMAL_TEXT, write: (OutputStream) -> Unit) = onDisk {
        if (appId in gone) return@onDisk
        val folder = File(root, appId)
        folder.mkdirs()
        // Under another name first, so a half written one is never shown.
        val draft = File(folder, "draft")
        draft.outputStream().use(write)
        val older = folder.pictures().filter { it.dark == dark }
        val kept = File(folder, "${mode(dark)}-$at-$textSize")
        if (!draft.renameTo(kept)) throw IOException("Could not keep the picture")
        older.filter { it.file != kept }.forEach { it.file.delete() }
        _version.update { it + 1 }
    }

    /**
     * The picture to show now, or null if none is true any more.
     *
     * @param changedAt when what the app shows may last have changed. An older picture could show something that the
     * person has deleted since, so it goes as well.
     */
    suspend fun find(appId: String, dark: Boolean, changedAt: Long, textSize: Int = NORMAL_TEXT): LastScreen? = onDisk {
        val all = File(root, appId).pictures()
        for (old in all) if (old.at < changedAt) old.file.delete()
        choose(all, dark, textSize, changedAt)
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

    private fun File.pictures(): List<LastScreen> = listFiles().orEmpty().mapNotNull { file ->
        val parts = file.name.split('-')
        val dark = when (parts[0]) { mode(true) -> true; mode(false) -> false; else -> return@mapNotNull null }
        // One from before the text size was kept was taken at an unknown size, and counts as the normal one.
        val textSize = if (parts.size == 2) NORMAL_TEXT else parts.getOrNull(2)?.toIntOrNull()?.takeIf { parts.size == 3 } ?: return@mapNotNull null
        parts[1].toLongOrNull()?.let { LastScreen(file, dark, it, textSize) }
    }

    private fun mode(dark: Boolean) = if (dark) "dark" else "light"

    private suspend fun <T> onDisk(block: () -> T): T = lock.withLock { withContext(Dispatchers.IO) { block() } }
}

/** The text size that Android calls normal, in percent. */
const val NORMAL_TEXT = 100

/**
 * A picture of what an app last showed.
 *
 * @property exact false for one that was taken in the other of light and dark, or at another text size. What it shows
 * is still true, but the app's page would not look like it now.
 */
class LastScreen(val file: File, val dark: Boolean, val at: Long, val textSize: Int, val exact: Boolean = true)

/**
 * Which of an app's pictures a tile shows. One from before the last change is never shown: what it shows may be gone.
 * One that only looks different, because light and dark or the text size has changed since, is still true and stays
 * until the app is opened again. Null means that the tile says in words what is saved.
 */
internal fun choose(pictures: List<LastScreen>, dark: Boolean, textSize: Int, changedAt: Long): LastScreen? {
    val best = pictures.filter { it.at >= changedAt }
        .maxWithOrNull(compareBy<LastScreen>({ it.dark == dark }, { it.textSize == textSize }, { it.at })) ?: return null
    return LastScreen(best.file, best.dark, best.at, best.textSize, exact = best.dark == dark && best.textSize == textSize)
}
