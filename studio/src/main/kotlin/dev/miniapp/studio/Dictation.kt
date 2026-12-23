package dev.miniapp.studio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal sealed interface DictationState {
    data object Off : DictationState

    /** @param words what was understood so far. It can still change, so it is shown in blue. */
    data class Listening(val words: String = "", val finishing: Boolean = false) : DictationState

    data class Problem(val kind: DictationProblem) : DictationState
}

internal enum class DictationProblem { NO_SERVICE, REFUSED, NO_WORDS, BUSY, NO_LANGUAGE, FAILED }

/**
 * Turns speech into text. It only ever hands over words. Whoever uses it puts them in the message field, where
 * the person can change them. Call everything on the main thread.
 */
internal interface Dictation {
    val state: StateFlow<DictationState>

    /** Where the sound may go, or null when this phone has no speech service. */
    val service: SpeechService?

    /** Whether the person lets this app use the microphone. */
    val allowed: Boolean

    /** Needs [allowed]. [onWords] gets the final words, once, and only if there are any. */
    fun start(onWords: (String) -> Unit)

    /** Stops listening and hands over what was said. */
    fun stop()

    /** Stops at once, because the screen is going away, and hands over the words understood so far. */
    fun leave()

    fun refused()

    fun dismissProblem()
}

internal enum class SpeechService {
    /** The sound never leaves the phone. */
    ON_DEVICE,

    /** The phone's chosen service, which may send the sound to its maker. */
    PHONE,
}

internal class AndroidDictation(private val context: Context) : Dictation {
    override val state = MutableStateFlow<DictationState>(DictationState.Off)
    private var recognizer: SpeechRecognizer? = null
    private var onWords: ((String) -> Unit)? = null

    override val service: SpeechService?
        get() = when {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context) -> SpeechService.ON_DEVICE
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechService.PHONE
            else -> null
        }

    override val allowed
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun start(onWords: (String) -> Unit) {
        if (state.value is DictationState.Listening) return
        val recognizer = when (service) {
            SpeechService.ON_DEVICE -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechService.PHONE -> SpeechRecognizer.createSpeechRecognizer(context)
            null -> {
                state.value = DictationState.Problem(DictationProblem.NO_SERVICE)
                return
            }
        }
        this.recognizer = recognizer
        this.onWords = onWords
        state.value = DictationState.Listening()
        recognizer.setRecognitionListener(Listener(recognizer))
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true),
        )
    }

    override fun stop() {
        val listening = state.value as? DictationState.Listening ?: return
        if (listening.finishing) {
            // Tapped again because the service gave no answer. What was understood so far is enough.
            finish(listening.words)
            return
        }
        state.value = listening.copy(finishing = true)
        recognizer?.stopListening()
    }

    override fun leave() {
        val listening = state.value as? DictationState.Listening ?: return
        finish(listening.words)
        dismissProblem()
    }

    override fun refused() {
        state.value = DictationState.Problem(DictationProblem.REFUSED)
    }

    override fun dismissProblem() {
        if (state.value is DictationState.Problem) state.value = DictationState.Off
    }

    private fun finish(words: String, problem: DictationProblem = DictationProblem.NO_WORDS) {
        val receiver = onWords
        release()
        state.value = if (words.isBlank()) DictationState.Problem(problem) else DictationState.Off
        if (words.isNotBlank()) receiver?.invoke(words)
    }

    private fun release() {
        onWords = null
        recognizer?.destroy()
        recognizer = null
    }

    /** @param own its recognizer. A late answer from an earlier one is ignored. */
    private inner class Listener(private val own: SpeechRecognizer) : RecognitionListener {
        private val heard get() = (state.value as? DictationState.Listening)?.words.orEmpty()

        private fun words(results: Bundle?) =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        override fun onPartialResults(partialResults: Bundle?) {
            val words = words(partialResults)
            val now = state.value
            if (own === recognizer && words.isNotEmpty() && now is DictationState.Listening) {
                state.value = now.copy(words = words)
            }
        }

        override fun onResults(results: Bundle?) {
            if (own === recognizer) finish(words(results).ifBlank { heard })
        }

        override fun onError(error: Int) {
            if (own !== recognizer) return
            // Words that were already on the screen are never thrown away.
            finish(
                heard,
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> DictationProblem.REFUSED
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> DictationProblem.NO_WORDS
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                        DictationProblem.BUSY
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        DictationProblem.NO_LANGUAGE
                    else -> DictationProblem.FAILED
                },
            )
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
