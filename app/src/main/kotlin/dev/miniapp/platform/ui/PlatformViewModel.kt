package dev.miniapp.platform.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.miniapp.core.Refusal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Runs gateway work and turns every failure into a sentence for the person. */
abstract class PlatformViewModel : ViewModel() {
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    fun dismissProblem() {
        _problem.value = null
    }

    protected fun tell(problem: String) {
        _problem.value = problem
    }

    protected fun attempt(block: suspend () -> Unit) = viewModelScope.launch { tellingProblems(block) }

    /**
     * Like [attempt], for each value of [flow]. A newer value ends the work for the one before it, so an old answer
     * never comes last. Only for work that can stop half-way, such as reading.
     */
    protected fun <T> attemptLatest(flow: Flow<T>, block: suspend (T) -> Unit) = viewModelScope.launch {
        flow.collectLatest { tellingProblems { block(it) } }
    }

    protected suspend fun tellingProblems(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            _problem.value = e.message
        } catch (_: Exception) {
            _problem.value = "That didn't work. Try again."
        }
    }
}
