package dev.miniapp.platform.assistant

import dev.miniapp.core.Gateway
import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.ToolFinder
import dev.miniapp.harness.Turn
import dev.miniapp.harness.search.ToolSearch
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.phonemodel.SearchModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Finds the tools for a request. It always searches by words, and also by meaning while there is a model for that and
 * memory to hold it.
 */
class PhoneSearch(
    tools: GatewayTools,
    vectors: VectorStore,
    private val gateway: Gateway,
    private val model: SearchModel,
    private val scope: CoroutineScope,
) : ToolFinder {
    private val search = ToolSearch(tools, { model.loaded }, vectors)
    private var learning: Job? = null

    override suspend fun find(said: String, before: List<Turn>): List<AgentTool> = search.find(said, before)

    /**
     * Loads the model and learns the tools, in the background. Call it when the model that answers is loaded, because
     * that one comes first. As long as the model stays loaded, changed apps and access are learned too.
     */
    @Synchronized
    fun prepare() {
        learning?.cancel()
        learning = scope.launch {
            quietly { model.prepare() }
            gateway.version.takeWhile { model.loaded != null }.collect { quietly { search.learn() } }
        }
    }

    /** The search by words goes on whatever fails here, and the next change tries again. */
    private suspend fun quietly(block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
