package dev.miniapp.platform.connections

import dev.miniapp.core.Asker
import dev.miniapp.core.Gateway
import dev.miniapp.core.Question
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode

/**
 * The person's switches for blocks and own addresses on the access screen.
 *
 * Turning one on agrees to exactly what the app's own question says, because it shows that question: written by the
 * gateway for what the switch adds, in the same sheet and with the same protections. So it says who chose an
 * address, how far back health is read and where else the data can go. "Not now" there leaves the switch as it was.
 *
 * It can also bring private data and an own address together. Then the question about sending follows. A yes
 * counts only for the questions that were shown: if the app changed in the meantime, the gateway refuses, and the
 * questions that stand now are shown.
 */
internal class AccessSwitches(private val gateway: Gateway, private val asker: Asker) {
    /**
     * @param operations for health, the types that are on. Null means all the app asks for.
     * @return false when the person said "Not now" or kept them apart, so the switch stays as it was.
     */
    suspend fun set(appId: String, block: String, on: Boolean, operations: Set<String>? = null): Boolean {
        if (!on) {
            gateway.setBlockAccess(appId, block, on = false)
            return true
        }
        var refused: Refusal? = null
        repeat(MAX_QUESTIONS) {
            val first = gateway.switchQuestion(appId, block, operations)
            var wanted = operations
            if (first != null) {
                val answer = asker.ask(first)
                if (!answer.allowed) return false
                // With a box for each type, only what was ticked goes on. What was on before stays on.
                val ticked = answer.operations
                if (first is Question.UseBlock && ticked != null) {
                    val offered = first.operations.map { it.name }.toSet()
                    // Every box empty is no yes to anything.
                    if ((offered intersect ticked).isEmpty()) return false
                    val left = offered - ticked
                    if (left.isNotEmpty()) {
                        val all = wanted ?: gateway.appAccess(appId).blocks.first { it.name == block }.declared.toSet()
                        wanted = all - left
                        if (wanted.isEmpty()) return false
                    }
                }
            }
            val sending = gateway.sendingQuestion(appId, block, wanted)
            // "Keep them apart" leaves on what was on, and this switch off.
            if (sending != null && !asker.ask(sending).allowed) return false
            try {
                gateway.setBlockAccess(
                    appId,
                    block,
                    on = true,
                    operations = wanted,
                    sendPrivate = sending,
                    shown = first,
                )
                return true
            } catch (e: Refusal) {
                if (e.code != RefusalCode.ACCESS_OFF) throw e
                // The app was updated or holds more since the questions were read. What stands now is asked.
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
