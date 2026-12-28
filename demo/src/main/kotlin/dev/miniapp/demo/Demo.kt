package dev.miniapp.demo

import dev.miniapp.screens.Glyph
import dev.miniapp.screens.Form
import dev.miniapp.screens.Stand
import dev.miniapp.screens.Design
import dev.miniapp.screens.NIGHT
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.miniapp.screens.AssistantState
import dev.miniapp.screens.CareState
import dev.miniapp.screens.ChatLine
import dev.miniapp.screens.ChatState
import dev.miniapp.screens.HistoryEntry
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.MadeApp
import dev.miniapp.screens.Measure
import dev.miniapp.screens.Need
import dev.miniapp.screens.Notice
import dev.miniapp.screens.Place
import dev.miniapp.screens.Reach
import dev.miniapp.screens.Request
import dev.miniapp.screens.StoreApp
import dev.miniapp.screens.TileStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object Discover : Screen
    data object Make : Screen
    data object You : Screen
    data class Page(val app: String) : Screen
    data class Remix(val app: String) : Screen
    data object Combine : Screen
    data class Work(val project: String) : Screen
    data class Access(val app: String) : Screen
    data class Open(val app: String) : Screen
    data class Care(val app: String) : Screen
    data class Fix(val app: String) : Screen
    data class Share(val app: String) : Screen
    data object MakerPage : Screen
    data object History : Screen
    /** The gallery that a new person sees first. The three after it belong to the first launch too. */
    data object First : Screen
    data class Try(val app: String) : Screen
    data class Use(val app: String) : Screen
    data class Ask(val app: String) : Screen
}

val MOODS = listOf("Great", "Good", "Okay", "Low", "Rough")
private const val SPOKEN = "Today was good. We walked by the river."

/** Days drift in runs, so the sample year looks lived in. It ends on the sample day, 22 December 2026. */
val YEAR: List<Int> = buildList {
    var seed = 7L
    fun next(): Double { seed = seed * 16807 % 2147483647; return seed / 2147483647.0 }
    var mood = 1
    repeat(355) {
        if (next() > 0.62) mood = listOf(0, 1, 1, 1, 2, 2, 3, 4)[(next() * 8).toInt()]
        add(mood)
    }
}

/** What can be pointed at in a drawing. */
enum class Part { THINGS, GROUND }

/**
 * An app being made. A version is never lost: going on from an old one adds a new one at the end.
 *
 * @param step what was answered so far. From 2 on, the person can change anything.
 * @param target the app to replace when it is done, if there is one.
 */
data class Project(
    val id: String, val name: String, val versions: List<Design>, val at: Int = 0, val lines: List<ChatLine> = emptyList(), val step: Int = 0, val thinking: Boolean = false,
    val answers: List<Pair<String, Design>> = emptyList(), val ideas: List<String> = emptyList(), val part: Triple<Part, Float, Float>? = null, val kept: Set<Part> = emptySet(),
    val done: Int? = null, val stuck: Boolean = false, val ready: Boolean = false, val target: String? = null,
) { val design get() = versions[at] }

data class RemixChoice(val from: String, val design: Design)
data class Mix(val first: String, val second: String, val turned: Boolean = false)

/** Every sample in one place, so a change made anywhere shows everywhere. */
class Demo(private val scope: CoroutineScope, private val tick: () -> Unit = {}, private val feel: () -> Unit = {}) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen get() = stack.last()

    var home by mutableStateOf(HomeState(emptyList()))
    /** Null once the first launch is over. */
    var first by mutableStateOf<FirstLaunch?>(null)
    /** The mood of the sample day, or null while it is not set. */
    var today by mutableStateOf<Int?>(null)
    /** What the last change replaced. */
    private var before: Int? = null
    /** What still needs the person in each app. */
    val marks = mutableStateMapOf<String, List<Int>>()
    /** Apps made on this phone, by their ID. */
    val designs = mutableStateMapOf<String, Design>()
    private val names = mutableStateMapOf<String, String>()
    var made by mutableStateOf(emptyList<MadeApp>())
    val versions = mutableStateMapOf<String, List<Triple<Int, String, String>>>()
    private val earlier = mutableStateMapOf<Pair<String, Int>, Design>()
    var needs by mutableStateOf(emptyList<Need>())
    var myName by mutableStateOf("")
    var countUse by mutableStateOf(true)
    var shared by mutableStateOf(false)

    var idea by mutableStateOf(ChatState())
    var theme by mutableStateOf<String?>(null)
    val projects = mutableStateMapOf<String, Project>()
    var remix by mutableStateOf<RemixChoice?>(null)
    var mix by mutableStateOf(Mix(LIFE, "sound"))
    private var count = 0

    var query by mutableStateOf("")
    var filter by mutableStateOf(0)
    var requests by mutableStateOf(emptyList<Request>())

    val canRead = mutableStateMapOf<String, Boolean>()
    val canChange = mutableStateMapOf<String, Boolean>()
    var assistant by mutableStateOf<AssistantState?>(null)
    var notice by mutableStateOf<Notice?>(null)
    val history = mutableStateListOf<HistoryEntry>()

    // Only for choosing what to look at.
    var controls by mutableStateOf(false)
    var problemNext by mutableStateOf(false)
    var dark by mutableStateOf<Boolean?>(null)
    var textSize by mutableStateOf<Float?>(null)

    private val steps = mutableListOf<List<HomeTile>>()
    private var talking: Job? = null
    private val work = mutableMapOf<String, Job>()
    private val sent = mutableMapOf<String, Sent>()
    private var checking: Job? = null
    private var showing: Job? = null

    init { fill() }

    private fun clear() {
        listOf(talking, checking, showing).forEach { it?.cancel() }
        work.values.forEach { it.cancel() }; work.clear(); sent.clear()
        stack.clear(); stack.add(Screen.Home); first = null
        today = null; marks.clear(); designs.clear(); names.clear(); made = emptyList(); versions.clear(); earlier.clear(); needs = emptyList(); myName = ""
        idea = ChatState(); theme = null; projects.clear(); remix = null; mix = Mix(LIFE, "sound"); shared = false; query = ""; filter = 0
        canRead.clear(); canChange.clear(); assistant = null; notice = null; history.clear(); steps.clear()
        requests = listOf(
            Request(1, "A chore wheel that four roommates share", "Ben", 23), Request(2, "Something that tells me which night is best for stars", "Cleo", 11),
            Request(3, "A list of outfits for a week away", "Ana", 8),
        )
    }

    /** A person who has made and shared a few apps. */
    fun fill() {
        clear()
        myName = ME
        names["water"] = "Water Today"; designs["water"] = Design(Glyph.DROP)
        names["moon"] = "Moon Tonight"; designs["moon"] = Design(Glyph.MOON)
        designs["pets"] = Design(Glyph.PET, scale = 0.62f)
        made = listOf(MadeApp("pets", "Hungry Pets", Reach.DISCOVER, 396, 6), MadeApp("water", "Water Today", Reach.LINK, 16, 3), MadeApp("moon", "Moon Tonight", Reach.ONLY_YOU, 0, 1))
        versions["pets"] = listOf(Triple(6, "Pets you fed fade out", "2 days ago"), Triple(5, "Room for six pets", "Last week"), Triple(4, "Shared in the Playground", "3 weeks ago"))
        versions["water"] = listOf(Triple(3, "Six glasses, not eight", "Yesterday"), Triple(2, "A new color", "Yesterday"))
        versions["moon"] = listOf(Triple(1, "First version", "Today"))
        earlier["pets" to 5] = Design(Glyph.PET, scale = 0.62f, paint = 1, ground = 1); earlier["pets" to 4] = Design(Glyph.PET, Form.ONE)
        earlier["water" to 2] = Design(Glyph.DROP, paint = 2, ground = 2)
        needs = listOf(
            Need("fix", "Hungry Pets", "3 people had trouble", "The pets are hard to tap.", "See a fix"),
            Need("ask", "Hungry Pets", "5 people asked for the same thing", "Hungry pets at the top.", "Try it"),
        )
        val ids = listOf(LIFE, "pets", "sound", "quest", "water", "days", "moon")
        for (id in ids) { canRead[id] = true; canChange[id] = true; designOf(id)?.let { marks[id] = listOf(1, 2) } }
        projects["draft"] = Project(
            "draft", "Laundry Day", listOf(Design(Glyph.SHIRT, Form.WAVE, inked = false)), step = 1,
            lines = listOf(ChatLine("Tell me what's clean before a trip.", true), ChatLine("A row of clothes, like a washing line. How should the clean ones stand out?", false)),
        ).let { it.copy(answers = standAnswers(it.design)) }
        home = HomeState(ids.map { tile(it, wide = it == LIFE) })
    }

    /** A person who has just arrived. */
    fun empty() { clear(); home = HomeState(emptyList(), invite = true); first = FirstLaunch(this, scope); stack.add(Screen.First) }

    fun everyState() {
        fill()
        home = home.copy(tiles = home.tiles.orEmpty().zip(
            listOf(TileStatus.CHANGED, TileStatus.STARTING, TileStatus.UPDATING, TileStatus.STOPPED, TileStatus.READY, TileStatus.READY, TileStatus.READY),
        ) { tile, status -> tile.copy(status = status) })
    }

    fun go(next: Screen) { if (screen != next) stack.add(next) }
    fun back() {
        if (screen == Screen.First) first?.let { return it.back() }
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (screen == Screen.Home) first?.finish()
    }
    /** Opens a screen with only the homepage behind it. */
    fun startAt(next: Screen) { goHome(); go(next) }
    fun goHome() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }

    /** Counts taps on the place that is already open. Each one starts it again from the top. */
    var again by mutableStateOf(0)

    /** The four places never pile up. Going back from any of them leads home. */
    fun goTo(place: Place) {
        val next = when (place) { Place.HOME -> null; Place.DISCOVER -> Screen.Discover; Place.MAKE -> Screen.Make; Place.YOU -> Screen.You }
        if (screen == (next ?: Screen.Home)) { again++; query = "" }
        while (stack.size > (if (next != null && stack.getOrNull(1) == next) 2 else 1)) stack.removeAt(stack.lastIndex)
        if (next != null) go(next)
    }
    val place get() = when (screen) {
        Screen.Home -> Place.HOME.takeIf { !home.arranging }
        Screen.Discover -> Place.DISCOVER
        Screen.Make -> Place.MAKE
        Screen.You -> Place.YOU
        else -> null
    }

    fun designOf(id: String): Design? = designs[id] ?: SHARED.firstOrNull { it.id == id && !it.ownPicture }?.design ?: projects[id]?.design
    fun nameOf(id: String) = names[id] ?: SHARED.firstOrNull { it.id == id }?.name ?: projects.getValue(id).name
    private fun has(id: String) = home.tiles.orEmpty().any { it.id == id }

    // Finding apps

    fun store(id: String): StoreApp {
        val app = SHARED.firstOrNull { it.id == id }
        val mine = made.firstOrNull { it.id == id }
        return if (app != null) StoreApp(id, app.name, app.tagline, app.maker, app.about, app.asks, app.keeps, app.downloads, app.remixes, app.from?.let(::store), has(id), mine != null)
        else designOf(id)!!.glyph.let { StoreApp(id, nameOf(id), "Made by you", ME, "Every ${it.one} you keep, ${designOf(id)!!.form.how}.", listOf("What's left today?"), "Your ${it.many}.", 0, 0, null, has(id), true) }
    }
    /** What others can see: everything that was shared, and the person's own apps that passed the check. */
    private fun visible() = made.filter { it.reach == Reach.DISCOVER && SHARED.none { app -> app.id == it.id } }.map { it.id } +
        SHARED.filter { it.maker != ME || made.any { app -> app.id == it.id && app.reach == Reach.DISCOVER } }.map { it.id }
    fun found(): List<StoreApp> {
        val all = visible().map(::store)
        val words = query.lowercase().split(Regex("[^a-z]+")).filter { it.length > 2 && it !in COMMON }
        if (query.isNotBlank()) return all.filter { app -> words.any { word -> listOf(app.name, app.tagline, app.about, app.maker, app.keeps, app.asks.joinToString()).any { it.lowercase().contains(word.removeSuffix("s")) } } }
        val tag = listOf(null, "daily", "friends", "quiet")[filter] ?: return all.filter { it.id != HERO }
        return all.filter { app -> SHARED.firstOrNull { it.id == app.id }?.tags?.contains(tag) == true }
    }
    fun remixesOf(id: String) = visible().filter { child -> SHARED.any { it.id == child && it.from == id } }.map(::store)
    fun get(id: String) {
        designOf(id)?.let { marks[id] = listOf(1, 2) }
        home = home.copy(tiles = home.tiles.orEmpty() + tile(id).copy(line = "New"), show = id)
        feel()
        show(Notice(nameOf(id), "Now on your homepage", canUndo = false), 3_000)
    }
    fun want(id: Int) { requests = requests.map { if (it.id == id) it.copy(wanted = it.wanted + 1, byYou = true) else it } }
    fun ask(text: String) { requests = listOf(Request(requests.size + 10, text.trim(), ME, 0, byYou = true)) + requests }

    private fun tile(id: String, wide: Boolean = false) = HomeTile(id, nameOf(id), lineOf(id), wide)
    fun lineOf(id: String) = when (id) {
        LIFE -> today?.let { "Today, ${MOODS[it].lowercase()}" } ?: "How was today?"
        "days" -> "Lisbon, 3 January"
        "closet" -> "Coat weather"
        "sound" -> "Rain on the stairs"
        "quest" -> "Ends at 20:00"
        else -> marks[id].orEmpty().let { open -> if (open.isEmpty()) "All done" else designOf(id)!!.glyph.let { if (it == Glyph.MOON) "Clear tonight" else "${open.size} ${it.left}" } }
    }

    /** What needs the person now, from the two apps that come first. */
    fun lead(): String {
        val open = home.tiles.orEmpty().filter { it.status != TileStatus.DRAFT }.mapNotNull { tile -> marks[tile.id]?.size?.takeIf { it > 0 }?.let { designOf(tile.id)?.glyph?.waiting(it) } }
        return if (open.isEmpty()) "All done for now" else open.take(2).joinToString(", and ") + "."
    }

    private fun update(id: String, change: (HomeTile) -> HomeTile) {
        home = home.copy(tiles = home.tiles.orEmpty().map { if (it.id == id) change(it) else it })
    }

    // Arranging

    fun arrange(id: String?) { steps.clear(); home = home.copy(arranging = true, selected = id, canUndoStep = false) }
    fun select(id: String) { home = home.copy(selected = id) }
    fun doneArranging() { home = home.copy(arranging = false, selected = null) }
    private fun step(change: (List<HomeTile>) -> List<HomeTile>) {
        val tiles = home.tiles.orEmpty()
        steps.add(tiles)
        home = home.copy(tiles = change(tiles), canUndoStep = home.arranging)
    }
    fun move(id: String, by: Int) = step { tiles ->
        val from = tiles.indexOfFirst { it.id == id }
        tiles.toMutableList().apply { add((from + by).coerceIn(0, tiles.lastIndex), removeAt(from)) }
    }
    fun resize(id: String, wide: Boolean) = step { tiles -> tiles.map { if (it.id == id) it.copy(wide = wide) else it } }
    fun undoStep() {
        val before = steps.removeLastOrNull() ?: return
        home = home.copy(tiles = before, canUndoStep = steps.isNotEmpty())
    }

    // Making an app

    fun make(withTheme: String? = null) { theme = withTheme; goTo(Place.MAKE) }

    /** Types a sample sentence, word by word, into the box that is on the screen. */
    fun dictate() {
        talking?.cancel()
        val project = (screen as? Screen.Work)?.project?.let(projects::get)
        val words = (if (project == null) SAY_IDEA else if (project.design.does.isEmpty()) "Remind me in the evening." else "Make them bigger.").split(' ')
        talking = scope.launch { for (i in 0..words.size) { idea = idea.copy(dictated = words.take(i).joinToString(" ")); delay(170) } }
    }
    fun type(text: String) { idea = idea.copy(typed = text) }
    fun photo(photo: Bitmap?) { idea = idea.copy(photo = photo?.asImageBitmap()) }
    fun stopDictating() {
        talking?.cancel()
        idea = idea.copy(typed = listOf(idea.typed, idea.dictated.orEmpty()).filter { it.isNotBlank() }.joinToString(" "), dictated = null)
    }
    fun send() {
        if (idea.dictated != null) stopDictating()
        val said = idea
        val text = said.typed.trim()
        val open = (screen as? Screen.Work)?.project
        // Words typed while an answer is on its way wait in the box.
        if (text.isEmpty() && said.photo == null || projects[open]?.thinking == true) return
        idea = ChatState()
        if (open == null) start(text, said.photo) else say(open, text, said.photo)
    }

    /** What to return to if the person stops the answer. */
    private class Sent(val before: Project?, val text: String, val photo: ImageBitmap?)

    /** Takes the last message back. Its words return to the box, so they can be changed. */
    fun stop(id: String) {
        val last = sent[id] ?: return
        if (projects[id]?.thinking != true) return
        work[id]?.cancel()
        idea = idea.copy(typed = idea.typed.ifEmpty { last.text }, photo = idea.photo ?: last.photo)
        if (last.before != null) projects[id] = last.before else { back(); first?.stopped(); scope.launch { delay(600); projects.remove(id) } }
    }

    private fun edit(id: String, change: (Project) -> Project) { projects[id]?.let { projects[id] = change(it) } }
    /** How long an answer takes. A test can make it longer to have time to stop it. */
    var answerMillis = 1_100L
    private fun later(id: String, millis: Long = answerMillis, then: (Project) -> Project) {
        edit(id) { it.copy(thinking = true, answers = emptyList(), ideas = emptyList()) }
        work[id]?.cancel()
        work[id] = scope.launch { delay(millis); edit(id) { then(it).copy(thinking = false) } }
    }
    private fun Project.mine(text: String) = copy(lines = lines + ChatLine(text, true))
    private fun Project.theirs(text: String, does: String? = null) = copy(lines = lines + ChatLine(text, false, does = does))
    /** Up to three things to try next. They depend on what is there now. */
    private fun Project.ready(): Project {
        val now = design
        val ideas = listOfNotNull(
            "Put it back".takeIf { step == 2 && at > 0 && lines.size > 2 }, "Remind me in the evening".takeIf { now.does.isEmpty() },
            "Make them bigger".takeIf { now.scale < 1.1f && Part.THINGS !in kept }, "Make it calmer".takeIf { now.paint != 4 || now.ownPaint != null }, "Surprise me",
        )
        return copy(step = 2, answers = emptyList(), ideas = ideas.take(3))
    }
    private fun Project.next(design: Design) = if (design == this.design) this else copy(versions = versions + design, at = versions.size)

    /** Two apps on the homepage never share a name. */
    private fun own(name: String): String {
        val taken = home.tiles.orEmpty().map { it.name } + projects.values.map { it.name }
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { it !in taken }
    }
    private fun fresh() = "made${++count}"

    /** Draws a first version while the first question is on its way. */
    fun start(text: String, photo: ImageBitmap? = null, name: String? = null, about: Glyph? = null): String {
        val glyph = about ?: glyphFor(text)
        val first = colored(Design(glyph ?: Glyph.DAY, inked = false, scale = if (glyph == null) 0f else 1f), photo)
        val id = fresh()
        projects[id] = Project(id, if (glyph == null) "New app" else own(name ?: glyph.app), listOf(first), lines = listOf(ChatLine(text, true, photo = photo)))
        theme = null
        go(Screen.Work(id))
        sent[id] = Sent(null, text, photo)
        val colors = if (first.ownPaint != null) "I took the colors from your photo. " else ""
        later(id, 1600) {
            if (glyph != null) it.askForm(colors + "I'm starting with your ${glyph.many}, ${glyph.form.how}. Which way do you like?")
            else it.copy(step = -1, answers = listOf(Glyph.DAY, Glyph.DOOR, Glyph.PERSON, Glyph.PLANT, Glyph.SHIRT).map { g -> KINDS.getValue(g) to first.copy(glyph = g, form = g.form, scale = 1f) })
                .theirs(colors + "What will you keep in it? Pick the closest one, and we'll make it yours.")
        }
        return id
    }
    private fun Project.askForm(question: String): Project {
        val own = design.glyph.form
        val forms = listOf(own) + listOf(Form.SHELF, Form.WHEEL, Form.GRID, Form.WAVE, Form.ONE).filter { it != own }.take(2)
        return theirs(question).copy(step = 0, answers = forms.map { LOOKS.getValue(it) to design.copy(form = it) })
    }

    private fun colored(design: Design, photo: ImageBitmap?, things: Boolean = true, ground: Boolean = true): Design {
        val paint = photo?.let { paintFrom(it.asAndroidBitmap()) } ?: return design
        return design.copy(ownPaint = if (things) paint else design.ownPaint, ownGround = if (ground) paint else design.ownGround)
    }

    private fun standAnswers(design: Design) = Stand.entries.map { it.title to design.copy(stand = it, inked = true) }

    /** The person picked one of the pictures. */
    fun answer(id: String, i: Int) {
        val project = projects[id] ?: return
        val (name, design) = project.answers.getOrNull(i) ?: return
        if (project.thinking) return
        tick()
        answer(id, design, ChatLine(name, true, picked = i))
    }

    private fun answer(id: String, design: Design, line: ChatLine) {
        val project = projects[id] ?: return
        sent[id] = Sent(project, if (line.picked == null) line.text else "", null)
        // An empty sheet is not a version to go back to.
        edit(id) { p ->
            val next = if (p.step < 0) p.copy(versions = listOf(design), at = 0, name = own(design.glyph.app)) else p.next(design)
            next.copy(lines = next.lines + line.copy(shows = next.at))
        }
        if (project.stuck) { edit(id) { it.copy(stuck = false, answers = emptyList()) }; return check(id, 3) }
        later(id) {
            when (it.step) {
                -1 -> it.askForm("Your ${it.design.glyph.many}, then. Which way do you like?")
                0 -> it.theirs("Good. How should the ones that need you stand out?").copy(step = 1, answers = standAnswers(it.design))
                1 -> it.theirs("That works. Tap any part of the drawing to change it, or tell me what's missing.").ready()
                else -> it.theirs("Good, that's in. What else?").ready()
            }
        }
    }

    fun say(id: String, text: String, photo: ImageBitmap? = null) {
        val project = projects[id] ?: return
        if (project.thinking) return
        val part = project.part?.first
        val line = ChatLine(text, true, about = part?.let { if (it == Part.THINGS) project.design.glyph.many.replaceFirstChar(Char::uppercase) else "Background" }, photo = photo)
        if (text == "Put it back" && project.at > 0) {
            edit(id) { it.copy(lines = it.lines + line, at = it.at - 1, part = null).theirs("It's back to how it was. The other version is still up there.").ready() }
            return tick()
        }
        val wish = if (text.isEmpty()) null else wish(project, text)
        if (project.answers.isNotEmpty() && photo == null) {
            // Their own words answer the question too.
            val kind = if (project.step < 0) glyphFor(text) else null
            val picked = kind?.let { project.answers.first().second.copy(glyph = it, form = it.form) } ?: named(project, text)
            if (picked != null || wish != null) return answer(id, picked ?: wish!!.second, line)
        }
        sent[id] = Sent(project, text, photo)
        edit(id) { it.copy(lines = it.lines + line, part = null) }
        later(id) {
            val colored = colored(wish?.second ?: it.design, photo, Part.THINGS !in it.kept, Part.GROUND !in it.kept)
            when {
                photo != null -> {
                    val next = it.next(colored).theirs(if (colored == it.design) "I can't find a strong color in this photo, so I left the colors alone." else "I took the colors from your photo.")
                    if (project.step >= 2) next.ready()
                    else next.copy(answers = project.answers.map { (name, d) -> name to d.copy(ownPaint = colored.ownPaint, ownGround = colored.ownGround) })
                }
                wish != null -> it.next(wish.second).theirs(wish.first, (wish.second.does - it.design.does.toSet()).firstOrNull()).ready()
                project.step < 2 -> it.theirs("I'm not sure which one you mean. Tap the closest one, and we can change it after.").copy(answers = project.answers)
                else -> it.theirs("I'm not sure how to show that. Is it one of these? You can also say it another way.").copy(answers = guesses(it))
            }
        }
    }

    /** "The second one", or the name under a picture. */
    private fun named(project: Project, text: String): Design? {
        val said = text.lowercase()
        val place = listOf("first one", "second", "third").indexOfFirst { it in said }.takeIf { it >= 0 }
        return (project.answers.getOrNull(place ?: -1) ?: project.answers.firstOrNull { it.first.lowercase().removePrefix("a ").removePrefix("on a ") in said })?.second
    }

    /** Three different directions, each a real change to what is there. */
    private fun guesses(project: Project): List<Pair<String, Design>> {
        val now = project.design
        val form = listOf(Form.ONE, Form.WHEEL, Form.SHELF).first { it != now.form }
        val things = listOf(LOOKS.getValue(form) to now.copy(form = form), if (now.stand == Stand.FIRST) "By color" to now.copy(stand = Stand.COLOR) else "They come first" to now.copy(stand = Stand.FIRST))
        val ground = "Another background" to now.grounded((now.ground + 1) % 5)
        return (if (Part.THINGS in project.kept) emptyList() else things) + (if (Part.GROUND in project.kept) emptyList() else listOf(ground))
    }

    /** Understands a handful of wishes. Parts that should stay as they are never change. */
    private fun wish(project: Project, text: String): Pair<String, Design>? {
        val said = text.lowercase()
        val words = said.split(Regex("[^a-z]+"))
        val now = project.design
        val things = Part.THINGS !in project.kept
        val ground = Part.GROUND !in project.kept
        val behind = project.part?.first == Part.GROUND || "background" in said
        val many = now.glyph.many
        fun has(vararg starts: String) = starts.any { start -> if (' ' in start) start in said else words.any { it.startsWith(start) } }
        fun does(fact: String, reply: String) = if (fact in now.does) "It already does that." to now else reply to now.copy(does = now.does + fact)
        val form = when { has("wheel", "spin") -> Form.WHEEL; has("year", "calendar", "grid") -> Form.GRID; has("shelf", "shelves") -> Form.SHELF; has("wave") -> Form.WAVE; has("clock", "circle") -> Form.RING; has("one at a time") -> Form.ONE; else -> null }
        val paint = when { has("green") -> 0; has("blue", "teal") -> 1; has("pink", "purple", "red", "berry") -> 2; has("orange", "yellow", "gold") -> 3; has("black", "gray", "grey") -> 4; else -> null }
        return when {
            has("remind", "notif", "alarm") -> if (has("morning")) does("Reminds you at 8:00", "I'll remind you every morning, but only if something needs you.") else does("Reminds you at 19:00", "I'll remind you every evening, but only if something needs you.")
            has("weather", "rain") -> does("Checks the weather first", "It looks at the weather before it tells you.")
            has("streak", "count", "how many") -> does("Counts the days in a row", "It counts how many days in a row you kept up.")
            has("surprise") -> "How about this? If you liked it better before, slide back." to now.let { if (things) it.copy(form = Form.entries[(it.form.ordinal + 2) % Form.entries.size]).painted(it.paint + 1) else it }
                .let { if (ground) it.grounded((it.ground + 2) % 5) else it }
            has("calm", "quiet") -> "Calmer now, with fewer colors." to now.let { if (things) it.painted(4) else it }.let { if (ground) it.grounded(4) else it }
            behind && !ground || !behind && !things && (form != null || paint != null || has("big", "small", "color", "first", "top")) -> "You asked me to keep that as it is, so I left it alone." to now
            has("dark", "night") -> if (ground) "It's night in there now." to now.grounded(NIGHT) else "You asked me to keep the background as it is, so I left it alone." to now
            behind && paint != null -> "The background is different now." to now.grounded(paint)
            behind && has("color", "change", "other") -> "The background is different now." to now.grounded((now.ground + 1) % 5)
            paint != null -> "The $many have that color now." to now.painted(paint)
            has("first", "top") -> "The ones that need you come first now." to now.copy(stand = Stand.FIRST)
            has("big", "larger") -> if (now.scale >= 1.4f) "The $many can't get bigger without touching each other." to now else "The $many are bigger now." to now.copy(scale = (now.scale + 0.2f).coerceAtMost(1.4f))
            has("small") -> if (now.scale <= 0.6f) "The $many would be hard to tap if they were any smaller." to now else "The $many are smaller now." to now.copy(scale = (now.scale - 0.2f).coerceAtLeast(0.6f))
            has("color") -> "Here's another color." to now.painted(now.paint + 1)
            form != null -> "Here they are, ${form.how}." to now.copy(form = form)
            else -> null
        }
    }

    fun showVersion(id: String, i: Int) { if (projects[id]?.at != i) { edit(id) { it.copy(at = i, part = null) }; tick() } }

    fun point(id: String, thing: Int?, x: Float, y: Float) {
        val project = projects[id] ?: return
        if (project.step < 2 || project.done != null || project.thinking) return
        tick()
        edit(id) { it.copy(part = Triple(if (thing != null) Part.THINGS else Part.GROUND, x, y)) }
    }
    fun leavePart(id: String) = edit(id) { it.copy(part = null) }
    fun keepPart(id: String) = edit(id) { p -> p.part?.first?.let { p.copy(kept = if (it in p.kept) p.kept - it else p.kept + it) } ?: p }
    /** A change to one part happens at once, with no talk about it. */
    fun changePart(id: String, idea: String) = edit(id) { p ->
        val now = p.design
        p.next(
            when (idea) {
                "Bigger" -> now.copy(scale = (now.scale + 0.2f).coerceAtMost(1.4f))
                "Smaller" -> now.copy(scale = (now.scale - 0.2f).coerceAtLeast(0.6f))
                "Another color" -> if (p.part?.first == Part.GROUND) now.grounded((now.ground + 1) % 5) else now.painted(now.paint + 1)
                "Night" -> now.grounded(NIGHT)
                else -> now.copy(form = Form.entries[(now.form.ordinal + 1) % Form.entries.size])
            },
        )
    }

    fun finish(id: String) {
        val project = projects[id] ?: return
        edit(id) { it.copy(part = null, answers = emptyList(), ideas = emptyList()).next(it.design.copy(inked = true)) }
        if (project.target == null) home = home.copy(tiles = home.tiles.orEmpty().filter { it.id != id } + HomeTile(id, project.name, "Starting…", false, TileStatus.DRAFT), show = id)
        check(id, 0)
    }

    private fun check(id: String, from: Int) {
        checking?.cancel()
        checking = scope.launch {
            for (i in from until CHECKS.size) {
                edit(id) { it.copy(done = i) }
                update(id) { it.copy(line = "Making it, ${i + 1} of ${CHECKS.size}") }
                delay(1000)
                if (problemNext && i == 2) {
                    problemNext = false
                    update(id) { it.copy(line = "Needs your answer") }
                    edit(id) {
                        it.theirs("On a smaller phone, the ${it.design.glyph.many} are hard to tap. Which is better?")
                            .copy(done = null, stuck = true, answers = listOf("Bigger" to it.design.copy(scale = 1.25f), "One at a time" to it.design.copy(form = Form.ONE)))
                    }
                    return@launch
                }
            }
            done(id)
        }
    }

    private fun done(id: String) {
        val project = projects[id] ?: return
        val app = project.target ?: id
        designs[app] = project.design
        names[app] = project.name
        if (project.target == null) {
            marks[app] = listOf(1, 2)
            made = made + MadeApp(app, project.name, Reach.ONLY_YOU, 0, 1)
            versions[app] = listOf(Triple(1, "First version", "Just now"))
            update(app) { HomeTile(app, project.name, "New") }
            if (made.size > 1) home = home.copy(invite = false)
        } else newVersion(app, "Changed by you")
        feel()
        if (screen == Screen.Work(id)) edit(id) { it.copy(ready = true, done = null) } else {
            projects.remove(id)
            show(Notice("${project.name} is ready", "Now on your homepage", canUndo = false), 5_000)
        }
    }

    /** Leaves for the homepage, where the drawing becomes a tile. */
    fun putHome(id: String) {
        val app = projects[id]?.target ?: id
        goHome()
        home = home.copy(show = app)
        forget(id)
    }
    /** A project that is done goes away once its screen has left. */
    fun forget(id: String) { scope.launch { delay(600); projects.remove(id) } }
    fun leave(id: String) {
        val project = projects[id]
        // There is nothing to go back to once the first app is being built.
        first?.let { if (project?.target == null && (project?.ready == true || project?.done != null)) return it.finish() }
        back()
        if (project?.ready == true) forget(id)
    }

    private fun newVersion(id: String, what: String) {
        val number = (made.firstOrNull { it.id == id }?.version ?: 0) + 1
        made = made.map { if (it.id == id) it.copy(version = number) else it }
        versions[id] = listOf(Triple(number, what, "Just now")) + versions[id].orEmpty()
    }

    // Remixing

    fun remix(id: String) { remix = RemixChoice(id, startOf(id)); go(Screen.Remix(id)) }
    private fun startOf(id: String) = designOf(id) ?: SHARED.first { it.id == id }.design
    fun remixed(change: (Design) -> Design) { remix = remix?.let { it.copy(design = change(it.design)) } }
    fun abouts(): List<Glyph> { val own = startOf(remix!!.from).glyph; return listOf(own) + listOf(Glyph.PLANT, Glyph.PET, Glyph.PERSON, Glyph.CUP, Glyph.BAR).filter { it != own }.take(4) }
    fun looks(): List<Form> { val own = startOf(remix!!.from).form; return listOf(own) + Form.entries.filter { it != own } }
    fun remixName(): String { val r = remix!!; val own = startOf(r.from); return if (r.design.glyph == own.glyph) own("${nameOf(r.from)} remix") else own(titleOf(r.design)) }
    fun keepRemix(talk: Boolean) {
        val r = remix ?: return
        val id = fresh()
        val name = remixName()
        projects[id] = Project(id, name, listOf(startOf(r.from), r.design).distinct().let { it }, at = if (startOf(r.from) == r.design) 0 else 1, step = 2)
            .theirs("Your own copy of ${nameOf(r.from)}. What else should change?").ready()
        back(); go(Screen.Work(id))
        if (!talk) finish(id)
    }

    /** Makes the things of one app take the shape of the other. */
    fun mixed(): Design {
        val (shape, things) = if (mix.turned) mix.second to mix.first else mix.first to mix.second
        val a = startOf(shape); val b = startOf(things)
        return Design(b.glyph, a.form, a.stand, b.paint, a.ground)
    }
    fun combine(first: String? = null) {
        if (first != null) mix = Mix(first, if (first == "sound") LIFE else "sound")
        go(Screen.Combine)
    }
    /** The other way around first, then the next app. */
    fun anotherMix() {
        val next = COMBINABLE.filter { it != mix.first }.let { it[(it.indexOf(mix.second) + 1) % it.size] }
        mix = if (mix.turned) Mix(mix.first, next) else mix.copy(turned = true)
    }
    fun keepMix() {
        val id = fresh()
        val design = mixed()
        projects[id] = Project(id, own(titleOf(design)), listOf(design.copy(inked = false)))
        back(); go(Screen.Work(id))
        sent[id] = Sent(null, "", null)
        later(id) { it.theirs("${nameOf(mix.first)} and ${nameOf(mix.second)}, in one app. How should the ones that need you stand out?").copy(step = 1, answers = standAnswers(it.design)) }
    }
    fun titleOf(design: Design) = if (design.form == design.glyph.form) design.glyph.app else "A ${design.form.noun} of ${design.glyph.many.replaceFirstChar { it.uppercase() }}"

    // Looking after apps

    fun measures(): List<Measure> {
        if (made.none { it.usedThisWeek > 0 }) return listOf(Measure("downloads", 0, List(7) { 0 }, "Share an app to see this grow"))
        return listOf(
            Measure("people this week", 412, listOf(88, 131, 104, 172, 159, 251, 223), "Who used your apps each day"), Measure("downloads", 1240, listOf(9, 14, 11, 22, 18, 31, 27), "132 this week"),
            Measure("remixes", 38, listOf(0, 1, 0, 2, 1, 3, 2), "9 this week"),
        )
    }
    fun care(id: String): CareState {
        val app = made.first { it.id == id }
        val week = if (id == "pets") listOf(81, 124, 97, 163, 150, 240, 214) else listOf(3, 7, 5, 9, 6, 11, 9)
        return CareState(app, Measure("people this week", app.usedThisWeek, week, "Who used it each day").takeIf { app.usedThisWeek > 0 }, needs.filter { it.app == app.name }, versions[id].orEmpty())
    }
    fun need(id: String) {
        if (id == "fix") go(Screen.Fix("pets")) else {
            change("pets")
            val project = (screen as Screen.Work).project
            needs = needs.filter { it.id != "ask" }
            say(project, "Put the hungry pets first.")
        }
    }
    fun fixed(id: String) = designOf(id)!!.copy(scale = 1.05f)
    fun sendFix(id: String) {
        earlier[id to made.first { it.id == id }.version] = designs.getValue(id)
        designs[id] = fixed(id)
        newVersion(id, "Pets are easier to tap")
        needs = needs.filter { it.id != "fix" }
        back(); feel()
        show(Notice("The update is on its way", "396 people get it", canUndo = false), 4_000)
    }
    /** Opens an app that is in use to change it. Nothing reaches others until it is finished. */
    fun change(id: String, to: Design? = null) {
        val project = fresh()
        val now = startOf(id)
        projects[project] = Project(project, nameOf(id), listOfNotNull(now, to), at = if (to == null) 0 else 1, step = 2, target = id)
            .theirs("This is ${nameOf(id)} as it is now. What should change?").ready()
        go(Screen.Work(project))
    }
    fun goBackTo(id: String, version: Int) {
        earlier[id to made.first { it.id == id }.version] = startOf(id)
        designs[id] = earlier[id to version] ?: startOf(id)
        newVersion(id, "Back to version $version")
        feel()
    }
    fun share(id: String) { shared = false; go(Screen.Share(id)) }
    fun send(id: String, reach: Reach, name: String) {
        if (name.isNotBlank()) myName = name
        shared = true
        feel()
        reach(id, if (reach == Reach.LINK) Reach.LINK else Reach.CHECKING)
        if (reach == Reach.DISCOVER) scope.launch {
            delay(if (first != null) 3_500 else 6_000)
            if (made.any { it.id == id && it.reach == Reach.CHECKING }) { reach(id, Reach.DISCOVER); show(Notice("${nameOf(id)} is in the Playground", "Anyone can find it now", canUndo = false), 5_000) }
        }
    }
    fun reach(id: String, reach: Reach) { made = made.map { if (it.id == id) it.copy(reach = reach) else it } }

    // Using apps

    fun open(id: String) {
        val tile = home.tiles.orEmpty().firstOrNull { it.id == id }
        if (id != home.show) home = home.copy(show = null)
        if (tile?.status == TileStatus.DRAFT) go(Screen.Work(id)) else {
            update(id) { it.copy(status = TileStatus.READY, line = lineOf(id)) }
            go(Screen.Open(id))
        }
    }

    fun setMood(mood: Int, by: String = "By you") {
        before = today
        today = mood
        update(LIFE) { it.copy(line = lineOf(LIFE)) }
        note("Set today to ${MOODS[mood].lowercase()}", LIFE, by)
    }

    fun mark(id: String, i: Int) {
        marks[id] = marks[id].orEmpty().let { if (i in it) it - i else it + i }
        update(id) { it.copy(line = lineOf(id)) }
        tick()
    }

    private fun note(change: String, id: String, by: String) {
        for (i in history.indices) history[i] = history[i].copy(canUndo = false)
        history.add(0, HistoryEntry(history.size, change, nameOf(id), by, canUndo = true))
    }

    // The assistant

    fun talk() {
        if (assistant != null) return closeAssistant()
        controls = false
        assistant = AssistantState("", settled = false)
        talking?.cancel()
        talking = scope.launch {
            val words = SPOKEN.split(' ')
            delay(600)
            for (i in 1..words.size) { assistant = AssistantState(words.take(i).joinToString(" "), false); delay(140) }
            delay(400)
            val has = home.tiles.orEmpty().any { it.id == LIFE }
            assistant = when {
                !has -> AssistantState(SPOKEN, true, "You don't have an app for that yet", "Life in Pixels keeps a color for every day. You can find it in the Playground.")
                canChange[LIFE] != true -> AssistantState(SPOKEN, true, "I can't change Life in Pixels", "The assistant can't make changes there. You can turn that on and ask again.", needsAccess = true)
                else -> AssistantState(SPOKEN, true, "Today is good, with your note")
            }
            if (has && canChange[LIFE] == true) {
                setMood(1, "By the assistant")
                update(LIFE) { it.copy(status = TileStatus.CHANGED) }
                show(Notice("Set today to good", "Life in Pixels"), 10_000)
                feel()
                delay(2200)
                assistant = null
            }
        }
    }

    fun closeAssistant() { talking?.cancel(); assistant = null }

    private fun show(next: Notice, millis: Long) {
        // The first launch says these things itself.
        if (first != null) return
        showing?.cancel()
        notice = next
        showing = scope.launch {
            delay(millis)
            notice = null
            update(LIFE) { if (it.status == TileStatus.CHANGED) it.copy(status = TileStatus.READY) else it }
        }
    }

    fun undo() {
        val i = history.indexOfFirst { it.canUndo }
        if (i < 0) return
        history[i] = history[i].copy(undone = true, canUndo = false)
        today = before
        update(LIFE) { it.copy(status = TileStatus.READY, line = lineOf(LIFE)) }
        feel()
        if (notice != null) show(Notice(today?.let { "Today is ${MOODS[it].lowercase()} again" } ?: "Today is empty again", "Life in Pixels", canUndo = false), 4_000)
    }
}

/** What each layout is called when the person picks one. */
private val LOOKS = mapOf(
    Form.SHELF to "On a shelf", Form.GRID to "A whole year", Form.WHEEL to "A wheel", Form.RING to "Around a clock", Form.WAVE to "In a wave", Form.ARC to "Across the sky", Form.ONE to "One at a time",
)
fun lookOf(form: Form) = LOOKS.getValue(form)
/** What an idea could be about, when its words don't say. */
private val KINDS = mapOf(Glyph.DAY to "My days", Glyph.DOOR to "Places", Glyph.PERSON to "People", Glyph.PLANT to "Plants", Glyph.SHIRT to "My things")
private const val SAY_IDEA = "Tell me which of my plants needs water today."
private val COMMON = setOf("app", "that", "the", "for", "and", "with", "who", "which", "something", "make", "tells", "tell", "helps", "help", "our", "your")
/** What is new to someone who has never had an app of their own. */
val FACTS = listOf("Change it whenever you like. Just say what.", "You can always go back to an earlier version.", "What you save in it stays on this phone.")
val CHECKS = listOf("Drawing your app", "Remembering what you save", "Making it easy to tap", "Making text easy to read", "Trying it with the assistant")
