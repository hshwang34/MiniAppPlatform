package dev.miniapp.platform.install

import dev.miniapp.core.Gateway
import dev.miniapp.platform.data.KeptForApps
import dev.miniapp.platform.logQuietly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The one way to remove an app, for the person only. The gateway decides in one step, and until then nothing of the
 * app is touched. What is kept outside its database goes right after that. If the process ends in between, [finish]
 * does the rest at the next start.
 *
 * @param places everything outside the database that is kept for apps.
 */
class Remover(
    private val gateway: Gateway,
    private val places: List<KeptForApps>,
) {
    /** Goes on when the screen that asked for it closes. */
    suspend fun remove(appId: String) = withContext(NonCancellable) {
        gateway.app(appId)
        // Nothing here may stop a removal. It is often how a person makes room on a full disk.
        for (place in places) orLater { place.before(appId) }
        gateway.remove(appId)
        for (place in places) orLater { place.forget(appId) }
    }

    /** Deletes what a stopped removal left. Call it once when the process starts. */
    suspend fun finish() {
        orLater { gateway.deleteLeftFiles() }
        for (place in places) orLater {
            // In this order. An app that is installed in between is then not taken for a removed one.
            val kept = place.appIds()
            val installed = gateway.apps().map { it.appId }.toSet()
            for (appId in kept - installed) place.forget(appId)
        }
    }

    /** The app is gone already. What can't be deleted now can be at the next start, and must not hold up the rest. */
    private suspend fun orLater(block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logQuietly("Remover", e)
    }
}
