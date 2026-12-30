package dev.miniapp.platform.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A picture of what each app showed when the person left it, for its tile. There is one for light and one for dark.
 *
 * They show what someone saved. So they stay in the platform's private storage, are never backed up, and go when the
 * app goes. Losing one does no harm.
 */
@Singleton
class LastScreens private constructor(private val pictures: PictureFolders) : KeptForApps by pictures {
    constructor(root: File) : this(PictureFolders(root))
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "last-screens"))

    /** Goes up whenever there is a new picture. */
    val version get() = pictures.version

    /**
     * @param at when it was taken, from the same clock as the changes that it is compared with.
     * @param textSize the text size it was taken at, in percent of the normal one.
     */
    suspend fun keep(
        appId: String,
        dark: Boolean,
        at: Long,
        textSize: Int = NORMAL_TEXT,
        write: (OutputStream) -> Unit,
    ) = pictures.keep(appId, "${mode(dark)}-$at-$textSize", replaces = { read(it)?.dark == dark }, write)

    /**
     * The picture to show now, or null if none is true any more.
     *
     * @param changedAt when what the app shows may last have changed. An older picture could show something that the
     * person has deleted since, so it goes as well.
     */
    suspend fun find(appId: String, dark: Boolean, changedAt: Long, textSize: Int = NORMAL_TEXT): LastScreen? =
        pictures.inFolder(appId) { folder ->
            val all = folder.listFiles().orEmpty().mapNotNull(::read)
            for (old in all) if (old.at < changedAt) old.file.delete()
            choose(all, dark, textSize, changedAt)
        }

    /** Deletes the pictures of every app that isn't here any more. */
    suspend fun keepOnly(appIds: Set<String>) = pictures.keepOnly(appIds)

    /** Null for a file that is no picture. */
    private fun read(file: File): LastScreen? {
        val parts = file.name.split('-')
        val dark = when (parts[0]) {
            mode(true) -> true;
            mode(false) -> false;
            else -> return null
        }
        // One from before the text size was kept was taken at an unknown size, and counts as the normal one.
        val textSize = if (parts.size == 2) NORMAL_TEXT else parts.getOrNull(2)?.toIntOrNull()?.takeIf {
            parts.size == 3
        } ?: return null
        return parts[1].toLongOrNull()?.let { LastScreen(file, dark, it, textSize) }
    }

    private fun mode(dark: Boolean) = if (dark) "dark" else "light"
}

/** The text size that Android calls normal, in percent. */
const val NORMAL_TEXT = 100

/**
 * A picture of what an app last showed.
 *
 * @property exact false for one that was taken at another text size. What it shows is still true, but the app's page
 * would not look like it now.
 */
class LastScreen(val file: File, val dark: Boolean, val at: Long, val textSize: Int, val exact: Boolean = true)

/**
 * Which of an app's pictures a tile shows. One from before the last change is never shown: what it shows may be gone.
 * Nor is one from the other of light and dark, which would stand on the board as a block of the wrong color. One at
 * another text size is still true and stays until the app is opened again. Null means that the tile says in words
 * what is saved.
 */
internal fun choose(pictures: List<LastScreen>, dark: Boolean, textSize: Int, changedAt: Long): LastScreen? {
    val best = pictures.filter { it.at >= changedAt && it.dark == dark }
        .maxWithOrNull(compareBy<LastScreen>({ it.textSize == textSize }, { it.at })) ?: return null
    return LastScreen(best.file, best.dark, best.at, best.textSize, exact = best.textSize == textSize)
}
