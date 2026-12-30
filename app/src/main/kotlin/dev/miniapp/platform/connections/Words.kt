package dev.miniapp.platform.connections

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AccessRequest
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Manifest
import dev.miniapp.core.Outcome
import dev.miniapp.core.Question
import dev.miniapp.core.visibleText

// Every sentence about what an app can reach or read is written here, from the manifest and the catalog. Only the
// app's name and its reason come from the app, and both are shown as someone else's words.

/** "Weather (Open-Meteo)": the block, and who runs it. */
internal fun Block.named() = if (service == null) title else "$title ($service)"

internal fun listed(words: List<String>): String = when (words.size) {
    0 -> ""
    1 -> words[0]
    else -> words.dropLast(1).joinToString(", ") + " and " + words.last()
}

private fun small(title: String) = title.lowercase()

/** The listed services of an app, in the catalog's order. */
internal fun Manifest.services(catalog: Catalog): List<Block> =
    catalog.blocks.filter { it.kind == BlockKind.SERVICE && block(it.name) != null }

private fun days(count: Int) = if (count == 1) "the last day" else "the last $count days"

/** What a phone block lets this app read, such as "your health data: sleep and heart rate, the last 30 days". */
private fun Manifest.reads(block: Block): String {
    val asked = block(block.name) ?: return "your ${small(block.title)}"
    val types = block.operations.filter { it.name in asked.operations }.map { small(it.title) }
    val period = (asked.days ?: block.maxDays)?.let { ", ${days(it)}" }.orEmpty()
    val what = if (block.name == HEALTH) "your health data" else "your ${small(block.title)}"
    return if (block.maxDays == null || types.isEmpty()) what else "$what: ${listed(types)}$period"
}

/**
 * An app's reason as it is shown: one short run of words. It is the only sentence here that an app wrote, so it gets
 * no way to look like more than that. Every run of spaces of any kind is one plain space, because a row of wide or
 * unbreakable spaces could push the rest of it onto a line of its own, where it would read like the platform's. And
 * it is cut, so that it stays a few lines under the platform's words and never pushes them out of sight.
 */
internal fun reason(text: String): String {
    val one = visibleText(text).replace(SPACES, " ").trim()
    if (one.codePointCount(0, one.length) <= MAX_REASON) return one
    var cut = one.substring(0, one.offsetByCodePoints(0, MAX_REASON))
    // Not through a code such as ⟦U+200B⟧, which would leave signs that mean nothing.
    val code = cut.lastIndexOf('⟦')
    if (code >= 0 && cut.indexOf('⟧', code) < 0) cut = cut.substring(0, code)
    return cut.trimEnd() + "…"
}

/** Every space separator of Unicode, such as U+00A0, U+2003 and U+3000. A tab or a line break is shown as a code. */
private val SPACES = Regex("\\p{Zs}+")

/** In characters. About four lines on a phone. */
internal const val MAX_REASON = 160

/**
 * What stands for an app that is updated: the description that the person's answers were given for, and the answers
 * that the update keeps.
 *
 * @property before null when the old description can't be read any more. Then everything is asked again.
 * @property grants what is left after the update's own rules, and still counts for this catalog.
 */
data class Kept(val before: Manifest?, val grants: List<Grant>, val privateKinds: Set<String> = emptySet()) {
    fun grant(block: String): Grant? = grants.find { it.block == block }

    /** The private kinds the app has held, by its mark, or may read, by what the person allowed. In the catalog's order. */
    internal fun reads(catalog: Catalog): List<String> {
        val allowed = grants.filter { it.state == GrantState.ALLOWED }.flatMap { grant ->
            catalog.block(grant.block)?.takeIf {
                it.isPrivate
            }?.let { block -> grant.operations.map { "${block.name}.$it" } }.orEmpty()
        }
        val all = privateKinds + allowed
        val order = catalog.blocks.flatMap { block -> block.operations.map { "${block.name}.${it.name}" } }
        return order.filter { it in all } + (all - order.toSet()).sorted()
    }

    internal companion object {
        /**
         * @param grants as they are saved. One that was given for less than the catalog asks now counts as not asked.
         * @param privateKinds the app's mark: what private data it has held, and may have saved copies of.
         */
        fun of(before: Manifest?, grants: List<Grant>, catalog: Catalog, privateKinds: Set<String> = emptySet()) = Kept(
            before,
            grants.filter { grant ->
                val needed = if (grant.block == Grant.WEB) Grant.WEB_CONSENT else catalog.block(grant.block)?.consent
                needed != null && grant.consent >= needed
            },
            privateKinds,
        )
    }
}

/** Where the person's answer about an app's own addresses stands. */
internal enum class AddressAnswer { ALLOWED, OFF, NOT_ASKED }

internal fun addressAnswer(kept: Kept?): AddressAnswer = when (kept?.grant(Grant.WEB)?.state) {
    GrantState.ALLOWED -> AddressAnswer.ALLOWED
    GrantState.OFF -> AddressAnswer.OFF
    null -> AddressAnswer.NOT_ASKED
}

/**
 * One line for each thing the app asks to use, for the install question and the access screen. The reason is the
 * app's own, and it is the only part an app chose. It is put down to the app, because the person who reads it has
 * often made the app themselves.
 *
 * @param kept for an update. Then each line says what is true for it: allowed before, turned off, still to be asked,
 * or new in this update. Null for an app that is not on the phone, where nothing was answered yet.
 */
internal fun usesLines(manifest: Manifest, catalog: Catalog, kept: Kept? = null): List<String> =
    manifest.access.mapNotNull { request ->
        val says = " The app says: ${reason(request.reason)}"
        when (request.capability) {
            Manifest.RECORDS -> "Its own saved data.$says"
            Manifest.BLOCK -> catalog.block(request.name.orEmpty())?.let { block ->
                val what = if (block.kind == BlockKind.SERVICE) block.named()
                else manifest.reads(block).replaceFirstChar { it.uppercase() }
                what + blockStands(block, request, kept) + alsoReads(block, kept, catalog) + says
            }
            // Nothing is said about what this version holds back.
            Manifest.WEB ->
                if (!catalog.ownAddresses) null else listed(request.addresses.map(::visibleText)) + addressStands(
                    manifest,
                    kept,
                ) + says
            else -> null
        }
    }

/**
 * For a listed service that an update adds to an app with private data: the service can be sent what the app read
 * before, and the question about that data was answered when the app had no service.
 */
private fun alsoReads(block: Block, kept: Kept?, catalog: Catalog): String {
    if (block.kind != BlockKind.SERVICE || kept?.before == null || kept.before.block(block.name) != null) return ""
    val reads = kept.reads(catalog)
    return if (reads.isEmpty()) "" else " " + readsLine(reads, catalog)
}

/** The same line in the question about a service and on the update's sheet. */
private fun readsLine(kinds: List<String>, catalog: Catalog) =
    "This app also reads ${groupWords(kinds, catalog)}. It can be sent there."

private const val ASKS = ", if you allow it."
private const val ALLOWED = ", which you allowed."
private const val TURNED_OFF = ", which you turned off."

/** How the sentence about a block ends: with what the person answered, or with what this update adds. */
private fun blockStands(block: Block, asked: AccessRequest, kept: Kept?): String {
    // A listed service is asked about at its first use too, but its line has always been its name alone.
    val notAsked = if (block.kind == BlockKind.SERVICE) "." else ASKS
    val before = kept?.before ?: return notAsked
    val was = before.block(block.name) ?: return ". New in this update, so it asks you first."
    if (block.maxDays != null && (asked.days ?: block.maxDays!!) > (was.days ?: block.maxDays!!)) {
        return ". New in this update: a longer period, so it asks you again."
    }
    val grant = kept.grant(block.name) ?: return notAsked
    if (grant.state == GrantState.OFF) return TURNED_OFF
    val titles = { names: Collection<String> ->
        listed(block.operations.filter { it.name in names }.map { small(it.title) })
    }
    val added = asked.operations.filter { it !in grant.asked }
    val allowed = asked.operations.filter { it in grant.operations }
    return when {
        added.isNotEmpty() -> (if (allowed.isEmpty()) "" else ". You allowed ${titles(allowed)}") +
            ". New in this update: ${titles(added)}, so it asks you first."
        allowed.isEmpty() -> TURNED_OFF
        allowed.size < asked.operations.size -> ". You allowed only ${titles(allowed)}."
        else -> ALLOWED
    }
}

private fun addressStands(manifest: Manifest, kept: Kept?): String {
    val before = kept?.before ?: return ASKS
    val addresses = manifest.webAddresses
    return when {
        before.webAddresses.isEmpty() -> ". New in this update, so it asks you first."
        before.webAddresses.toSet() != addresses.toSet() ->
            if (addresses.size == 1) ". New in this update: the address changed, so it asks you again."
            else ". New in this update: the addresses changed, so it asks you again."
        else -> when (addressAnswer(kept)) {
            AddressAnswer.ALLOWED -> ALLOWED
            AddressAnswer.OFF -> TURNED_OFF
            AddressAnswer.NOT_ASKED -> ASKS
        }
    }
}

/**
 * The sentence about the internet, which has to be true for this app. An app without a service or an address can't
 * use the internet at all. For any other, it names everything the app can reach, and an own address in full.
 *
 * @param address what the person answered about the app's own addresses. Nothing, before an install.
 */
internal fun reachLines(manifest: Manifest, catalog: Catalog, address: AddressAnswer): List<String> {
    val services = manifest.services(catalog).map { it.named() }
    val addresses = if (catalog.ownAddresses) manifest.webAddresses.map(::visibleText) else emptyList()
    if (services.isEmpty() && addresses.isEmpty()) return listOf("It can't use the internet, your files or other apps.")
    val nothingElse = "It can't reach anything else on the internet, your files or other apps."
    val own = listed(addresses)
    val onlyServices = "It can reach only ${listed(services)}. $nothingElse"
    return when {
        addresses.isEmpty() -> listOf(onlyServices)
        services.isEmpty() -> when (address) {
            AddressAnswer.ALLOWED -> listOf("It can reach only $own, which you approved. $nothingElse")
            AddressAnswer.OFF -> listOf("It asks to reach $own, and can't, because you turned that off. $nothingElse")
            AddressAnswer.NOT_ASKED -> listOf("It asks to reach $own, and can't until you allow it. $nothingElse")
        }
        else -> listOf(
            onlyServices,
            when (address) {
                AddressAnswer.ALLOWED -> "It can also reach $own, which you approved."
                AddressAnswer.OFF -> "It also asks to reach $own, and can't, because you turned that off."
                AddressAnswer.NOT_ASKED -> "It also asks to reach $own, and can't until you allow it."
            },
        )
    }
}

/** A box to tick in a question. */
internal data class Tick(val name: String, val title: String)

/**
 * A question as it is drawn. All of it is the platform's, except [reason].
 *
 * @property ticks more than one thing to say yes to, each on its own. Empty when there is nothing to choose.
 * @property addresses shown in full, in letters that can't be mistaken for one another.
 * @property yes the button that allows, and [no] the one that doesn't. Closing the question is [no].
 * @property noIsMain true for the question about sending, where keeping apart is what the platform suggests.
 */
internal data class QuestionWords(
    val title: String,
    val ticks: List<Tick> = emptyList(),
    val addresses: List<String> = emptyList(),
    val lines: List<String>,
    val reason: String? = null,
    val yes: String,
    val no: String,
    val noIsMain: Boolean = false,
)

internal fun words(question: Question, catalog: Catalog): QuestionWords {
    val app = visibleText(question.app.name)
    return when (question) {
        is Question.UseBlock ->
            if (question.block.kind == BlockKind.SERVICE) service(app, question, catalog) else phone(app, question)
        is Question.UseAddress -> QuestionWords(
            title = "Let $app connect to ${thisAddress(question.addresses)}?",
            addresses = question.addresses.map(::visibleText),
            lines = listOfNotNull(
                "Anything you save in this app can be sent there. We don't know who runs it or what they do with it.",
                // Stronger words for an address that the person didn't pick themselves.
                if (!question.chosenBySomeoneElse) null
                else if (question.addresses.size == 1) "Someone else chose this address."
                else "Someone else chose these addresses.",
            ),
            yes = "Connect",
            no = "Not now",
        )
        is Question.SendPrivate -> sending(app, question, catalog)
    }
}

private fun thisAddress(addresses: List<String>) = if (addresses.size == 1) "this address" else "these addresses"

private fun service(app: String, question: Question.UseBlock, catalog: Catalog) = QuestionWords(
    title = "Let $app use ${question.block.title}?",
    // An app that read private data before it had this service, or saved copies of it, can send it there from now on.
    lines = question.block.says(question.operations.map { it.name }) +
        listOfNotNull(question.alsoReads.takeIf { it.isNotEmpty() }?.let { readsLine(it, catalog) }),
    yes = "Allow",
    no = "Not now",
)

/**
 * What using these operations of a block means, in the catalog's sentences. The question and the switch on the access
 * screen say the same, so that turning it on there is agreeing to the same thing.
 */
internal fun Block.says(names: List<String>): List<String> {
    val says = operations.filter { it.name in names }.map { it.says }.distinct()
    return if (kind == BlockKind.SERVICE) says + "${service ?: title} also sees your internet address." else says
}

private fun phone(app: String, question: Question.UseBlock): QuestionWords {
    val block = question.block
    val health = block.name == HEALTH
    val period = when {
        question.days == null -> null
        health -> "It gets a summary for each day: ${days(question.days!!)}, and new days when you open the app."
        else -> "It gets ${days(question.days!!)}, and new days when you open the app."
    }
    val goes = when {
        // Whatever else the app has: what it reads can leave through a service that it uses, so this is always said.
        question.alsoUses.isNotEmpty() ->
            "This app also uses ${listed(question.alsoUses.map { it.named() })}. What it reads can be sent there."
        // Then the question about sending follows on its own, and says more than a line here could.
        question.hasOwnAddress -> null
        else -> "This app has no way to send it anywhere."
    }
    val several = question.operations.size > 1
    return QuestionWords(
        title = if (health) "Let $app read your health data?" else "Let $app use your ${small(block.title)}?",
        ticks = if (several) question.operations.map { Tick(it.name, it.title) } else emptyList(),
        lines = listOfNotNull(question.operations.singleOrNull()?.says, period, goes),
        reason = reason(question.reason),
        yes = "Allow",
        no = "Not now",
    )
}

private fun sending(app: String, question: Question.SendPrivate, catalog: Catalog): QuestionWords {
    val kinds = question.kinds.sorted()
    val fresh = (question.kinds - question.covered).sorted()
    val reads = listed(kinds.map { "your " + kindWords(it, catalog) }.distinct())
    return QuestionWords(
        title = "Let $app send ${groupWords(kinds, catalog)} to ${thisAddress(question.addresses)}?",
        addresses = question.addresses.map(::visibleText),
        lines = listOfNotNull(
            if (question.readsNow) "This app can read $reads. It may have saved copies, and those can be sent too."
            else "This app has read $reads before and may have saved copies.",
            // A yes from before named less. What is new is said, so that it is not agreed to unseen.
            if (question.covered.isEmpty() || fresh.isEmpty()) null
            else "You allowed sending before. New since then: ${listed(
                fresh.map { "your " + kindWords(it, catalog) }.distinct(),
            )}.",
            if (question.addresses.size == 1) "We don't know who runs this address. What was sent can't be taken back."
            else "We don't know who runs these addresses. What was sent can't be taken back.",
        ),
        yes = "Allow sending",
        no = "Keep them apart",
        noIsMain = true,
    )
}

/** `health.sleep` is "sleep", and a kind without a type is its block, such as "location". An unknown one is shown as it is. */
internal fun kindWords(kind: String, catalog: Catalog): String {
    val block = catalog.block(kind.substringBefore('.')) ?: return visibleText(kind)
    if ('.' !in kind) return small(block.title)
    return block.operation(kind.substringAfter('.'))?.let { small(it.title) } ?: visibleText(kind)
}

/** For the title: "your health data and location". */
private fun groupWords(kinds: List<String>, catalog: Catalog): String {
    val groups = kinds.map { kind ->
        val name = kind.substringBefore('.')
        if (name == HEALTH) "health data" else catalog.block(name)?.let { small(it.title) } ?: visibleText(name)
    }.distinct()
    return "your " + listed(groups)
}

/** What one line of the request log says happened. Values are shown only for what was sent to someone. */
internal fun LoggedRequest.what(catalog: Catalog): String {
    if (what == Grant.WEB) return "Read its own address"
    if (what == NOTIFICATIONS) return if (outcome == Outcome.DROPPED) "A notification was not shown"
    else "Showed a notification"
    val block = catalog.block(what.substringBefore('.'))
    val operation = block?.operation(what.substringAfter('.'))
    if (block == null || operation == null) return visibleText(what)
    return if (block.kind == BlockKind.SERVICE) "Asked ${block.named()}: ${small(operation.title)}"
    else "Read your ${small(operation.title)}"
}

internal fun LoggedRequest.result(): String? = when (outcome) {
    Outcome.SENT, Outcome.OK -> null
    Outcome.OFFLINE -> "No connection, so nothing was sent"
    Outcome.FAILED -> "It failed"
    Outcome.LIMITED -> "The service wanted fewer requests"
    Outcome.DROPPED -> "It had shown enough for one day"
}

internal const val HEALTH = "health"
internal const val NOTIFICATIONS = "notifications"

/**
 * For the access screen: what stands under an app's switches when it uses location and Android itself gives MiniApps
 * no position. Null when there is nothing to say.
 */
internal fun locationSettingLine(manifest: Manifest, catalog: Catalog, grantedByAndroid: Boolean): String? =
    if (grantedByAndroid || catalog.block(LOCATION) == null || manifest.block(LOCATION) == null) null
    else "Location is off for MiniApps in the phone's settings, so no app gets a position."

/**
 * For the question before an app is removed: Android's permission stays, because it is for all of MiniApps. When the
 * last app that used location goes, the person hears that they can take it back.
 *
 * @param others the descriptions of the apps that stay.
 */
internal fun locationLeftover(
    removed: Manifest?,
    others: List<Manifest?>,
    catalog: Catalog,
    grantedByAndroid: Boolean,
): String? = if (!grantedByAndroid || catalog.block(LOCATION) == null || removed?.block(LOCATION) == null) null
else if (others.any { it?.block(LOCATION) != null }) null
else "No other app uses your location. You can take the permission back from MiniApps in the phone's settings."
