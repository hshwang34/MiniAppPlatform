package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.DoorNotice
import dev.miniapp.core.Gateway
import dev.miniapp.core.SavedChanges
import dev.miniapp.core.asNotice
import dev.miniapp.harness.Call
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.Ran
import dev.miniapp.harness.Situation
import dev.miniapp.harness.ToolRunner
import java.util.concurrent.atomic.AtomicReference

// What holds for the assistant on this phone and for the one on a computer alike.

/** A loop in the assistant must not walk back through the whole history, so each request can undo once. */
internal class OneUndo {
    private val last = AtomicReference<String>()

    fun allows(requestId: String) = last.getAndSet(requestId) != requestId

    companion object {
        const val REASON = "One request can undo only one earlier request. The person can ask again."
    }
}

/** The same limit for the assistant on this phone. */
internal class UndoesOnce(private val tools: ToolRunner) : ToolRunner by tools {
    private val oneUndo = OneUndo()

    override suspend fun run(requestId: String, call: Call, situation: Situation): Ran =
        if (call.tool == GatewayTools.UNDO.name && !oneUndo.allows(requestId)) Ran.Refused(OneUndo.REASON)
        else tools.run(requestId, call, situation)
}

/**
 * The notice for the assistant's panel. It names items only of apps that the assistant may read.
 *
 * @param undoes null if [changes] are what was undone.
 * @param leavesPhone true for the assistant whose words leave the phone. Then nothing of an app that is hidden from
 * it is named either.
 */
internal suspend fun Gateway.noticeFor(changes: List<SavedChanges>, undoes: String?, leavesPhone: Boolean = false): DoorNotice {
    val readable = changes.map { it.appId }
        .filter { assistantAccess(it).read && !(leavesPhone && hiddenFromOutsideAssistant(it)) }
    val words = changes.asNotice(undone = undoes == null) { it in readable }
    return DoorNotice(words.title, words.place, words.deletes, undoes)
}
