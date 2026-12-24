package dev.miniapp.platform.install

import dev.miniapp.core.Gateway
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.platform.data.KeptForApps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The one way to remove an app, for the person only. The gateway decides in one step, and until then nothing of the
 * app is touched. What is kept outside its database goes right after that. If the process ends in between, [finish]
 * does the rest at the next start.
 *
 * @param searchWords what the assistant learned from the descriptions of all apps, to find their tools.
 */
class Remover(
    private val gateway: Gateway,
    private val searchWords: VectorStore,
    private val places: List<KeptForApps>,
) {
    /** Goes on when the screen that asked for it closes. */
    suspend fun remove(appId: String) = withContext(NonCancellable) {
        // Nobody can tell which app they belong to, so all of them go. That does no harm if the app stays: the
        // assistant finds its tools by words alone until it has learned them again. So this can come first.
        gateway.app(appId)
        searchWords.keepOnly(emptySet())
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
    } catch (_: Exception) {
    }
}
