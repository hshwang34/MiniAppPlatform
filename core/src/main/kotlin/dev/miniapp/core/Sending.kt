package dev.miniapp.core

import dev.miniapp.catalog.Block

// The rules for private data and an own address in one app: when they may be used together, and what a yes covers.

/** True when the person's yes to sending named every one of [kinds] and exactly these addresses. */
internal fun AppFacts.covers(kinds: Set<String>, addresses: List<String>) = sending == Sending.BOTH &&
    sendingKinds.containsAll(kinds) && sendingAddresses == addresses.toSet()

/**
 * Whether [kinds] and the app's addresses may be used together. A yes counts only for what it named, so a kind
 * that came later is asked about again. A no counts for everything.
 */
internal fun AppFacts.together(kinds: Set<String>, addresses: List<String>): Use = when {
    kinds.isEmpty() || covers(kinds, addresses) -> Use.ALLOWED
    sending == Sending.APART -> Use.OFF
    else -> Use.ASK
}

/** The kinds that the person said yes to before, for these addresses. */
internal fun AppFacts.covered(addresses: List<String>) =
    if (sending == Sending.BOTH && sendingAddresses == addresses.toSet()) sendingKinds else emptySet()

internal fun AppFacts.withSending(kinds: Set<String>, addresses: List<String>) =
    copy(sending = Sending.BOTH, sendingKinds = kinds, sendingAddresses = addresses.toSet())

internal fun AppFacts.keptApart() =
    copy(sending = Sending.APART, sendingKinds = emptySet(), sendingAddresses = emptySet())

/**
 * True when this question is the one that stands now: asked for this version of the app, naming every kind that is
 * needed now, and exactly the addresses of now. An update or a new mark since it was shown makes it another
 * question, which the person has not answered.
 */
internal fun Question.SendPrivate.stands(app: InstalledApp, needed: Set<String>, addresses: List<String>) =
    this.app.appId == app.appId && this.app.revision == app.revision &&
        kinds.containsAll(needed) && this.addresses.toSet() == addresses.toSet()

/** What an app can read with these operations, as the mark names it. */
internal fun Block.kinds(operations: Set<String>) = operations.map { kind(it) }.toSet()

internal fun Block.kind(operation: String) = "$name.$operation"

internal fun addressGrant(appId: String, on: Boolean, now: Long) = Grant(
    appId,
    Grant.WEB,
    if (on) GrantState.ALLOWED else GrantState.OFF,
    emptySet(),
    emptySet(),
    consent = Grant.WEB_CONSENT,
    decidedAt = now,
)

internal suspend fun Transaction.turnAddressOff(appId: String, now: Long) {
    val grant = grant(appId, Grant.WEB) ?: return
    putGrant(grant.copy(state = GrantState.OFF, decidedAt = now))
}
