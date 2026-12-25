package dev.miniapp.platform.assistant

import android.util.Log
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
import dev.miniapp.phonemodel.ModelState
import dev.miniapp.phonemodel.NoModel
import dev.miniapp.phonemodel.PhoneModel
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * The assistant that runs on this phone, next to the saved data. Its model uses the tools through [GatewayTools], with
 * the same access, limits, notices and undo as for [AssistantDoor]. The panel is in an app with internet access, so it
 * gets only the answer, and the notice about what changed.
 *
 * @param isLocked nothing is changed on a locked phone, because nobody could see the notice.
 * @param notice shows what a request has changed so far.
 * @param undone shows what the assistant took back.
 * @param search picks the tools for a request.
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
    search: (GatewayTools) -> PhoneSearch,
) {
    private val tools = GatewayTools(
        gateway,
        // Nothing is saved any more for a request that was stopped, however far it had come.
        mayChange = { !isLocked() && asked()?.job?.isActive == true },
        showUndone = { changes ->
            undone(changes)
            tell(changes, undoes = null)
        },
        gave = { appId -> asked()?.talk?.let { it.gave += appId } },
        show = { requestId, changes ->
            notice(requestId, changes)
            asked()?.talk?.saved += requestId
            tell(changes, undoes = requestId)
        },
    )
    private val search = search(tools)
    private val agent = Agent(
        PromptedModel(
            runtime = { prompt ->
                if (!model.isLoaded) {
                    asked()?.happened(PhoneEvent(PhoneStep.LOADING))
                    start()
                }
                asked()?.happened(PhoneEvent(PhoneStep.THINKING))
                model.generate(prompt)
            },
            today = { todayFor(now()) },
        ),
        this.search, UndoesOnce(tools), DateFinder({ now().toLocalDate() }),
    )

    /** One conversation, and what has to be known about it when the next request comes. */
    private inner class Talk {
        val conversation = Conversation(agent, clock::monotonicMillis)

        /** Requests that saved something which wasn't undone when last looked at. */
        val saved = mutableSetOf<String>()

        /** The apps whose saved data are in the conversation. */
        val gave = mutableSetOf<String>()

        /** False until its first request is answered. Only read and set while [turn] is held. */
        var begun = false
    }

    /** One request. It travels with the coroutine that answers it, so no request can act in the name of another. */
    private inner class Asked(val job: Job, val talk: Talk, val happened: (PhoneEvent) -> Unit) : AbstractCoroutineContextElement(AskedKey) {
        @Volatile var changed = false
    }

    private object AskedKey : CoroutineContext.Key<PhoneAssistant.Asked>

    private suspend fun asked() = currentCoroutineContext()[AskedKey]

    /** Held while a request is answered. Those that wait get it in the order in which they came. */
    private val turn = Mutex()
    private var talk = Talk()

    /** All that are waiting or being answered. Guarded by this object, like [talk]. */
    private val asks = mutableMapOf<String, Job>()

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
                start()
            } catch (_: NoModel) {
                // The first request says what is wrong.
            } catch (_: CantStart) {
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
        val talk = talk
        // It begins to wait before this function returns, so the order of the calls is kept.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            turn.withLock {
                // The answer itself is not for the caller's thread.
                yield()
                val asked = Asked(coroutineContext.job, talk, happened)
                withContext(asked) { answer(words, asked) }
            }
        }
        asks[askId] = job
        job.invokeOnCompletion { why ->
            synchronized(this) { asks -= askId }
            if (why != null) happened(PhoneEvent(PhoneStep.STOPPED))
        }
    }

    private suspend fun start() = try {
        model.load()
        search.prepare()
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoModel) {
        throw e
    } catch (e: Exception) {
        throw CantStart(e)
    }

    private class CantStart(cause: Exception) : Exception(cause)

    private suspend fun answer(words: String, asked: Asked) {
        val event = try {
            answer(words.trim().take(MAX_WORDS), asked.talk, asked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NoModel) {
            failed(if (e.state == ModelState.DAMAGED) DAMAGED else MISSING, asked)
        } catch (e: CantStart) {
            log(e)
            failed(CANT_START, asked)
        } catch (e: Exception) {
            log(e)
            failed(BROKEN, asked)
        }
        // Stopped is stopped, even if the answer was nearly there.
        currentCoroutineContext().ensureActive()
        asked.happened(event)
    }

    private suspend fun answer(said: String, talk: Talk, asked: Asked): PhoneEvent {
        asked.happened(PhoneEvent(PhoneStep.THINKING))
        // The conversation before this one is forgotten, and with it the private data it had read. Said here, at the
        // first request of the new one: by now nothing of the old one runs any more, and nothing of this one has read
        // yet. Said earlier, a request that was still ending could read after it. Said later, this one could.
        if (!talk.begun) {
            gateway.assistantConversationEnded()
            talk.begun = true
        }
        // What it read from an app that is off by now must not come back in an answer.
        forgetUnreadable(talk)
        // The person can undo in the panel, in a notification and in Activity. Its memory follows what is really saved.
        if (forgetUndone(talk)) talk.conversation.undone()

        val outcome = talk.conversation.say(said)
        forgetUndone(talk)
        val changed = asked.changed || outcome.ending == Ending.CHANGED
        if (forgetUnreadable(talk)) return PhoneEvent(PhoneStep.ANSWERED, ACCESS_CHANGED, changed)
        val failed = outcome.ending == Ending.GAVE_UP || outcome.ending == Ending.STOPPED
        return PhoneEvent(PhoneStep.ANSWERED, outcome.text.take(MAX_ANSWER), changed, failed)
    }

    /** What broke and where, but not the error's own words: they can hold what the person said or saved. */
    private fun log(error: Throwable) {
        val causes = generateSequence(error) { it.cause }.take(MAX_CAUSES)
        Log.w("PhoneAssistant", causes.joinToString("\ncaused by ") { cause ->
            cause.javaClass.name + cause.stackTrace.take(MAX_FRAMES).joinToString("") { "\n    at $it" }
        })
    }

    private fun failed(text: String, asked: Asked) = PhoneEvent(PhoneStep.ANSWERED, text, asked.changed, failed = true)

    /** True if the conversation held data of an app that may not be read any more, or is gone. */
    private suspend fun forgetUnreadable(talk: Talk): Boolean {
        val readable = gateway.apps().map { it.appId }.filter { gateway.assistantAccess(it).read }
        if (readable.containsAll(talk.gave)) return false
        talk.conversation.forget()
        talk.gave.clear()
        // It holds nothing any more, so what it changes from here on carries no private data.
        gateway.assistantConversationEnded()
        return true
    }

    private suspend fun forgetUndone(talk: Talk): Boolean {
        val gone = talk.saved.filter { gateway.savedBy(it).isEmpty() }
        return talk.saved.removeAll(gone.toSet())
    }

    private suspend fun tell(changes: List<SavedChanges>, undoes: String?) {
        val asked = asked() ?: return
        asked.changed = true
        asked.happened(PhoneEvent(PhoneStep.CHANGED, notice = gateway.noticeFor(changes, undoes)))
    }

    companion object {
        /** As much as the panel takes. The harness shortens the conversation around it. */
        private const val MAX_WORDS = 2_000
        private const val MAX_ANSWER = 10_000
        private const val MAX_CAUSES = 4
        private const val MAX_FRAMES = 12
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
