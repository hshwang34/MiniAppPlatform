package dev.miniapp.platform.assistant

import dev.miniapp.assistant.DoorNotice
import dev.miniapp.core.Gateway
import dev.miniapp.core.SavedChanges
import dev.miniapp.core.asNotice
import dev.miniapp.harness.Call
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.Ran
import dev.miniapp.harness.Situation
import dev.miniapp.harness.ToolRunner
import java.util.concurrent.atomic.AtomicReference

/** A loop in the assistant must not walk back through the whole history, so each request can undo once. */
internal class UndoesOnce(private val tools: ToolRunner) : ToolRunner by tools {
    private val last = AtomicReference<String>()

    override suspend fun run(requestId: String, call: Call, situation: Situation): Ran =
        if (call.tool == GatewayTools.UNDO.name && last.getAndSet(requestId) == requestId) Ran.Refused(REASON)
        else tools.run(requestId, call, situation)

    private companion object {
        const val REASON = "One request can undo only one earlier request. The person can ask again."
    }
}

/**
 * The notice for the assistant's panel. It names items only of apps that the assistant may read.
 *
 * @param undoes null if [changes] are what was undone.
 */
internal suspend fun Gateway.noticeFor(changes: List<SavedChanges>, undoes: String?): DoorNotice {
    val readable = changes.map { it.appId }.filter { assistantAccess(it).read }
    val words = changes.asNotice(undone = undoes == null) { it in readable }
    return DoorNotice(words.title, words.place, words.deletes, undoes)
}
