package dev.miniapp.platform.playground

import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.catalog.StandIn
import dev.miniapp.core.Answer
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Arrival
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.core.Asker
import dev.miniapp.core.Broker
import dev.miniapp.core.Notifier
import dev.miniapp.core.Outside
import dev.miniapp.core.PhoneBlock
import dev.miniapp.core.PhoneRequest
import dev.miniapp.core.Reply
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * What an app gets in a trial in place of the world outside: the made-up answers that are packed with the catalog.
 * A trial asks nothing, sends nothing, reads nothing real and schedules nothing.
 */
internal fun trialOutside(scope: CoroutineScope, catalog: Catalog = Catalog.standard, clock: Clock = Clock.systemDefaultZone()) = Outside(
    broker = object : Broker {
        override suspend fun call(block: String, operation: String, values: JsonObject) = standIn(block, operation, clock)

        // An own address has no made-up answer, and a trial never gets to ask for it. Nothing is sent either way.
        override suspend fun get(url: String, addresses: List<String>): Reply = Reply.Offline
    },
    phoneBlocks = catalog.blocks.filter { it.kind == BlockKind.PHONE }.associate { block ->
        block.name to object : PhoneBlock {
            override suspend fun answer(request: PhoneRequest) = standIn(block.name, request.operation, clock)
        }
    },
    notifier = NoNotifier,
    asker = NeverAsks,
    scope = scope,
    catalog = catalog,
)

/**
 * Installs an app in a trial's own gateway and sets its switches, so that nothing in the trial needs a question.
 * The gateway must have been made with [trialOutside].
 */
internal suspend fun Gateway.installForTrial(pkg: VerifiedPackage): InstalledApp {
    val app = install(pkg, Arrival.PLAYGROUND)
    // It schedules nothing. Off here, a call is refused before anything is saved or set.
    setNotifications(app.appId, false)
    // The listed blocks answer with made-up data, so they are on without a question. Its own addresses have no
    // made-up answer and stay off, and so does anything that would need the question about sending.
    for (block in pkg.manifest.access.filter { it.capability == Manifest.BLOCK }.mapNotNull { it.name }) {
        try {
            setBlockAccess(app.appId, block, on = true)
        } catch (_: Refusal) {
            // The app can show what it does when access is off.
        }
    }
    return app
}

private fun standIn(block: String, operation: String, clock: Clock): Reply =
    StandIn.of(block, operation)?.case(StandIn.OK, clock)?.data?.let { Reply.Ok(it) } ?: Reply.Failed

/** Nobody is asked in a trial. What needs a yes stays off. */
internal object NeverAsks : Asker {
    override suspend fun ask(question: dev.miniapp.core.Question) = Answer.NOT_NOW
}

/** A trial's notifications are switched off, so none of this is reached. If it were, it would still do nothing. */
internal object NoNotifier : Notifier {
    override suspend fun allowed() = false
    override suspend fun schedule(notification: AppNotification) = Unit
    override suspend fun cancel(appId: String, id: String) = Unit
    override suspend fun show(appName: String, notification: AppNotification) = Unit
    override suspend fun forget(appId: String) = Unit
}
