package dev.miniapp.core

enum class GrantState { ALLOWED, OFF }

/**
 * What the person decided about one block for one app. No grant means that nobody was asked. An address of the app's
 * own is the block [WEB], which has no operations.
 *
 * @property operations those the person allowed. For health, the types they ticked.
 * @property asked the operations the person has been asked about. One that an update added is not in it, so it is
 * asked at its first use and the rest stays as it is.
 * @property choice for location: `approximate` or `precise`.
 * @property consent the catalog's number when the person answered. A lower one than the catalog's counts as not asked.
 * @property decidedAt when the person last decided anything about this block.
 * @property decided when each operation in [operations] was allowed. A health type that was allowed later reads back
 * only from its own yes, not from the first one.
 * @property kept a small value that the phone block chose at its first answer and gets back with every request, such
 * as which source of positions this app uses. The rules never read it.
 */
data class Grant(
    val appId: String,
    val block: String,
    val state: GrantState,
    val operations: Set<String>,
    val asked: Set<String>,
    val choice: String? = null,
    val consent: Int,
    val decidedAt: Long,
    val kept: String? = null,
    val decided: Map<String, Long> = emptyMap(),
) {
    /** When [operation] was allowed. */
    fun decidedAt(operation: String): Long = decided[operation] ?: decidedAt

    companion object {
        const val WEB = "web"

        /** Goes up when the question about an own address changes so much that it must be asked again. */
        const val WEB_CONSENT = 1
    }
}

/** How an app came to this phone. Only [MADE_HERE] means that the person chose its addresses themselves. */
enum class Arrival {
    /** Made in Studio on this phone, and not a remix of someone else's app. */
    MADE_HERE,
    PLAYGROUND,
    FILE,

    /**
     * Made in Studio on this phone from someone else's app. Its addresses may still be the ones the other person
     * chose, and nothing says whether the person looked at them, so it counts as someone else's.
     */
    REMIX,
}

/** The answer to the question about private data and an own address. */
enum class Sending { APART, BOTH }

/**
 * What is kept about an app beside its grants.
 *
 * @property arrival an app that nothing is known about counts as someone else's.
 * @property opened whether the person has opened it. Before that it schedules nothing.
 * @property privateKinds the mark "has held private data": what it could read, such as `health.sleep`. Empty means no
 * mark. Nothing ever takes a kind away. The mark goes only when the app is removed.
 * @property sending null until the person answered that question.
 * @property sendingKinds what a yes to that question named: the private data that may be sent. A kind that is not in
 * it was never asked about, whatever [sending] says.
 * @property sendingAddresses the addresses a yes named.
 * @property shownDay the day [shownCount] counts notifications for, by the phone's own calendar.
 * @property heldOutsideText the mark "holds text from outside": a version of the app could get text that someone
 * outside wrote, and may have saved it. Like [privateKinds] it goes only when the app is removed.
 */
data class AppFacts(
    val arrival: Arrival = Arrival.FILE,
    val opened: Boolean = false,
    val privateKinds: Set<String> = emptySet(),
    val sending: Sending? = null,
    val sendingKinds: Set<String> = emptySet(),
    val sendingAddresses: Set<String> = emptySet(),
    val notificationsOn: Boolean = true,
    val shownDay: String? = null,
    val shownCount: Int = 0,
    val heldOutsideText: Boolean = false,
)

enum class AccessState { ALLOWED, OFF, NOT_ASKED }

/**
 * One line of an app's access screen.
 *
 * @property declared the operations the app asks for.
 * @property operations those it may use now. All of [declared] while [state] is not [AccessState.ALLOWED], as a page
 * is told.
 */
data class BlockAccess(
    val name: String,
    val declared: List<String>,
    val state: AccessState,
    val operations: List<String>,
    val choice: String? = null,
)

/** Everything the access screen of one app shows. */
data class AppAccess(val blocks: List<BlockAccess>, val facts: AppFacts, val log: List<LoggedRequest>)
