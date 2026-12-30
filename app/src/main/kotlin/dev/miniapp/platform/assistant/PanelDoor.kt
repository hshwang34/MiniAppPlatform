package dev.miniapp.platform.assistant

import dev.miniapp.assistant.PhoneDoor
import dev.miniapp.assistant.PhoneEvent
import dev.miniapp.assistant.UndoAnswer
import dev.miniapp.core.Gateway
import dev.miniapp.core.Refusal
import dev.miniapp.core.SavedChanges
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * What the assistant's panel can ask of the platform, and nothing more. The panel calls no tools: [PhoneAssistant] does,
 * through the [Gateway], which keeps the rules about access, limits, saving and undoing.
 *
 * @param scope lives as long as the process, so that an undo is finished and shown whatever closes.
 * @param isLocked nothing is changed on a locked phone, because nobody could see the notice.
 * @param undone shows what was undone through this door, because that can't be taken back.
 */
class PanelDoor(
    private val gateway: Gateway,
    private val phone: PhoneAssistant,
    private val scope: CoroutineScope,
    private val isLocked: () -> Boolean,
    private val undone: (changes: List<SavedChanges>) -> Unit,
) : PhoneDoor {
    // It looks at files, which the thread that draws the panel must not wait for.
    override suspend fun state() = withContext(Dispatchers.IO) { phone.state() }

    override suspend fun mayUseAnApp() =
        gateway.apps().any { app -> gateway.assistantAccess(app.appId).let { it.read || it.change } }

    override suspend fun newConversation() = phone.newConversation()

    override fun ask(words: String): Flow<PhoneEvent> = callbackFlow {
        val id = UUID.randomUUID().toString()
        phone.ask(id, words) { event ->
            trySend(event)
            if (event.isLast) close()
        }
        // Nothing is left to stop after an answer.
        awaitClose { phone.stop(id) }
    }.buffer(Channel.UNLIMITED)

    override fun endConversation() = phone.end()

    override suspend fun undoShown(requestId: String): UndoAnswer = scope.async { undo(requestId) }.await()

    private suspend fun undo(requestId: String): UndoAnswer = try {
        if (isLocked()) UndoAnswer(refused = "The phone is locked, so nothing was changed.")
        else {
            val changes = gateway.undoLastRequest(only = requestId)
            undone(changes)
            UndoAnswer(gateway.noticeFor(changes, undoes = null))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Refusal) {
        UndoAnswer(refused = e.forAssistant)
    } catch (_: Exception) {
        UndoAnswer(refused = "Something went wrong. Activity shows whether it was undone.")
    }
}
