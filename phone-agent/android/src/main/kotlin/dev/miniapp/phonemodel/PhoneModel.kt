package dev.miniapp.phonemodel

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dev.miniapp.harness.Prompt
import dev.miniapp.harness.Runtime
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The model that answers, as the app sees it. */
interface PhoneModel : Runtime {
    /** Quick, and never loads anything. */
    fun state(): ModelState

    val isLoaded: Boolean

    /**
     * Loads the model, which takes seconds. Without this, the first prompt does it.
     *
     * @throws NoModel
     */
    suspend fun load()
}

/** A loaded model file. Its functions block. */
internal interface Loaded : AutoCloseable {
    fun answer(prompt: Prompt): String

    /** Ends the answer under way, if there is one. It is called from another thread. */
    fun stop()
}

/** Loads the model file on first use and gives it one prompt at a time. */
internal class FileModel(
    private val files: ModelFiles,
    private val file: ModelFile,
    scope: CoroutineScope,
    idleMillis: Long,
    private val thread: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val open: (File) -> Loaded,
) : PhoneModel {
    private val kept = Kept(scope, idleMillis) { withContext(thread) { open(files.check(file)) } }

    override fun state(): ModelState =
        files.state(file).let { if (it == ModelState.READY && kept.isLoading) ModelState.LOADING else it }

    override val isLoaded get() = kept.isLoaded

    override suspend fun load() = kept.use { }

    fun letGo() = kept.letGo()

    override suspend fun generate(prompt: Prompt): String = kept.use { model ->
        coroutineScope {
            // Caught inside, because a model that is stopped can fail, and that must not hide that it was stopped.
            val answer = async(thread) { runCatching { model.answer(prompt) } }
            try {
                answer.await().getOrThrow()
            } catch (e: CancellationException) {
                // Again and again, because the answer may not have begun yet when it is stopped the first time.
                withContext(NonCancellable) {
                    while (!answer.isCompleted) {
                        model.stop()
                        delay(STOP_AGAIN_MILLIS)
                    }
                }
                throw e
            }
        }
    }

    private companion object {
        const val STOP_AGAIN_MILLIS = 100L
    }
}

/** The model files on this phone, ready to use. One for the whole app, because each model takes much memory. */
class PhoneModels(
    context: Context,
    scope: CoroutineScope,
    /**
     * A new engine for every prompt, as on the laptop. It is much slower. One engine for all prompts is only right if
     * nothing is carried from one conversation into the next, which PhoneModelTest in `app` compares.
     */
    newEngineForEachPrompt: Boolean = false,
) {
    private val files = ModelFiles(File(context.filesDir, FOLDER))
    // The library keeps a prepared copy of the weights there, as large as the model. Android may delete it.
    private val prepared = File(context.cacheDir, FOLDER)

    private val fileModel = FileModel(files, ModelFile.ASSISTANT, scope, IDLE_MILLIS) { path ->
        LiteRtModel(path, prepared.also { it.mkdirs() }, newEngineForEachPrompt)
    }
    val assistant: PhoneModel get() = fileModel
    val embedder = LiteRtEmbedder(files, ModelFile.SEARCH, prepared, scope, IDLE_MILLIS)

    init {
        context.applicationContext.registerComponentCallbacks(object : ComponentCallbacks2 {
            // Hidden is no reason: the assistant is always used over another app. Older versions of Android also send
            // milder warnings, which loading the model would cause by itself.
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) letGo()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Android still calls it.")
            override fun onLowMemory() = letGo()
        })
    }

    /** Frees the memory, after the prompt that is under way. */
    fun letGo() {
        fileModel.letGo()
        embedder.letGo()
    }

    companion object {
        /** In the app's own files, where no other app can reach it. */
        const val FOLDER = "models"
        const val IDLE_MILLIS = 5 * 60_000L
    }
}
