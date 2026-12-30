package dev.miniapp.studio.connection

import dev.miniapp.studio.connection.BuilderEvent.Preview
import dev.miniapp.studio.connection.BuilderEvent.StopReason
import java.io.File
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Stands in for the builder: no computer, no AI and no cost. It follows the same rules as the real service,
 * including request IDs, and keeps its state in [folder], as the real one keeps its own.
 *
 * What it plays depends on a word in the text, see [Script].
 *
 * @param packages gives the signed package of a version, or null when this build has none.
 * @param pace the time between two events.
 * @param designs true to start with the conversation that shapes the app, and false to act like an older builder.
 */
class ScriptedBuilder(
    private val folder: File,
    private val packages: (version: Int) -> ByteArray?,
    private val pace: Duration = 1_200.milliseconds,
    private val designs: Boolean = false,
) : BuilderConnection {
    /** The other scripts end like [FULL] once the person has answered. */
    enum class Script(internal val word: Regex) {
        IMPOSSIBLE(Regex("\\bcamera\\b", RegexOption.IGNORE_CASE)),
        FAILED_CHECK(Regex("\\btiny\\b", RegexOption.IGNORE_CASE)),
        LOST_CONNECTION(Regex("\\btunnel\\b", RegexOption.IGNORE_CASE)),
        FULL(Regex("")),
        ;

        internal companion object {
            fun of(text: String) = entries.first { it.word.containsMatchIn(text) }
        }
    }

    @Serializable
    private data class State(val projects: Map<String, Run> = emptyMap(), val answers: Map<String, Answer> = emptyMap())

    @Serializable
    private data class Answer(val request: String, val accepted: Accepted)

    @Serializable
    private data class Run(
        val script: Script,
        val title: String,
        val events: List<BuilderEvent> = emptyList(),
        /** What happens next by itself. The numbers are set when it happens. */
        val coming: List<BuilderEvent> = emptyList(),
        val signedVersion: Int = 0,
        /** True from the pick of a layout on. A message then changes the app, and asks for no other layouts. */
        val picked: Boolean = false,
        val losesConnection: Boolean = false,
        val designs: Boolean = false,
        /** The idea that was picked. */
        val idea: String? = null,
        /** How far the drawing of each version has changed. */
        val changed: Map<String, Int> = emptyMap(),
    ) {
        val drafts get() = events.filterIsInstance<BuilderEvent.Draft>()

        val open: BuilderEvent.OpensChoice?
            get() {
                val closed = events.filterIsInstance<BuilderEvent.Answered>().map { it.eventId }
                return events.filterIsInstance<BuilderEvent.OpensChoice>().lastOrNull { it.id !in closed }
            }

        fun add(event: BuilderEvent) = copy(events = events + event.numbered(events.size + 1))

        fun then(vararg next: BuilderEvent) = copy(coming = next.toList())
    }

    private val lock = Mutex()
    private val changes = MutableStateFlow(0)
    private val file = File(folder, "scripted-builder.json")
    private var loaded: State? = null

    override val isOnPhone = true

    override suspend fun status() = BuilderStatus(BuilderStatus.SCRIPTED, designs)

    override suspend fun projects() = lock.withLock { state().projects.map { (id, run) -> run.info(id) }.reversed() }

    override suspend fun project(projectId: String) = lock.withLock { run(projectId).info(projectId) }

    override suspend fun start(requestId: String, text: String, photos: List<Photo>): Accepted {
        val id = "p_" + sha256(requestId.encodeToByteArray()).take(16)
        return once(requestId, "start\n$text\n${photos.size}", id) {
            val run = Run(Script.of(text), text.take(40), designs = designs)
            if (designs) run.add(said(text, photos, Step.DESIGNING)).ask() else run.add(said(text, photos)).begin()
        }
    }

    override suspend fun say(projectId: String, requestId: String, text: String, photos: List<Photo>, about: About?) =
        once(requestId, "say\n$projectId\n$text\n${photos.size}" + (about?.let { "\n$it" } ?: ""), projectId) {
            val run = run(projectId)
            if (run.coming.isNotEmpty()) throw refused(RefusedCode.BUSY)
            val open = run.open
            if (run.designs) {
                if (about != null && run.drafts.none { it.version == about.version }) throw refused(
                    RefusedCode.BAD_REQUEST,
                )
                val asked = run.close(null, Step.DESIGNING).add(said(text, photos, Step.DESIGNING, about))
                return@once when {
                    run.drafts.isNotEmpty() -> asked.draw(about?.version)
                    open is BuilderEvent.Layouts -> asked.offer("Thinking of other ideas", 1)
                    open is BuilderEvent.Ask -> asked.note(text)
                    else -> asked.ask()
                }
            }
            val asked = run.close(null, if (open is BuilderEvent.Layouts) Step.LAYOUTS else Step.DESCRIBED)
                .copy(script = Script.of(text)).add(said(text, photos))
            when {
                open is BuilderEvent.Layouts -> asked.then(progress(Step.LAYOUTS, "Drawing other layouts"), layouts(1))
                asked.picked || asked.signedVersion > 0 -> asked.build()
                else -> asked.begin()
            }
        }

    override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String) =
        once(requestId, "choose\n$projectId\n$eventId\n$choice", projectId) {
            val run = run(projectId)
            val open = run.open
            if (open?.id != eventId) throw refused(RefusedCode.CHOICE_CLOSED)
            if (open.choices.none { it.id == choice }) throw refused(RefusedCode.BAD_REQUEST)
            when (open) {
                is BuilderEvent.Ask -> when (choice) {
                    STOP -> run.close(choice, Step.STOPPED)
                        .then(stopped(StopReason.DECLINED, "Nothing was made.", run.signedVersion))
                    CLOSEST -> run.close(choice, Step.DESIGNING).copy(script = Script.FULL).ask()
                    else -> run.close(choice, Step.DESIGNING).note(open.choices.first { it.id == choice }.label)
                }
                // In the design conversation a build begins here and nowhere else.
                is BuilderEvent.Proposal -> if (choice == BuilderEvent.Proposal.BUILD) {
                    run.close(choice, Step.BUILDING).copy(losesConnection = run.script == Script.LOST_CONNECTION)
                        .build()
                } else run.close(choice, Step.DESIGNING)
                is BuilderEvent.Layouts ->
                    if (run.designs) run.close(choice, Step.DESIGNING).copy(idea = choice).draw(null)
                    else run.close(choice, Step.BUILDING).copy(picked = true).build()
                is BuilderEvent.Question -> when (choice) {
                    "stop" -> run.close(choice, Step.STOPPED)
                        .then(stopped(StopReason.DECLINED, "Nothing was made.", run.signedVersion))
                    "closest" -> run.close(choice, Step.DESCRIBED).copy(script = Script.FULL).begin()
                    else -> run.close(choice, Step.BUILDING).copy(script = Script.FULL).build()
                }
                // The demo has no Playground to look in, so it never sends one.
                is BuilderEvent.Similar -> run.close(choice, Step.DESIGNING)
                is Preview -> if (choice == Preview.APPROVE) {
                    run.close(choice, Step.APPROVED).sign(open)
                } else {
                    run.close(choice, Step.STOPPED).copy(picked = false)
                        .then(stopped(StopReason.DISCARDED, "The draft is gone.", run.signedVersion))
                }
            }
        }

    override suspend fun ready(projectId: String, requestId: String, version: String?) =
        once(requestId, "ready\n$projectId\n$version", projectId) {
            val run = run(projectId)
            if (run.coming.isNotEmpty()) throw refused(RefusedCode.BUSY)
            val draft = if (version == null) run.drafts.lastOrNull() else run.drafts.find { it.version == version }
            val open = run.open
            when {
                draft == null -> run.close(null, Step.DESIGNING).add(
                    BuilderEvent.Said(0, Step.DESIGNING, text = "There is nothing to build yet. Pick an idea first."),
                )
                open is BuilderEvent.Proposal && open.version == draft.version -> run
                else -> run.close(null, Step.DESIGNING).add(proposal(draft, run.signedVersion))
            }
        }

    override suspend fun cancel(projectId: String, requestId: String) =
        once(requestId, "cancel\n$projectId", projectId) {
            val run = run(projectId)
            if (run.coming.isEmpty() && run.open == null) return@once run
            // A preview waits for its own answer, and signing is never interrupted.
            if (run.open is Preview || run.events.last().step == Step.APPROVED) return@once run
            run.close(null, Step.STOPPED).copy(coming = emptyList())
                .add(stopped(StopReason.CANCELLED, "You stopped this. Nothing new was made.", run.signedVersion))
        }

    override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = flow {
        var last = after
        lock.withLock { run(projectId) }
        onOpen()
        while (true) {
            val seen = changes.value
            val run = lock.withLock { run(projectId) }
            val new = run.events.filter { it.id > last }
            for (event in new) {
                emit(event)
                last = event.id
            }
            when {
                new.isNotEmpty() -> Unit
                run.coming.isEmpty() -> changes.first { it != seen }
                run.losesConnection && run.coming.first().step == Step.BUILDING -> {
                    // The builder keeps working while nobody is connected.
                    advance(projectId, losesConnection = false)
                    throw BuilderProblem.Unreachable("The script lost the connection")
                }
                else -> {
                    delay(pace)
                    advance(projectId, run.losesConnection)
                }
            }
        }
    }

    override suspend fun file(fileId: String, maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
        val bytes = pictures[fileId]?.invoke()
            ?: (1..MAX_VERSIONS).firstNotNullOfOrNull { version -> packages(version)?.takeIf { fileId(it) == fileId } }
            ?: throw refused(RefusedCode.NOT_FOUND)
        if (bytes.size > maxBytes) throw refused(RefusedCode.TOO_LARGE)
        bytes
    }

    // The script of the design conversation

    private fun Run.ask() = then(
        progress(Step.DESIGNING, "Thinking about your app"),
        if (script == Script.IMPOSSIBLE) BuilderEvent.Ask(
            0,
            Step.DESIGNING,
            question = "Apps can't use the camera yet. Shall I draw the closest version, " +
                "where you pick a color by hand?",
            choices = listOf(Choice(CLOSEST, "Draw the closest version"), Choice(STOP, "Don't make it")),
        ) else BuilderEvent.Ask(
            0,
            Step.DESIGNING,
            question = "When would you fill it in?",
            choices = listOf(Choice("evening", "Every evening"), Choice("any", "Whenever I think of it")),
        ),
    )

    /** @param moment what the person answered, in the choice's words or in their own. */
    private fun Run.note(moment: String) = offer(
        "Thinking of a few ideas",
        0,
        BuilderEvent.Notes(
            0,
            Step.DESIGNING,
            listOf(
                BuilderEvent.Note("What it's for", "Seeing how your year went, one mood for each day.", guess = true),
                BuilderEvent.Note("When you use it", moment.take(300), guess = false),
                BuilderEvent.Note("What it keeps", "A date and one of five moods.", guess = true),
            ),
        ),
    )

    private fun Run.offer(doing: String, round: Int, vararg first: BuilderEvent) =
        then(*first, progress(Step.DESIGNING, doing), layouts(round, Step.DESIGNING))

    /** @param version what to change, or null for the draft in front. */
    private fun Run.draw(version: String?): Run {
        val from = if (version == null) drafts.lastOrNull() else drafts.first { it.version == version }
        val change = if (from == null) 0 else (changed[from.version] ?: 0) + 1
        val next = "v${drafts.size + 1}"
        val idea = idea ?: IDEAS.first()
        val today = when (idea) {
            "months" -> ScriptPictures.todayInMonths
            "list" -> ScriptPictures.todayInList
            else -> ScriptPictures.todayInColumns
        }
        val year = picture(drawing(idea, change.coerceAtMost(CHANGES.lastIndex)), "A year of colored squares")
        return copy(changed = changed + (next to change), idea = idea).then(
            progress(Step.DESIGNING, if (from == null) "Drawing your app" else "Changing the drawing"),
            BuilderEvent.Draft(
                0,
                Step.DESIGNING,
                next,
                from?.version,
                APP_NAME,
                description = CHANGES.getOrNull(change) ?: "The same again. This demo has no more changes to draw.",
                screens = listOf(
                    BuilderEvent.DraftScreen(
                        "year",
                        "Your year",
                        year,
                        listOf(
                            BuilderEvent.DraftPart("squares", 12, 24, 184, 332),
                            part("today", today, leadsTo = "day"),
                        ),
                    ),
                    BuilderEvent.DraftScreen(
                        "day",
                        "One day",
                        picture(DAY, "One large square and five colors to choose from"),
                        listOf(
                            part("back", ScriptPictures.back, leadsTo = "year"),
                            part("moods", ScriptPictures.choices),
                        ),
                    ),
                ),
                ideas = listOfNotNull(NEXT.getOrNull(change)),
            ),
        )
    }

    private fun part(id: String, at: IntArray, leadsTo: String? = null) =
        BuilderEvent.DraftPart(id, at[0], at[1], at[2], at[3], leadsTo)

    private fun proposal(draft: BuilderEvent.Draft, signedVersion: Int) = BuilderEvent.Proposal(
        0, Step.DESIGNING, draft.version, APP_NAME,
        summary = "A diary with one mood for each day, and your year as one picture.",
        statements = listOf(
            "You can pick a mood for today",
            "The year shows every saved day",
            "You can change today's mood",
        ),
        guesses = listOf("It sends no reminders"),
        changes = if (signedVersion > 0) listOf("Each day can have a note") else emptyList(),
        choices = listOf(
            Choice(BuilderEvent.Proposal.BUILD, "Build it"),
            Choice(BuilderEvent.Proposal.NOT_YET, "Not yet"),
        ),
    )

    // The script

    private fun Run.begin(): Run = if (script == Script.IMPOSSIBLE) {
        then(
            progress(Step.DESCRIBED, "Thinking about your app"),
            BuilderEvent.Question(
                0,
                Step.DESCRIBED,
                problem = "Apps can't use the camera yet.",
                question = "Shall I make the closest version, where you pick a color by hand?",
                choices = listOf(Choice("closest", "Make the closest version"), Choice("stop", "Don't make it")),
            ),
        )
    } else {
        copy(losesConnection = script == Script.LOST_CONNECTION).then(
            progress(Step.DESCRIBED, "Thinking about your app"),
            BuilderEvent.Plan(
                0,
                Step.DESCRIBED,
                summary = "A diary with one mood for each day, and your year as one picture.",
                assumptions = listOf("Five moods, each with a name and a color", "One mood for each day"),
                statements = listOf(
                    "You can pick a mood for today",
                    "The year shows every saved day",
                    "You can change today's mood",
                ),
            ),
            layouts(0),
        )
    }

    private fun Run.build(): Run {
        val next = signedVersion + 1
        val start = listOf(progress(Step.BUILDING, "Writing the app"), progress(Step.BUILDING, "Checking the app"))
        val end = if (script == Script.FAILED_CHECK) BuilderEvent.Question(
            0,
            Step.BUILDING,
            problem = "Days are too small to tap.",
            question = "How should picking a day work?",
            stillWorks = stillWorks(signedVersion),
            choices = listOf(Choice("fix-1", "Tap a month, then a day"), Choice("fix-2", "Show one month at a time")),
        ) else Preview(
            0, Step.PREVIEW,
            name = APP_NAME,
            version = next,
            pictures = listOf(
                picture(COLUMNS, "The whole year, one column for each month"),
                picture(LIST, "The last nine days as a list"),
            ),
            stores = listOf(
                BuilderEvent.Stored("Day", listOf("Date", "Mood") + if (next > 1) listOf("Note") else listOf()),
            ),
            // The four that the platform gives every kind of saved item, as its install question lists them.
            tools = listOf(
                BuilderEvent.Tool("Find Day", "Finds saved days.", changes = false),
                BuilderEvent.Tool("Add Day", "Adds a mood for a day.", changes = true),
                BuilderEvent.Tool("Change Day", "Changes a saved day.", changes = true),
                BuilderEvent.Tool("Delete Day", "Deletes a saved day.", changes = true),
            ),
            resetsAccess = next == 2,
            choices = listOf(Choice(Preview.APPROVE, "Use this app"), Choice(Preview.DISCARD, "Don't keep it")),
        )
        return copy(coming = start + end)
    }

    private fun Run.sign(preview: Preview): Run {
        val bytes = packages(preview.version) ?: return then(
            progress(Step.PREVIEW, "Signing didn't work. This demo has no app for this version."),
            preview,
        )
        return copy(signedVersion = preview.version).then(
            BuilderEvent.Ready(
                0,
                Step.READY,
                name = preview.name,
                appId = APP_ID,
                version = preview.version,
                file = BuilderEvent.PackageFile(
                    fileId(bytes),
                    "practice-year-${preview.version}.miniapp",
                    bytes.size.toLong(),
                    sha256(bytes),
                ),
                resetsAccess = preview.resetsAccess,
            ),
        )
    }

    /** Without a choice, a message or a cancel closed it. */
    private fun Run.close(choice: String?, step: Step): Run =
        open?.let { add(BuilderEvent.Answered(0, step, it.id, choice)) } ?: this

    private fun layouts(round: Int, step: Step = Step.LAYOUTS): BuilderEvent.Layouts {
        val all = listOf(
            BuilderEvent.Layout(
                "columns",
                "A column for each month",
                "The whole year fits on one screen. Single days are small.",
                picture(DRAFT_COLUMNS, "Twelve tall columns of small squares"),
            ),
            BuilderEvent.Layout(
                "months",
                "Twelve small months",
                "Easy to find a date. Reads less like one picture.",
                picture(DRAFT_MONTHS, "Twelve small grids, three in a row"),
            ),
            BuilderEvent.Layout(
                "list",
                "A list of days",
                "The easiest to read. You never see the whole year at once.",
                picture(DRAFT_LIST, "A list with one colored square and one line for each day"),
            ),
        )
        val shown = if (round == 0) all else all.takeLast(2)
        return BuilderEvent.Layouts(0, step, shown, shown.map { Choice(it.choice, it.name) })
    }

    private fun said(text: String, photos: List<Photo>, step: Step = Step.DESCRIBED, about: About? = null) =
        BuilderEvent.Said(
            0,
            step,
            BuilderEvent.Speaker.PERSON,
            if (photos.isEmpty()) text else "$text\n(${photos.size} ${if (photos.size == 1) "photo" else "photos"})",
            about = about,
        )

    private fun progress(step: Step, text: String) = BuilderEvent.Progress(0, step, text)

    private fun stopped(reason: StopReason, text: String, version: Int) =
        BuilderEvent.Stopped(0, Step.STOPPED, reason, text, stillWorks(version))

    private fun stillWorks(version: Int) = if (version > 0) "The version you have now still works." else null

    private fun picture(name: String, description: String) = Picture(
        pictureId(name),
        ScriptPictures.WIDTH,
        ScriptPictures.HEIGHT,
        description,
    )

    // State

    private suspend fun state(): State = loaded ?: withContext(Dispatchers.IO) {
        if (file.exists()) ContractJson.decodeFromString<State>(file.readText()) else State()
    }.also { loaded = it }

    private suspend fun save(state: State) {
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            file.replaceWith(ContractJson.encodeToString(state).encodeToByteArray())
        }
        loaded = state
        changes.update { it + 1 }
    }

    private suspend fun run(projectId: String) = state().projects[projectId] ?: throw refused(RefusedCode.NOT_FOUND)

    /** Does the work of a request the first time, and only repeats the answer after that. */
    private suspend fun once(requestId: String, request: String, projectId: String, work: suspend () -> Run): Accepted =
        lock.withLock {
            val earlier = state().answers[requestId]
            if (earlier != null) {
                if (earlier.request != request) throw refused(RefusedCode.REQUEST_REUSED)
                return@withLock earlier.accepted
            }
            val run = work()
            val accepted = Accepted(projectId, run.events.size)
            val state = state()
            save(State(state.projects + (projectId to run), state.answers + (requestId to Answer(request, accepted))))
            accepted
        }

    private suspend fun advance(projectId: String, losesConnection: Boolean) = lock.withLock {
        val run = run(projectId)
        val next = run.coming.firstOrNull() ?: return@withLock
        val moved = run.add(next).copy(coming = run.coming.drop(1), losesConnection = losesConnection)
        save(state().let { it.copy(projects = it.projects + (projectId to moved)) })
    }

    private fun Run.info(id: String) = ProjectInfo(
        id = id,
        name = if (signedVersion > 0) APP_NAME else title,
        step = events.last().step,
        running = coming.isNotEmpty(),
        openEventId = open?.id,
        lastEventId = events.size,
        appId = APP_ID.takeIf { signedVersion > 0 },
        version = signedVersion.takeIf { it > 0 },
        draft = drafts.lastOrNull()?.version,
    )

    companion object {
        /** The practice package in `studio/practice/` has this ID and name. */
        const val APP_ID = "dev.miniapp.practice-year"
        const val APP_NAME = "Practice year"
        const val MAX_VERSIONS = 5

        private const val COLUMNS = "columns"
        private const val LIST = "list"
        private const val DRAFT_COLUMNS = "draft-columns"
        private const val DRAFT_MONTHS = "draft-months"
        private const val DRAFT_LIST = "draft-list"

        private const val DAY = "day"
        private const val CLOSEST = "closest"
        private const val STOP = "stop"
        private val IDEAS = listOf("columns", "months", "list")

        /** What each drawing changed. The first one is the picked idea as it is. */
        private val CHANGES = listOf(
            "Your year in color. Tap today to open it.",
            "Today has a frame now.",
            "The squares have more room.",
            "The colors are lighter.",
        )
        private val NEXT = listOf("Make today stand out", "Leave more room", "Use lighter colors")

        private fun drawing(idea: String, change: Int) = "$idea-$change"

        private fun pictureId(name: String) = "f_" + sha256(name.encodeToByteArray()).take(32)

        private val pictures: Map<String, () -> ByteArray> = mapOf(
            COLUMNS to { ScriptPictures.columns(draft = false) },
            LIST to { ScriptPictures.list(draft = false) },
            DRAFT_COLUMNS to { ScriptPictures.columns(draft = true) },
            DRAFT_MONTHS to { ScriptPictures.months(draft = true) },
            DRAFT_LIST to { ScriptPictures.list(draft = true) },
            DAY to { ScriptPictures.day() },
        ).plus(
            CHANGES.indices.flatMap { change ->
                listOf<Pair<String, () -> ByteArray>>(
                    drawing("columns", change) to { ScriptPictures.columns(draft = false, change) },
                    drawing("months", change) to { ScriptPictures.months(draft = false, change) },
                    drawing("list", change) to { ScriptPictures.list(draft = false, change) },
                )
            },
        ).mapKeys { pictureId(it.key) }

        private fun fileId(bytes: ByteArray) = "f_" + sha256(bytes).take(32)

        private fun sha256(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun refused(code: RefusedCode) = BuilderProblem.Refused(code)
    }
}

private fun BuilderEvent.numbered(id: Int): BuilderEvent = when (this) {
    is BuilderEvent.Said -> copy(id = id)
    is BuilderEvent.Ask -> copy(id = id)
    is BuilderEvent.Similar -> copy(id = id)
    is BuilderEvent.Draft -> copy(id = id)
    is BuilderEvent.Notes -> copy(id = id)
    is BuilderEvent.Proposal -> copy(id = id)
    is BuilderEvent.Plan -> copy(id = id)
    is BuilderEvent.Layouts -> copy(id = id)
    is BuilderEvent.Progress -> copy(id = id)
    is Preview -> copy(id = id)
    is BuilderEvent.Question -> copy(id = id)
    is BuilderEvent.Answered -> copy(id = id)
    is BuilderEvent.Ready -> copy(id = id)
    is BuilderEvent.Stopped -> copy(id = id)
    is BuilderEvent.Unknown -> copy(id = id)
}
