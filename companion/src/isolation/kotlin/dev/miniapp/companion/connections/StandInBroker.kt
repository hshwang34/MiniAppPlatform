package dev.miniapp.companion.connections

import android.content.Context
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.catalog.StandIn
import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.WebRequest
import java.time.Clock

/** The broker of the test build. It needs nothing of the phone. */
@Suppress("UNUSED_PARAMETER")
internal fun brokerOf(context: Context): Broker = StandInBroker()

/**
 * Answers from the made-up answers that are packed with the catalog, so that no test on a phone ever goes live. This
 * build holds no web client at all. The door, the caller check and the limits are the real ones.
 *
 * Values are checked against the catalog as the real broker does, and every valid request gets the case `ok`.
 */
internal class StandInBroker(
    private val catalog: () -> Catalog = { Catalog.standard },
    private val clock: Clock = Clock.systemDefaultZone(),
) : Broker {
    override fun call(request: BlockRequest, asking: Asking): ConnectionReply {
        val operation = catalog().block(request.block)?.takeIf { it.kind == BlockKind.SERVICE }?.operation(
            request.operation,
        )
        if (operation == null || operation.problemWith(request.params) != null) return failed
        val case = StandIn.of(request.block, request.operation)?.case(StandIn.OK, clock) ?: return failed
        return reply(case)
    }

    /** No stand-in can know what an address of an app's own would answer. */
    override fun get(request: WebRequest, asking: Asking): ConnectionReply = failed

    /** A case says what an app is told. This is the same in the door's words. */
    private fun reply(case: StandIn.Case): ConnectionReply = when {
        case.data != null -> ConnectionReply(ConnectionStatus.OK, case.data)
        case.refusal == "OFFLINE" -> ConnectionReply(ConnectionStatus.OFFLINE)
        case.refusal == "LIMIT_REACHED" -> ConnectionReply(
            ConnectionStatus.LIMITED,
            retryAfterSeconds = case.retryAfterSeconds,
        )
        else -> failed
    }
}
