package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.PhoneAnswers
import dev.miniapp.assistant.door.PhoneEvent
import dev.miniapp.assistant.door.PhoneState
import dev.miniapp.assistant.door.PhoneStep
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.SavedChanges
import dev.miniapp.harness.Agent
import dev.miniapp.harness.Conversation
import dev.miniapp.harness.DateFinder
import dev.miniapp.harness.Ending
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.PromptedModel
import dev.miniapp.harness.ToolFinder
import dev.miniapp.phonemodel.ModelState
import dev.miniapp.phonemodel.NoModel
import dev.miniapp.phonemodel.PhoneModel
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * The assistant that runs on this phone, next to the saved data. Its model uses the tools through [GatewayTools], with
 * the same access, limits, notices and undo as for [AssistantDoor]. The panel is in an app with internet access, so it
 * gets only the answer, and the notice about what changed.
 *
 * @param isLocked nothing is changed on a locked phone, because nobody could see the notice.
 * @param notice shows what a request has changed so far.
 * @param undone shows what the assistant took back.
 * @param finder picks the tools for a request.
 */
class PhoneAssistant(
    private val gateway: Gateway,
    private val model: PhoneModel,
    private val scope: CoroutineScope,
    private val isLocked: () -> Boolean,
    private val notice: (requestId: String, changes: List<SavedChanges>) -> Unit,
    private val undone: (changes: List<SavedChanges>) -> Unit,
    private val clock: Clock,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
    finder: (GatewayTools) -> ToolFinder = ::WordFinder,
) {
    private val tools = GatewayTools(
        gateway,
        // Nothing is saved any more for a request that was stopped, however far it had come.
        mayChange = { !isLocked() && asked?.job?.isActive == true },
        showUndone = { changes ->
            undone(changes)
            tell(changes, undoes = null)
        },
        show = { requestId, changes ->
            notice(requestId, changes)
            asked?.talk?.saved += requestId
            tell(changes, undoes = requestId)
        },
    )
    private val agent = Agent(
        PromptedModel(
            runtime = { prompt ->
                if (!model.isLoaded) {
                    asked?.happened(PhoneEvent(PhoneStep.LOADING))
                    start()
                }
                asked?.happened(PhoneEvent(PhoneStep.THINKING))
                model.generate(prompt)
            },
            today = { todayFor(now()) },
        ),
        finder(tools), UndoesOnce(tools), DateFinder({ now().toLocalDate() }),
    )

    /** One conversation, and what has to be known about it when the next request comes. */
    private inner class Talk {
        val conversation = Conversation(agent, clock::monotonicMillis)

        /** Requests that saved something which wasn't undone when last looked at. */
        val saved = mutableSetOf<String>()

        /** The apps that the assistant could read. */
        var readable = emptySet<String>()
    }

    private inner class Asked(val job: Job, val talk: Talk, val happened: (PhoneEvent) -> Unit) {
        var changed = false
    }

    /** The one that is being answered. Only one is at a time. */
    @Volatile private var asked: Asked? = null
    @Volatile private var talk = Talk()

    /** All that are waiting or being answered. Guarded by this object, like [newest]. */
    private val asks = mutableMapOf<String, Job>()
    private var newest: Job? = null

    fun state() = PhoneState(
        when (model.state()) {
            ModelState.READY -> PhoneAnswers.READY
            ModelState.LOADING -> PhoneAnswers.LOADING
            ModelState.MISSING -> PhoneAnswers.MISSING
            ModelState.DAMAGED -> PhoneAnswers.DAMAGED
        },
    )

    /** Forgets what was said, and loads the model while the person is still typing. */
    fun newConversation() {
        end()
        scope.launch {
            try {
                model.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The first request says what is wrong.
            }
        }
    }

    /** The panel has closed. Everything stops, and what was said is forgotten. */
    @Synchronized
    fun end() {
        asks.values.toList().forEach { it.cancel() }
        talk = Talk()
    }

    @Synchronized
    fun stop(askId: String) {
        asks[askId]?.cancel()
    }

    /** @param happened hears of each step. The last one is an answer, or that the request was stopped. */
    @Synchronized
    fun ask(askId: String, words: String, happened: (PhoneEvent) -> Unit) {
        require(askId !in asks) { "This was asked already." }
        val before = newest
        val talk = talk
        val job = scope.launch(start = CoroutineStart.LAZY) {
            before?.join()
            answer(words, Asked(coroutineContext.job, talk, happened))
        }
        asks[askId] = job
        newest = job
        job.invokeOnCompletion { why ->
            synchronized(this) {
                asks -= askId
                // Otherwise each request would keep the one before it in memory.
                if (asks.isEmpty()) newest = null
            }
            if (why != null) happened(PhoneEvent(PhoneStep.STOPPED))
        }
        job.start()
    }

    private suspend fun start() = try {
        model.load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoModel) {
        throw e
    } catch (e: Exception) {
        throw CantStart(e)
    }

    private class CantStart(cause: Exception) : Exception(cause)

    private suspend fun answer(words: String, asked: Asked) {
        this.asked = asked
        val event = try {
            answer(words.trim().take(MAX_WORDS), asked.talk, asked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NoModel) {
            failed(if (e.state == ModelState.DAMAGED) DAMAGED else MISSING, asked)
        } catch (_: CantStart) {
            failed(CANT_START, asked)
        } catch (_: Exception) {
            failed(BROKEN, asked)
        } finally {
            this.asked = null
        }
        // Stopped is stopped, even if the answer was nearly there.
        currentCoroutineContext().ensureActive()
        asked.happened(event)
    }

    private suspend fun answer(said: String, talk: Talk, asked: Asked): PhoneEvent {
        asked.happened(PhoneEvent(PhoneStep.THINKING))
        // What it read from an app that is off by now must not come back in an answer.
        val readable = readable()
        if (!readable.containsAll(talk.readable)) talk.conversation.forget()
        talk.readable = readable
        // The person can undo in the panel, in a notification and in Activity. Its memory follows what is really saved.
        if (forgetUndone(talk)) talk.conversation.undone()

        val outcome = talk.conversation.say(said)
        forgetUndone(talk)
        val changed = asked.changed || outcome.ending == Ending.CHANGED
        if (!readable().containsAll(readable)) {
            talk.conversation.forget()
            return PhoneEvent(PhoneStep.ANSWERED, ACCESS_CHANGED, changed)
        }
        val failed = outcome.ending == Ending.GAVE_UP || outcome.ending == Ending.STOPPED
        return PhoneEvent(PhoneStep.ANSWERED, outcome.text.take(MAX_ANSWER), changed, failed)
    }

    private fun failed(text: String, asked: Asked) = PhoneEvent(PhoneStep.ANSWERED, text, asked.changed, failed = true)

    private suspend fun readable() = gateway.apps().map { it.appId }.filter { gateway.assistantAccess(it).read }.toSet()

    private suspend fun forgetUndone(talk: Talk): Boolean {
        val gone = talk.saved.filter { gateway.savedBy(it).isEmpty() }
        return talk.saved.removeAll(gone.toSet())
    }

    private suspend fun tell(changes: List<SavedChanges>, undoes: String?) {
        val asked = asked ?: return
        asked.changed = true
        asked.happened(PhoneEvent(PhoneStep.CHANGED, notice = gateway.noticeFor(changes, undoes)))
    }

    companion object {
        /** As much as the panel takes. The harness shortens the conversation around it. */
        private const val MAX_WORDS = 2_000
        private const val MAX_ANSWER = 10_000
        const val MISSING = "I can't answer yet. The model for that isn't on this phone."
        const val DAMAGED = "I can't answer. The file with the model is damaged."
        const val CANT_START = "I can't answer. The model couldn't start on this phone."
        const val BROKEN = "Something went wrong. Activity in MiniApps shows whether anything was saved."
        const val ACCESS_CHANGED = "You have just changed what I may read. Please ask me again."

        private val DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu", Locale.ENGLISH)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        /** The same sentence as in phone-agent/eval/large/days.py, which the model was measured with. */
        internal fun todayFor(now: ZonedDateTime) =
            "Today is ${DAY.format(now)}, and it is ${TIME.format(now)}. The time zone is ${now.zone.id}."
    }
}
