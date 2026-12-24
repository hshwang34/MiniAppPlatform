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

    /** @param at when it was taken, from the same clock as the changes that it is compared with. */
    suspend fun keep(appId: String, dark: Boolean, at: Long, write: (OutputStream) -> Unit) = onDisk {
        if (appId in gone) return@onDisk
        val folder = File(root, appId)
        folder.mkdirs()
        // Under another name first, so a half written one is never shown.
        val draft = File(folder, "draft")
        draft.outputStream().use(write)
        val older = folder.pictures(dark)
        if (!draft.renameTo(File(folder, "${mode(dark)}-$at"))) throw IOException("Could not keep the picture")
        older.filter { it.at != at }.forEach { it.file.delete() }
        _version.update { it + 1 }
    }

    /**
     * @param changedAt when what the app shows may last have changed. An older picture could show something that the
     * person has deleted since, so it goes as well.
     */
    suspend fun find(appId: String, dark: Boolean, changedAt: Long): File? = onDisk {
        val folder = File(root, appId)
        for (old in folder.pictures(true) + folder.pictures(false)) if (old.at < changedAt) old.file.delete()
        folder.pictures(dark).maxByOrNull { it.at }?.file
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

    private class Kept(val file: File, val at: Long)

    private fun File.pictures(dark: Boolean): List<Kept> = listFiles().orEmpty().mapNotNull { file ->
        val (mode, at) = file.name.split('-').takeIf { it.size == 2 } ?: return@mapNotNull null
        if (mode == mode(dark)) at.toLongOrNull()?.let { Kept(file, it) } else null
    }

    private fun mode(dark: Boolean) = if (dark) "dark" else "light"

    private suspend fun <T> onDisk(block: () -> T): T = lock.withLock { withContext(Dispatchers.IO) { block() } }
}
