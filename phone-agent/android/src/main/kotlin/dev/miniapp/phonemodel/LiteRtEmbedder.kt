package dev.miniapp.phonemodel

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Turns sentences into numbers that are close when the meaning is close. Loaded and freed like the other model. */
class LiteRtEmbedder internal constructor(
    private val files: ModelFiles,
    private val file: ModelFile,
    private val prepared: File,
    scope: CoroutineScope,
    idleMillis: Long,
) {
    private val thread = Dispatchers.IO.limitedParallelism(1)
    private val kept = Kept(scope, idleMillis) {
        withContext(thread) {
            val config = EmbeddingEngineConfig(
                files.check(file).path, Backend.CPU(threadCount = 4), cacheDir = prepared.also { it.mkdirs() }.path,
            )
            native { EmbeddingEngine(config).also { it.initialize() } }
        }
    }

    fun state(): ModelState = files.state(file)

    /**
     * One list of numbers for each text.
     *
     * @param query for what a person said. What is searched is a document, and the model was trained to tell them apart.
     * @throws NoModel
     */
    suspend fun embed(texts: List<String>, query: Boolean): List<FloatArray> = if (texts.isEmpty()) emptyList() else kept.use { engine ->
        withContext(thread) {
            texts.map {
                ensureActive()
                engine.computeEmbedding(listOf(InputData.Text(marked(it, query)))).embedding
            }
        }
    }

    fun letGo() = kept.letGo()

    companion object {
        internal fun marked(text: String, query: Boolean) = (if (query) "query: " else "document: ") + text
    }
}
