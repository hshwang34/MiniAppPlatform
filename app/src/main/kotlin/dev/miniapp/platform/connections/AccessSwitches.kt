package dev.miniapp.platform.connections

import dev.miniapp.core.Asker
import dev.miniapp.core.Gateway
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode

/**
 * The person's switches for blocks and own addresses on the access screen.
 *
 * Turning one on can bring private data and an own address together. Then the question about sending comes first, in
 * the same sheet and with the same protections as when an app asks. A yes counts only for the question that was shown:
 * if the app changed in the meantime, the gateway refuses, and the question that stands now is shown.
 */
internal class AccessSwitches(private val gateway: Gateway, private val asker: Asker) {
    /**
     * @param operations for health, the types that are on. Null means all the app asks for.
     * @return false when the person kept them apart, so the switch stays off.
     */
    suspend fun set(appId: String, block: String, on: Boolean, operations: Set<String>? = null): Boolean {
        if (!on) {
            gateway.setBlockAccess(appId, block, on = false)
            return true
        }
        var refused: Refusal? = null
        repeat(MAX_QUESTIONS) {
            val question = gateway.sendingQuestion(appId, block, operations)
            // "Keep them apart" leaves on what was on, and this switch off.
            if (question != null && !asker.ask(question).allowed) return false
            try {
                gateway.setBlockAccess(appId, block, on = true, operations = operations, sendPrivate = question)
                return true
            } catch (e: Refusal) {
                if (e.code != RefusalCode.ACCESS_OFF) throw e
                // The app was updated or holds more since the question was read. What stands now is asked.
                refused = e
            }
        }
        throw refused!!
    }

    private companion object {
        /** An app that changes under the person's eyes again and again is not asked about forever. */
        const val MAX_QUESTIONS = 3
    }
}
