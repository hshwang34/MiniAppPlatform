package dev.miniapp.platform.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Pictures in a folder for each app. One thing at a time, and away from the main thread. */
internal class PictureFolders(private val root: File) : KeptForApps {
    private val lock = Mutex()
    /** Removed since the process started. A picture that was still being made when its app went is not kept. */
    private val gone = mutableSetOf<String>()
    private val _version = MutableStateFlow(0)
    /** Goes up whenever there is a new picture. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Keeps a picture as [name], in place of those that [replaces] picks. */
    suspend fun keep(appId: String, name: String, replaces: (File) -> Boolean, write: (OutputStream) -> Unit) = onDisk {
        if (appId in gone) return@onDisk
        val folder = File(root, appId)
        folder.mkdirs()
        // Under another name first, so a half written one is never shown.
        val draft = File(folder, "draft")
        draft.outputStream().buffered().use(write)
        val kept = File(folder, name)
        val older = folder.listFiles().orEmpty().filter { it != draft && it != kept && replaces(it) }
        if (!draft.renameTo(kept)) throw IOException("Could not keep the picture")
        older.forEach { it.delete() }
        _version.update { it + 1 }
    }

    /** Runs [block] with the app's folder, which may not exist. */
    suspend fun <T> inFolder(appId: String, block: (File) -> T): T = onDisk { block(File(root, appId)) }

    /** Deletes the pictures of every app that isn't here any more. */
    suspend fun keepOnly(appIds: Set<String>) = onDisk {
        root.listFiles().orEmpty().filter { it.name !in appIds }.forEach { it.deleteRecursively() }
    }

    /** Deletes the pictures that [unwanted] picks, in every app. */
    suspend fun delete(unwanted: (File) -> Boolean) = onDisk {
        root.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().asList() }.filter(unwanted).forEach {
            it.delete()
        }
    }

    override suspend fun appIds(): Set<String> = onDisk { root.list().orEmpty().toSet() }

    override suspend fun forget(appId: String) = onDisk {
        gone += appId
        File(root, appId).deleteRecursively()
        Unit
    }

    private suspend fun <T> onDisk(block: () -> T): T = lock.withLock { withContext(Dispatchers.IO) { block() } }
}
