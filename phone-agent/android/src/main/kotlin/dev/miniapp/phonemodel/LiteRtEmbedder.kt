package dev.miniapp.phonemodel

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import dev.miniapp.harness.search.Embedder
import dev.miniapp.harness.search.Kind
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Turns sentences into numbers that are close when the meaning is close. Freed like the other model. */
internal class LiteRtEmbedder(
    private val files: ModelFiles,
    private val file: ModelFile,
    private val prepared: File,
    scope: CoroutineScope,
    idleMillis: Long,
) : Embedder {
    override val name = "lfm25-embedding-350m-wi8fc"
    private val thread = Dispatchers.IO.limitedParallelism(1)
    private val kept = Kept(scope, idleMillis) {
        withContext(thread) {
            val config = EmbeddingEngineConfig(
                files.check(file).path,
                Backend.CPU(threadCount = 4),
                cacheDir = prepared.also { it.mkdirs() }.path,
            )
            native { EmbeddingEngine(config).also { it.initialize() } }
        }
    }

    fun state(): ModelState = files.state(file)

    val isLoaded get() = kept.isLoaded

    /** @throws NoModel */
    suspend fun load() = kept.use { }

    /** It never loads the model, because there may be no memory for both. Then it fails, and the search uses words only. */
    override suspend fun embed(texts: List<String>, kind: Kind): List<FloatArray> =
        kept.use(mayLoad = false) { engine ->
            withContext(thread) {
                texts.map {
                    ensureActive()
                    engine.computeEmbedding(listOf(InputData.Text(marked(it, kind)))).embedding
                }
            }
        }

    fun letGo() = kept.letGo()

    suspend fun free() = kept.free()

    companion object {
        /** The model was trained to tell them apart by these words. */
        fun marked(text: String, kind: Kind) = when (kind) {
            Kind.QUERY -> "query: $text"
            Kind.DOCUMENT -> "document: $text"
        }
    }
}
