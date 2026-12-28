package dev.miniapp.platform.data

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Something kept for each app that can fail to be deleted, and that nobody can or should list at every start. So a note
 * for each app that is being removed stays in [root] until [delete] has worked, also in a later process.
 *
 * @param delete returns false when it has to be tried again after a restart.
 */
class LeftToDelete(private val root: File, private val delete: suspend (appId: String) -> Boolean) : KeptForApps {
    override suspend fun before(appId: String) = note(appId)

    override suspend fun appIds(): Set<String> = withContext(Dispatchers.IO) { root.list().orEmpty().toSet() }

    override suspend fun forget(appId: String) {
        var deleted = false
        try {
            deleted = delete(appId)
        } finally {
            // Again, because a full disk may have had no room for the note before the app went.
            if (deleted) withContext(Dispatchers.IO) { File(root, appId).delete() } else note(appId)
        }
    }

    private suspend fun note(appId: String) = withContext(Dispatchers.IO) {
        root.mkdirs()
        File(root, appId).createNewFile()
        Unit
    }
}
