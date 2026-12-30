package dev.miniapp.harness.search

import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.ToolFinder
import dev.miniapp.harness.Turn
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Finds the few tools for a request among all that the assistant may use, by words and by meaning.
 *
 * It looks at the installed apps and their access on every request, so an update, a removal or a change of access counts
 * at once. The vectors of new texts take longer. [learn] computes them, and until then only the words count.
 *
 * @param embedder null while the model isn't loaded. Without it only the words count.
 * @param requestAverage what all requests have in common for this model, see [ByMeaning].
 * @param limit how many tools the model gets, besides undo.
 */
class ToolSearch(
    private val tools: GatewayTools,
    private val embedder: () -> Embedder?,
    private val vectors: VectorStore,
    private val requestAverage: FloatArray = lfm25RequestAverage(),
    private val limit: Int = 8,
) : ToolFinder {
    private class Index(val cards: List<Card>) {
        val ranking = Ranking(cards)
        val needed = ByMeaning.needed(cards)
        /** With the name of the model that it was made for. */
        @Volatile var meaning: Pair<String, ByMeaning>? = null
    }

    @Volatile private var index: Index? = null
    private val learning = Mutex()

    override suspend fun find(said: String, before: List<Turn>): List<AgentTool> =
        tools.listed(rank(said, before), limit, said, before.filterIsInstance<Turn.Person>().lastOrNull()?.said)

    /** The names of the tools, best first. */
    suspend fun rank(said: String, before: List<Turn> = emptyList()): List<String> = withContext(Dispatchers.Default) {
        val index = index()
        val asked = Asked(
            said,
            before.filterIsInstance<Turn.Person>().map { it.said }.asReversed(),
            before.filterIsInstance<Turn.Used>().map { it.call.tool }.asReversed(),
        )
        val close = try {
            embedder()?.let { model ->
                meaning(index, model.name)?.let { it to model.checked(listOf(said), Kind.QUERY).single() }
            }
        } catch (_: Exception) {
            // The search by words still works. A person who stopped waiting is something else.
            currentCoroutineContext().ensureActive()
            null
        }
        index.ranking.rank(asked, close?.first, close?.second)
    }

    /**
     * Computes the vectors that are missing and forgets those that no tool needs. Call it when the model is loaded, and
     * after an app was installed, updated or removed, or its access changed. What was computed stays, so it can be stopped
     * at any time.
     *
     * @return true when the search by meaning is ready. False without a model.
     * @throws Exception what the embedder or the store threw.
     */
    suspend fun learn(): Boolean = withContext(Dispatchers.Default) {
        learning.withLock {
            val model = embedder() ?: return@withLock false
            val index = index()
            val needed = index.needed.associateBy { it.key(model.name) }
            vectors.keepOnly(needed.keys)
            val missing = needed - vectors.get(needed.keys).keys
            for ((kind, texts) in missing.entries.groupBy { it.value.kind }) {
                // In small lots, so that a request doesn't wait long for the model.
                for (some in texts.chunked(LOT)) {
                    val new = model.checked(some.map { it.value.text }, kind)
                    vectors.put(some.map { it.key }.zip(new).toMap())
                }
            }
            meaning(index, model.name) != null
        }
    }

    private suspend fun index(): Index {
        val cards = tools.cards()
        return index?.takeIf { it.cards == cards } ?: Index(cards).also { index = it }
    }

    /** Null while a vector is missing. Half of the tools with a meaning would put the others behind them. */
    private suspend fun meaning(index: Index, model: String): ByMeaning? {
        index.meaning?.let { (name, meaning) -> if (name == model) return meaning }
        val keys = index.needed.associateWith { it.key(model) }
        val known = vectors.get(keys.values.toSet())
        if (known.size < keys.size || known.values.any { it.size != requestAverage.size }) return null
        return ByMeaning(
            index.cards,
            keys.mapValues {
                known.getValue(it.value)
            },
            requestAverage,
        ).also { index.meaning = model to it }
    }

    private fun ToEmbed.key(model: String) = VectorStore.key(model, text, kind)

    private suspend fun Embedder.checked(texts: List<String>, kind: Kind): List<FloatArray> =
        embed(texts, kind).also { new ->
            check(new.size == texts.size && new.all { it.size == requestAverage.size && it.all(Float::isFinite) }) {
                "$name gave vectors that can't be used"
            }
        }

    companion object {
        private const val LOT = 16

        /** Made by `phone-agent/search/make_average.py` from 296 general requests, with LFM2.5-Embedding-350M. */
        fun lfm25RequestAverage(): FloatArray {
            val bytes =
                checkNotNull(
                    ToolSearch::class.java.getResourceAsStream("/dev/miniapp/harness/search/request-average-lfm25.f32"),
                ).use { it.readBytes() }
            return FloatArray(bytes.size / Float.SIZE_BYTES).also {
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
            }
        }
    }
}
