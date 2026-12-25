package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Answer
import dev.miniapp.core.Asker
import dev.miniapp.core.Question
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A question that is on the screen, with the place for its one answer. */
internal class OpenQuestion(val question: Question, val words: QuestionWords, private val answer: CompletableDeferred<Answer>) {
    /** The first answer counts. A second tap finds nothing to answer. */
    fun answer(given: Answer) {
        answer.complete(given)
    }

    /** Back, a swipe down or a tap beside the sheet. It never allows anything. */
    fun close() = answer(Answer.NOT_NOW)
}

/**
 * The platform's questions about blocks and addresses. It holds the one that is open, and the screen draws it.
 *
 * One question is open at a time, for all apps together: a second one waits until the first is answered. When whoever
 * asked stops waiting, for example because the app's screen was left, the question goes away with no answer.
 */
@Singleton
class PlatformAsker internal constructor(private val catalog: Catalog) : Asker {
    @Inject constructor() : this(Catalog.standard)

    private val one = Mutex()
    private val _open = MutableStateFlow<OpenQuestion?>(null)
    internal val open: StateFlow<OpenQuestion?> = _open.asStateFlow()

    override suspend fun ask(question: Question): Answer = one.withLock {
        val answer = CompletableDeferred<Answer>()
        _open.value = OpenQuestion(question, words(question, catalog), answer)
        try {
            answer.await()
        } finally {
            _open.value = null
        }
    }
}

/**
 * Decides which touches on a question count. One that began before the question was fully shown, or just after, was
 * aimed at whatever was there before, so it is ignored whole. The time is the touch's own, of its first finger down,
 * and not the moment it is handled: a queue of taps that is handled late must not get through.
 *
 * @param now the clock that touches are stamped with, in milliseconds since the phone started.
 */
internal class TouchGuard(private val settleMillis: Long = SETTLE_MILLIS, private val now: () -> Long) {
    @Volatile private var shownAt: Long? = null

    /** True once the question has been in front for long enough. For how the buttons look. */
    val settled: Boolean get() = shownAt?.let { now() >= it + settleMillis } == true

    /** Called whenever the question comes fully into view and in front, and whenever it stops being so. */
    fun shown(inFront: Boolean) {
        shownAt = if (!inFront) null else shownAt ?: now()
    }

    /** @param downAt when the first finger of this touch went down. */
    fun accepts(downAt: Long): Boolean = shownAt?.let { downAt >= it + settleMillis } == true

    companion object {
        const val SETTLE_MILLIS = 500L
    }
}
