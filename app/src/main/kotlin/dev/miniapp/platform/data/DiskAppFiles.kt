package dev.miniapp.platform.data

import android.content.Context
import android.system.Os
import android.system.OsConstants
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AppFiles
import dev.miniapp.core.InstalledApp
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps verified web files in the platform's private storage, one folder per app revision. */
class DiskAppFiles(private val root: File) : AppFiles {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "miniapps"))

    fun folder(app: InstalledApp) = File(File(root, app.appId), app.revision)

    override suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>) =
        withContext(Dispatchers.IO) {
            val target = File(File(root, appId), revision)
            // Written under another name first, so a stopped install never looks complete.
            val draft = File(target.parentFile, "$revision.draft")
            draft.deleteRecursively()
            for ((path, bytes) in files) {
                val file = File(draft, path)
                file.parentFile!!.mkdirs()
                // On storage before the database says that the app is installed.
                file.outputStream().use {
                    it.write(bytes)
                    it.fd.sync()
                }
            }
            target.deleteRecursively()
            if (!draft.renameTo(target)) throw IOException("Could not store the app's files")
            sync(target.parentFile!!)
        }

    /** Makes a rename inside [folder] last through a power loss. */
    private fun sync(folder: File) {
        val descriptor = Os.open(folder.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(descriptor)
        } finally {
            Os.close(descriptor)
        }
    }

    override suspend fun deleteOtherRevisions(appId: String, keep: String) = withContext(Dispatchers.IO) {
        File(root, appId).listFiles().orEmpty().filter { it.name != keep }.forEach { it.deleteRecursively() }
    }

    override suspend fun keepOnly(appIds: Set<String>) = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().filter { it.name !in appIds }.forEach { it.deleteRecursively() }
    }
}
