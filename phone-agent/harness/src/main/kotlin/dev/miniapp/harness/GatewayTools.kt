package dev.miniapp.harness

import dev.miniapp.core.ChangeKind
import dev.miniapp.core.FROM_OUTSIDE
import dev.miniapp.core.FoundItems
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.Receipt
import dev.miniapp.core.Refusal
import dev.miniapp.core.SavedChanges
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.ValueKind
import dev.miniapp.core.outsideText
import dev.miniapp.core.visibleText
import dev.miniapp.harness.search.Card
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The tools of the installed apps, for the assistant on the phone. The [Gateway] keeps the rules about access, limits,
 * saving and undoing, and decides again on every call.
 *
 * @param mayChange false on a locked phone, because nobody could see what was changed. Asked as part of the request.
 * @param gave hears of each app whose saved data the assistant gets, before it gets them.
 * @param showUndone tells the person what the assistant took back. That has no Undo.
 * @param show tells the person at once what a request has changed so far, with Undo.
 */
class GatewayTools(
    private val gateway: Gateway,
    private val mayChange: suspend () -> Boolean,
    private val showUndone: suspend (changes: List<SavedChanges>) -> Unit = {},
    private val gave: suspend (appId: String) -> Unit = {},
    /** Offer changes in which the model names the item in words. See [DirectChange]. */
    private val direct: Boolean = true,
    private val show: suspend (requestId: String, changes: List<SavedChanges>) -> Unit,
) : ToolRunner {
    /** The short name of each app, by its id. Once given it stays, so a call can't reach another app after an update. */
    private val names = LinkedHashMap<String, String>()
    private val naming = Mutex()

    private class Offered(
        val app: InstalledApp,
        val manifest: Manifest,
        val name: String,
        val tool: Tool,
        val agentTool: AgentTool,
    )

    /** All that the assistant may use now, for the search. */
    suspend fun all(): List<AgentTool> = offered().map { it.agentTool } + UNDO

    /** What the search may read about the tools that the assistant may use now. */
    internal suspend fun cards(): List<Card> = offered().map { Card.of(it.name, it.manifest, it.tool) }

    /**
     * The first tools of a search result, best first. Changing and deleting need a saved item, so until one was shown
     * the find tool for it stands in their place. A search that found something then offers them.
     *
     * An app writes its own search words, so one could take every place. Two of the eight stay for other apps that were
     * found too. When the person names an app, only that one is in [ranked].
     *
     * With what the person [said], only the tools for what they want are listed, for the likeliest kinds of item.
     */
    suspend fun listed(
        ranked: List<String>,
        limit: Int = 8,
        said: String? = null,
        before: String? = null,
    ): List<AgentTool> {
        val offered = offered().associateBy { it.agentTool.name }
        if (direct && said != null) return offered.wanted(ranked, limit, said, before)
        val found = ranked.flatMap { name ->
            val tool = offered[name]
            // "Three stars was mean, it deserves five" sounds like something new, so a search comes with every add.
            val find = tool?.takeIf { it.tool.provider == ToolProvider.PLATFORM }
                ?.let { offered["${it.name}/find-${it.tool.name.substringAfter('-')}"] }
            val change = tool?.takeIf { direct && it.isChange }
            listOfNotNull(find, change ?: tool?.takeUnless { it.tool.needsItem })
        }.distinctBy { it.agentTool.name }
        val first = found.withOthers(limit)
        return first.map { one ->
            val tool = one.agentTool
            val canChange =
                first.any {
                    it.isChange && it.app.appId == one.app.appId &&
                        it.tool.name.substringAfter('-') == one.tool.name.substringAfter('-')
                }
            when {
                one.isChange -> DirectChange.of(tool)
                tool.name.substringAfter('/').startsWith("find-") -> tool.copy(
                    description = "${tool.description} ${if (canChange) FIND_TO_DELETE else FIND_FIRST}",
                )
                else -> tool
            }
        } + UNDO
    }

    private fun Map<String, Offered>.wanted(
        ranked: List<String>,
        limit: Int,
        said: String,
        before: String?,
    ): List<AgentTool> {
        val verbs =
            Wanted.of(said, values.map { visibleText(it.app.name) }.distinct(), before).flatMap { it.verbs.toList() }
                .distinct()
        val kinds = mutableSetOf<String>()
        return ranked.mapNotNull { this[it] }.flatMap { tool ->
            val kind = "${tool.name}/${tool.tool.name.substringAfter('-')}"
            if (tool.tool.provider != ToolProvider.PLATFORM) listOf(tool)
            else if (kind in kinds || kinds.size == MOST_KINDS) emptyList()
            else {
                kinds += kind
                verbs.mapNotNull { verb -> this["${tool.name}/$verb-${tool.tool.name.substringAfter('-')}"] }
            }
        }.withOthers(limit).map { if (it.isChange || it.isDelete) DirectChange.of(it.agentTool) else it.agentTool } +
            UNDO
    }

    private fun List<Offered>.withOthers(limit: Int): List<Offered> {
        val first = take(limit)
        val most = first.groupBy { it.name }.maxByOrNull { it.value.size } ?: return first
        val others = filter { it.name != most.key }.take(limit / 4)
        val missing = others - first.toSet()
        return first - most.value.takeLast(missing.size).toSet() + missing
    }

    private suspend fun offered(): List<Offered> {
        val apps = gateway.apps()
        val named = naming.withLock {
            for (app in apps.sortedWith(compareBy({ it.installedAt }, { it.appId }))) names.getOrPut(app.appId) {
                val short = app.packageId.substringAfterLast('.')
                generateSequence(1) { it + 1 }.map { if (it == 1) short else "$short-$it" }.first {
                    it != OWN && it !in names.values
                }
            }
            names.toMap()
        }
        return apps.flatMap { app ->
            val name = named.getValue(app.appId)
            val access = gateway.assistantAccess(app.appId)
            // One app that can't be read any more must not keep the others from being used.
            val manifest = try {
                Manifest.parse(app.manifestText)
            } catch (_: Refusal) {
                return@flatMap emptyList()
            }
            manifest.offeredTools.filter { tool ->
                when {
                    tool.readOnly -> access.read
                    tool.needsItem -> access.read && access.change
                    else -> access.change
                }
            }.map {
                Offered(
                    app,
                    manifest,
                    name,
                    it,
                    AgentTool(
                        "$name/${it.name}",
                        visibleText(app.name),
                        manifest.forModel(it),
                        it.inputSchema,
                        !it.readOnly,
                    ),
                )
            }
        }
    }

    /**
     * An app's own text starts with who wrote it, and stays on one line so that it can't look like a part of the prompt.
     * The platform's tools go without that, as in the measurements. Their words are ours.
     */
    private fun Manifest.forModel(tool: Tool) =
        (if (tool.provider == ToolProvider.APP) describe(tool) else tool.description).replace(BREAKS, " ").trim()

    override suspend fun run(requestId: String, call: Call, situation: Situation): Ran {
        val offered = offered()
        val used = offered.find { it.agentTool.name == call.tool }
        val changes = call.tool == UNDO.name || used?.agentTool?.changes == true
        return try {
            when {
                changes && !mayChange() -> Ran.Refused("The phone is locked, so nothing was changed.")
                call.tool == UNDO.name -> undo(requestId)
                used == null -> Ran.Refused("There is no such tool, or it may not be used.")
                else -> when (val outcome = gateway.callTool(used.app.appId, used.tool.name, call.values)) {
                    // What was just saved is read from the receipt, as it was written.
                    is ToolOutcome.NeedsConfirmation -> save(requestId, used, offered, outcome.change).given(
                        used.app.appId,
                    )
                    is ToolOutcome.NothingToChange -> Ran.Refused("There was nothing to change.")
                    is ToolOutcome.Completed -> when {
                        // An app's own changing tool can finish without changing anything. That must not look saved.
                        changes -> Ran.Refused("Nothing was changed.")
                        // Only the fields of a tool result that are known. An app's tool could name others as it likes.
                        outcome.found == null -> Ran.Done(
                            JsonObject(
                                outcome.result.filterKeys {
                                    it in RESULT_FIELDS
                                },
                            ),
                        ).also { gave(used.app.appId) }
                        else -> found(used, offered, outcome.result, outcome.found!!, call.values, situation).also {
                            gave(used.app.appId)
                        }
                    }.given(used.app.appId)
                }
            }
        } catch (e: Refusal) {
            // Only the part that an assistant may be given. The rest can reveal saved data.
            Ran.Refused(e.forAssistant)
        }
    }

    /**
     * Every result that holds something of an app passes here, also what was looked up without the model asking. For an
     * app that holds text someone outside the phone wrote, the model reads first that it is data, and reads the text in
     * its visible form, which changes nothing in what a tool returned that way already. The line is the platform's: a
     * result never brings one of its own under that name, marked or not.
     */
    private suspend fun Ran.given(appId: String): Ran {
        if (this !is Ran.Done) return this
        val own = JsonObject(result - FROM_OUTSIDE_KEY)
        if (!gateway.holdsOutsideText(appId)) return if (own.size == result.size) this else copy(result = own)
        return copy(
            result = JsonObject(
                mapOf(FROM_OUTSIDE_KEY to JsonPrimitive(FROM_OUTSIDE)) +
                    outsideText(own, Int.MAX_VALUE, lines = true) as JsonObject,
            ),
        )
    }

    private suspend fun looked(find: Offered, done: Ran.Done) =
        Looked(Call(find.agentTool.name, JsonObject(emptyMap())), done.given(find.app.appId) as Ran.Done)

    private suspend fun found(
        used: Offered,
        offered: List<Offered>,
        result: JsonObject,
        found: FoundItems,
        asked: JsonObject,
        situation: Situation,
    ): Ran {
        val page = result.getValue("structuredContent").jsonObject
        val items = page.recordItems()
        if (items.isEmpty()) {
            // A small model puts a name into the wrong field, searches for the new value instead of the old one, or
            // looks among the wrong kind of items. So look at everything in this app, first the same kind, and tell the
            // model that these are only close.
            val finds = listOf(used) + offered.filter {
                it != used && it.app.appId == used.app.appId && it.tool.provider == ToolProvider.PLATFORM &&
                    it.tool.name.startsWith("find-")
            }
            val everything = finds.mapNotNull { find ->
                val all = gateway.callTool(
                    find.app.appId,
                    find.tool.name,
                    JsonObject(mapOf("_limit" to JsonPrimitive(50))),
                )
                    as? ToolOutcome.Completed
                val kind = all?.found ?: return@mapNotNull null
                Triple(find, kind, (all.result["structuredContent"] as? JsonObject)?.recordItems().orEmpty())
            }
            // "Moved to the bedroom" says where it is now, so the item isn't found by that.
            val targets = with(MeantItem) { situation.targets() }
            val where = JsonObject(
                asked.filterValues { value ->
                    val words = (value as? JsonPrimitive)?.content.orEmpty().words()
                    words.isEmpty() || !targets.containsAll(words)
                },
            )
            // What was searched for, in any list, before what only shares some other word with the sentence.
            val strong = everything.firstNotNullOfOrNull { (find, kind, items) ->
                items.closeTo(where, used.tool.inputSchema).ifEmpty { null }?.let { Triple(find, kind, it) }
            }
            val shown =
                situation.talk.takeLastWhile {
                    it !is Turn.Person
                }.filterIsInstance<Turn.Used>().flatMap { it.result?.items().orEmpty() }
            val close = strong ?: everything.firstNotNullOfOrNull { (find, kind, items) ->
                situation.closest(items, find.about()).ifEmpty { null }?.let { Triple(find, kind, it) }
            }
            // "found: 0" alone made LFM3 give up, also when the person had told it something new.
            val isThere = away.containsMatchIn(situation.said) || Checks.changing.containsMatchIn(situation.said)
            val add = if (isThere) emptyList() else used.add(offered)
            // The same doubtful items again would only be another push to use them.
            if (close != null && (strong != null || !shown.containsAll(close.third))) {
                val (find, kind, items) = close
                val sort = find.tool.name.substringAfter('-').replace('_', ' ')
                val note = if (strong != null) CLOSE else "$MAYBE_NOT Only this $sort shares a word with it. $SAY_SO"
                return Ran.Done(
                    JsonObject(
                        mapOf(
                            "note" to JsonPrimitive(if (add.isEmpty()) note else "$note $OR_ADD"),
                            "items" to JsonArray(items),
                        ),
                    ),
                    // Something of another kind that only shares a word is hardly what should be deleted.
                    next = offered
                        .of(find, kind.changeTool, kind.deleteTool.takeIf { strong != null || find == used }) + add,
                    // With a good match the whole app was looked through.
                    finished = if (strong != null) finds.map {
                        it.agentTool.name
                    }.toSet() else setOf(used.agentTool.name, find.agentTool.name),
                )
            }
            val note = if (add.isEmpty()) NOTHING else "$NOTHING $OR_ADD"
            return Ran.Done(
                JsonObject(mapOf("found" to JsonPrimitive(0), "note" to JsonPrimitive(note))),
                next = add,
                // The whole app was looked through.
                finished = finds.map { it.agentTool.name }.toSet(),
            )
        }
        val more = if (found.nextCursor == null) emptyMap() else mapOf("more" to JsonPrimitive(true))
        return Ran.Done(
            JsonObject(mapOf("found" to JsonPrimitive(items.size), "items" to JsonArray(items)) + more),
            next = offered.of(used, found.changeTool, found.deleteTool),
            finished = if (more.isEmpty()) setOf(used.agentTool.name) else emptySet(),
        )
    }

    /**
     * "The big jar is finished" sounds like something new to a small model. So before the first add of a request, it
     * sees what is already saved under such a name.
     */
    override suspend fun lookBefore(call: Call, situation: Situation): Looked? {
        val offered = offered()
        val used = offered.find { it.agentTool.name == call.tool } ?: return null
        if (used.tool.provider != ToolProvider.PLATFORM || !used.tool.name.startsWith("add-")) return null
        val find = offered.find {
            it.app.appId == used.app.appId && it.tool.name == "find-${used.tool.name.substringAfter('-')}"
        } ?: return null
        val sinceSaid = situation.talk.takeLastWhile { it !is Turn.Person }.filterIsInstance<Turn.Used>()
        if (sinceSaid.isEmpty()) lookForNamed(call, used, offered, situation)?.let { return it }
        if (sinceSaid.any { it.call.tool == find.agentTool.name }) return null
        return try {
            val all = gateway.callTool(used.app.appId, find.tool.name, JsonObject(mapOf("_limit" to JsonPrimitive(50))))
            val kind = (all as? ToolOutcome.Completed)?.found ?: return null
            val similar =
                (all.result["structuredContent"] as? JsonObject)?.recordItems().orEmpty().closeTo(
                    call.values,
                    used.tool.inputSchema,
                )
                    .filterNot { it.onAnotherDay(call, used, situation) }
            if (similar.isEmpty()) return null
            gave(used.app.appId)
            looked(
                find,
                Ran.Done(
                    JsonObject(mapOf("note" to JsonPrimitive(SIMILAR), "items" to JsonArray(similar))),
                    next = offered.of(find, kind.changeTool, kind.deleteTool),
                    finished = setOf(find.agentTool.name),
                ),
            )
        } catch (_: Refusal) {
            null
        }
    }

    /**
     * The person named a saved item in full, but the new item has nothing of that name in it. "The Earl Grey is on the top
     * shelf" is then about the Earl Grey, whatever a small model wants to add.
     */
    private suspend fun lookForNamed(call: Call, used: Offered, offered: List<Offered>, situation: Situation): Looked? {
        val said = situation.said.words()
        val written = call.values.values.flatMap { (it as? JsonPrimitive)?.content.orEmpty().words() }.toSet()
        val finds = offered.filter {
            it.app.appId == used.app.appId && it.tool.provider == ToolProvider.PLATFORM && it.tool.name.startsWith(
                "find-",
            )
        }
        for (find in finds) try {
            val title = find.tool.inputSchema.titleField()?.removeSuffix("-contains") ?: continue
            val all = gateway.callTool(find.app.appId, find.tool.name, JsonObject(mapOf("_limit" to JsonPrimitive(50))))
            val kind = (all as? ToolOutcome.Completed)?.found ?: continue
            val about = find.about().words()
            val named = (all.result["structuredContent"] as? JsonObject)?.recordItems().orEmpty().filter { item ->
                val words = (item[title] as? JsonPrimitive)?.content.orEmpty().words() - about
                words.isNotEmpty() && said.containsAll(words) && words.none { it in written }
            }
            if (named.isEmpty()) continue
            gave(find.app.appId)
            return looked(
                find,
                Ran.Done(
                    JsonObject(mapOf("note" to JsonPrimitive(SIMILAR), "items" to JsonArray(named.take(5)))),
                    next = offered.of(find, kind.changeTool, kind.deleteTool),
                    finished = setOf(find.agentTool.name),
                ),
            )
        } catch (_: Refusal) {
            continue
        }
        return null
    }

    override suspend fun pick(call: Call, situation: Situation): Picked {
        val offered = offered()
        val used =
            offered.find { it.agentTool.name == call.tool && (it.isChange || it.isDelete) } ?: return Picked.Nothing
        val here = pick(call, used, offered, situation)
        if (here != Picked.Nothing) return here
        // An app can keep similar things in two lists, such as what was lent and what was borrowed, and a small model takes
        // the wrong one. So the same change is tried in the other lists. It counts only if exactly one item is clearly meant.
        val given = call.values.keys.filter { !it.startsWith("_") }
        // The neighbour of a parcel is no parcel. So something of another kind is deleted only if that kind was said.
        val said = situation.said.words()
        fun Offered.isSaid() =
            tool.name.substringAfter('-').replace('_', ' ').words().any { word -> said.any { it.isLike(word) } }
        val others =
            offered.filter {
                it.app.appId == used.app.appId && it.isChange == used.isChange && it.isDelete == used.isDelete &&
                    it != used && (it.isChange || it.isSaid())
            }
        suspend fun inList(other: Offered, values: JsonObject) = pick(
            Call(other.agentTool.name, values),
            other,
            offered,
            situation.copy(tools = (situation.tools + other.agentTool).distinctBy { it.name }),
        )
        val (fitting, rest) = others.partition {
            (it.tool.inputSchema["properties"] as? JsonObject).orEmpty().keys.containsAll(given)
        }
        val found = fitting.map { inList(it, call.values) }
        found.filterIsInstance<Picked.Item>().singleOrNull()?.let { return it }
        if (!used.isChange) return Picked.Nothing
        // The form was for another kind of item, so its values don't count. The model sees the item and fills in the right one.
        val which = JsonObject(call.values.filterKeys { it == DirectChange.WHICH })
        return (found + rest.map { inList(it, which) }).filterIsInstance<Picked.ToSee>().singleOrNull()
            ?: Picked.Nothing
    }

    private suspend fun pick(call: Call, used: Offered, offered: List<Offered>, situation: Situation): Picked {
        val find = offered.find {
            it.app.appId == used.app.appId && it.tool.name == "find-${used.tool.name.substringAfter('-')}"
        } ?: return Picked.Nothing
        return try {
            val (kind, items) = everyItem(find)
            // Another form of the same value, such as "Yes" for true, has to count as the same.
            val shaped = (Checks.shape.check(call, situation) as? Checked.Fine)?.call ?: call
            // Which item it is, only code decides. An id that the model made up never gets further.
            val which = (call.values[DirectChange.WHICH] as? JsonPrimitive)?.content.orEmpty()
            val given = shaped.values - DirectChange.WHICH - ItemNumbers.ID - ItemNumbers.VERSION - ItemNumbers.NUMBER
            // A small model also writes the name of the item into its title. That is no new value.
            val title = used.tool.inputSchema.titleField()
            val written = (given[title] as? JsonPrimitive)?.content?.words().orEmpty()
            val again = written.isNotEmpty() && which.isNotBlank() && given.size > 1 && written == which.words()
            fun JsonObject.hasTitle() =
                (this[title] as? JsonPrimitive)?.content?.letters() == (given[title] as? JsonPrimitive)?.content
                    ?.letters()
            // "Change the Hill walk to Lake": another item may be called Lake already, and this one still gets that name.
            val isNew = written.isNotEmpty() && Regex(
                "\\b(?:to|into|as) (?:the )?${Regex.escape((given[title] as JsonPrimitive).content)}(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(situation.said)
            val named = again || written.isNotEmpty() && !isNew && items.any { it.hasTitle() }
            val without = JsonObject(if (named) given - title!! else given)
            val choice = MeantItem.choose(Call(call.tool, without), which, items, situation)
            // It names the item only if the item that was found is called that.
            val chosen = (choice as? MeantItem.Choice.Of)?.items?.singleOrNull()
            val values = if (named && !again && chosen?.hasTitle() == false) given.let(::JsonObject) else without
            // Through the same way as every other lookup, so that text from outside is marked.
            suspend fun shown(shown: List<JsonObject>) = looked(
                find,
                Ran.Done(
                    JsonObject(mapOf("items" to JsonArray(shown))),
                    next = offered.of(find, kind.changeTool, kind.deleteTool),
                    finished = setOf(find.agentTool.name),
                ),
            )
            if (choice != MeantItem.Choice.Nothing) gave(used.app.appId)
            when (choice) {
                MeantItem.Choice.Nothing -> Picked.Nothing
                MeantItem.Choice.Unclear -> Picked.ToSee(
                    shown(situation.closest(items, find.about()).ifEmpty { items.take(5) }),
                )
                is MeantItem.Choice.Doubtful -> Picked.Ask(
                    shown(listOf(choice.item)),
                    MeantItem.doubt(call.tool, choice.item),
                    Asked(call.tool, choice.item["_id"]),
                )
                is MeantItem.Choice.Of -> {
                    val item = choice.items.singleOrNull() ?: return Picked.Ask(
                        shown(choice.items.take(5)),
                        MeantItem.question(choice.items),
                    )
                    val change =
                        Call(
                            call.tool,
                            JsonObject(
                                values + mapOf("_id" to item.getValue("_id"), "_version" to item.getValue("_version")),
                            ),
                        )
                    if (!used.isDelete && values.none {
                            !it.key.startsWith("_")
                        } && "_remove" !in values || DirectChange.needsOldValue(change, item, situation.said)
                    ) Picked.ToSee(
                        shown(listOf(item)),
                    )
                    else Picked.Item(shown(listOf(item)), change)
                }
            }
        } catch (_: Refusal) {
            Picked.Nothing
        }
    }

    /** "The Lake" is "lake". "Bag A" isn't "Bag B". */
    private fun String.letters() = Regex("""[\p{L}\p{M}\d]+""").findAll(lowercase()).map {
        it.value
    }.toList().let { if (it.firstOrNull() == "the") it.drop(1) else it }

    /** All saved items of a kind, up to a limit, because one that is left out can't be found or asked about. */
    private suspend fun everyItem(find: Offered): Pair<FoundItems, List<JsonObject>> {
        val items = mutableListOf<JsonObject>()
        var cursor: String? = null
        while (true) {
            val asked = mapOf("_limit" to JsonPrimitive(50)) + listOfNotNull(
                cursor?.let { "_cursor" to JsonPrimitive(it) },
            )
            val page = gateway.callTool(find.app.appId, find.tool.name, JsonObject(asked)) as ToolOutcome.Completed
            items += (page.result["structuredContent"] as? JsonObject)?.recordItems().orEmpty()
            cursor = page.found!!.nextCursor
            if (cursor == null || items.size >= MOST_ITEMS) return page.found!! to items
        }
    }

    override suspend fun lookBeforeAsking(situation: Situation): Looked? {
        val offered = offered()
        // Only the likeliest app, which is the first one, because the question may be about nothing that is saved.
        val first = situation.tools.firstNotNullOfOrNull { tool ->
            offered.find {
                it.agentTool.name == tool.name
            }
        } ?: return null
        val finds = situation.tools.mapNotNull { tool -> offered.find { it.agentTool.name == tool.name } }
            .filter {
                it.app.appId == first.app.appId && it.tool.provider == ToolProvider.PLATFORM && it.tool.name.startsWith(
                    "find-",
                )
            }
        for (find in finds) try {
            val all = gateway.callTool(find.app.appId, find.tool.name, JsonObject(mapOf("_limit" to JsonPrimitive(50))))
            val kind = (all as? ToolOutcome.Completed)?.found ?: continue
            val close =
                situation.closest(
                    (all.result["structuredContent"] as? JsonObject)?.recordItems().orEmpty(),
                    find.about(),
                )
            if (close.isEmpty()) continue
            gave(find.app.appId)
            return looked(
                find,
                Ran.Done(
                    JsonObject(mapOf("items" to JsonArray(close))),
                    next = offered.of(find, kind.changeTool, kind.deleteTool),
                    finished = setOf(find.agentTool.name),
                ),
            )
        } catch (_: Refusal) {
            continue
        }
        return null
    }

    /** A walk at the same place on another day is another walk, unless the person speaks of a change. */
    private fun JsonObject.onAnotherDay(call: Call, used: Offered, situation: Situation): Boolean {
        // "Leonie's birthday is on Friday" tells something about a Leonie who is there already.
        val title = used.tool.inputSchema.titleField()?.let { this[it] as? JsonPrimitive }?.content.orEmpty()
        if (title.isNotEmpty() && Regex("\\b${Regex.escape(title)}['’]s?\\s", RegexOption.IGNORE_CASE).containsMatchIn(
                situation.said,
            )
        ) return false
        if (!situation.saysDays() || Checks.changing.containsMatchIn(situation.said)) return false
        val fields = used.tool.inputSchema["properties"] as? JsonObject ?: return false
        return fields.any { (name, field) ->
            ((field as? JsonObject)?.get("format") as? JsonPrimitive)?.content == "date" &&
                call.values[name] != null && this[name] != null && call.values[name] != this[name]
        }
    }

    private fun Offered.about() = visibleText(app.name) + " " + tool.name.replace('-', ' ')

    private fun Offered.add(offered: List<Offered>) = offered.of(this, "add-${tool.name.substringAfter('-')}")

    private fun JsonObject.recordItems() = getValue("records").jsonArray.map { it.jsonObject }
        .map { item(it.getValue("id"), it.getValue("version"), it.getValue("data").jsonObject) }

    private suspend fun save(requestId: String, used: Offered, offered: List<Offered>, change: PendingChange): Ran {
        if (!mayChange()) {
            gateway.cancel(change.changeId)
            return Ran.Refused("The phone is locked, so nothing was changed.")
        }
        return withContext(NonCancellable) {
            val receipt = try {
                gateway.confirm(change.changeId, requestId)
            } catch (e: Exception) {
                gateway.cancel(change.changeId)
                throw e
            }
            // It is saved now. Whatever goes wrong from here on, nobody may hear that nothing was changed.
            try {
                savedNow(requestId, used, offered, change, receipt)
            } catch (_: Exception) {
                Ran.Done(JsonObject(mapOf(Conversation.SAVED to JsonArray(emptyList()))), words = "Saved.")
            }
        }
    }

    private suspend fun savedNow(
        requestId: String,
        used: Offered,
        offered: List<Offered>,
        change: PendingChange,
        receipt: Receipt,
    ): Ran {
        show(requestId, gateway.savedBy(requestId))
        val mayRead = gateway.assistantAccess(used.app.appId).read
        if (mayRead) gave(used.app.appId)
        val items = if (!mayRead) emptyList() else receipt.changes.map { saved ->
            val now = saved.after
            if (now == null) JsonObject(mapOf("deleted" to (saved.before?.data ?: JsonObject(emptyMap()))))
            else item(JsonPrimitive(saved.recordId), JsonPrimitive(now.version), now.data)
        }
        val types = receipt.changes.filter { it.after != null }.map { it.type }.distinct()
        val words = gateway.savedAs(change.changeId)
        return Ran.Done(
            JsonObject(mapOf(Conversation.SAVED to JsonArray(items))),
            next = types.flatMap { offered.of(used, "change-$it", "delete-$it") },
            words = words.inWords(names = mayRead) + "." + if (mayRead) change.values(
                besides = words.changes.singleOrNull()?.name,
            ) else "",
        )
    }

    /**
     * What was written into the item, one value on each line. A small model saves a wrong value now and then, and the
     * person can only take back what they see. So this is made from what was saved, and never by the model.
     */
    private fun PendingChange.values(besides: String?): String {
        val item = preview.singleOrNull()?.takeIf { it.kind != ChangeKind.DELETE } ?: return ""
        val written = item.fields.filter { it.changed && (it.after?.text ?: "") != besides }
        val lines = written.take(MOST_VALUES).map { "${it.name}: ${it.after?.inWords()?.short() ?: "empty now"}" }
        val more = if (written.size > MOST_VALUES) listOf("and ${written.size - MOST_VALUES} more") else emptyList()
        return (lines + more).joinToString("") { "\n$it" }
    }

    /** The preview shows a list as it is saved, with brackets. Here it is for reading. */
    private fun PreviewValue.inWords(): String = when (kind) {
        ValueKind.YES_OR_NO -> if (text == "true") "yes" else "no"
        ValueKind.LIST -> try {
            val list = Json.parseToJsonElement(text).jsonArray
            if (list.isEmpty()) "none" else list.joinToString {
                visibleText(it.jsonPrimitive.content.replace(BREAKS, " "))
            }
        } catch (_: IllegalArgumentException) {
            text
        }
        else -> text
    }

    private fun String.short() =
        replace(BREAKS, " ").let { if (it.length > LONGEST_VALUE) it.take(LONGEST_VALUE).trimEnd() + "…" else it }

    private suspend fun undo(requestId: String): Ran = withContext(NonCancellable) {
        val undone = gateway.undoLastRequest(during = requestId)
        val words = try {
            showUndone(undone)
            undone.map {
                it to gateway.assistantAccess(it.appId).read
            }.onEach { (changes, mayRead) -> if (mayRead) gave(changes.appId) }
                .joinToString(" ") { (changes, mayRead) -> "Taken back: ${changes.inWords(names = mayRead)}." }
        } catch (_: Exception) {
            "Taken back."
        }
        // The names of saved items are only for the person: an undo can reach any app, and saved text can say anything.
        Ran.Done(JsonObject(mapOf(Conversation.TAKEN_BACK to JsonPrimitive(true))), words = words)
    }

    /** An app's field can't be called `_id` or `_version`, so these two are always the platform's. */
    private fun item(id: JsonElement, version: JsonElement, data: JsonObject) =
        JsonObject(mapOf("_id" to id, "_version" to version) + (data - "_id" - "_version"))

    private fun List<Offered>.of(used: Offered, vararg tools: String?) =
        filter { it.app.appId == used.app.appId && it.tool.name in tools }.map { it.agentTool }

    private val Offered.isChange get() = tool.provider == ToolProvider.PLATFORM && tool.name.startsWith("change-")

    private val Offered.isDelete get() = tool.provider == ToolProvider.PLATFORM && tool.name.startsWith("delete-")

    private val Tool.needsItem get() = provider == ToolProvider.PLATFORM && annotations.destructive == true

    companion object {
        private val BREAKS = Regex("""[\s\p{Z}\p{Cc}]+""")
        /** The app part of the assistant's own tools. No app gets this name. */
        private const val OWN = "assistant"
        /** In a result, before everything else. No field of an item is at that level. */
        const val FROM_OUTSIDE_KEY = "fromOutside"
        private val RESULT_FIELDS = setOf("content", "structuredContent", "isError")
        private const val MOST_VALUES = 6
        private const val MOST_ITEMS = 500
        /** In 136 practice requests the right kind was always among the first four, and once it was the fourth. */
        private const val MOST_KINDS = 4
        private const val LONGEST_VALUE = 80
        /** With such a word the person wants something gone, so nothing is added. English so far, like the numbers. */
        internal val away =
            Regex(
                """\b(delete|remove|erase|scrap|get rid of|throw out|take .{1,60} (off|out)|cancel)\b""",
                RegexOption.IGNORE_CASE,
            )
        const val SIMILAR =
            "This is already saved. If the person means one of these, change it. If it is a new one, add it."
        const val NOTHING = "Nothing saved matches."
        const val OR_ADD = "If the person told you something new, add it now."
        const val CLOSE = "Nothing matches exactly. These are the closest. " +
            "If one is what the person means, go on with it without asking."
        const val MAYBE_NOT = "This may not be saved."
        const val SAY_SO = "If it isn't what the person means, say that it isn't saved."
        /** An app's own tool names can't contain a hyphen, so only the platform's find tools get this. */
        const val FIND_FIRST = "To change or delete one, find it first."
        const val FIND_TO_DELETE = "To delete one, find it first."
        val UNDO = AgentTool(
            "assistant/undo_last",
            "",
            "Takes back the last thing that was saved, changed or deleted.",
            JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(emptyMap()))),
            changes = true,
        )
    }
}
