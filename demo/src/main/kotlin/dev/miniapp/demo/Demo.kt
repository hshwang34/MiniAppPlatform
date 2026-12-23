package dev.miniapp.demo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.miniapp.screens.AssistantState
import dev.miniapp.screens.BuildProblem
import dev.miniapp.screens.BuildState
import dev.miniapp.screens.ChatLine
import dev.miniapp.screens.ChatState
import dev.miniapp.screens.Fix
import dev.miniapp.screens.GalleryApp
import dev.miniapp.screens.HistoryEntry
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.LayoutDraft
import dev.miniapp.screens.Notice
import dev.miniapp.screens.TileStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object Make : Screen
    data class Pick(val app: String) : Screen
    data object Layouts : Screen
    data object Build : Screen
    data class Access(val app: String, val justMade: Boolean) : Screen
    /** @param sample true while trying an app that is not the person's own. */
    data class Open(val app: String, val sample: Boolean = false) : Screen
    data object History : Screen
}

const val LIFE = "life"
const val PLANTS = "plants"
val MOODS = listOf("Great", "Good", "Okay", "Low", "Rough")
val PLANT_NAMES = listOf("Monstera", "Basil", "Fern", "Jade", "Ivy", "Aloe", "Pothos", "Mint", "Calathea")
private const val IDEA = "Tell me which of my plants needs water today. I have nine."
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

/** Every sample in one place, so a change made anywhere shows everywhere. */
class Demo(private val scope: CoroutineScope, private val feel: () -> Unit = {}) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen get() = stack.last()

    var home by mutableStateOf(HomeState(emptyList()))
    /** The mood of the sample day, or null while it is not set. */
    var today by mutableStateOf<Int?>(null)
    /** What the last change replaced. */
    private var before: Int? = null
    val dry = mutableStateListOf<Int>()
    var chat by mutableStateOf(ChatState())
    var build by mutableStateOf<BuildState?>(null)
    private var building = PLANTS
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
    private var work: Job? = null
    private var showing: Job? = null

    init { fill() }

    private fun clear() {
        listOf(talking, work, showing).forEach { it?.cancel() }
        stack.clear(); stack.add(Screen.Home)
        today = null; dry.clear(); dry.addAll(listOf(1, 2, 7)); chat = ChatState(); build = null
        canRead.clear(); canChange.clear(); assistant = null; notice = null; history.clear(); steps.clear()
    }

    fun fill() {
        clear()
        for (id in listOf(LIFE, "sound", "closet", "quest", "days")) { canRead[id] = true; canChange[id] = true }
        home = HomeState(
            listOf(tile(LIFE, wide = true), tile("days"), tile("closet"), tile("sound"), tile("quest")),
        )
    }

    fun empty() { clear(); home = HomeState(emptyList()) }

    fun everyState() {
        fill()
        home = home.copy(tiles = home.tiles.orEmpty().zip(
            listOf(TileStatus.CHANGED, TileStatus.STARTING, TileStatus.UPDATING, TileStatus.STOPPED, TileStatus.READY),
        ) { tile, status -> tile.copy(status = status) })
    }

    fun go(next: Screen) { if (screen != next) stack.add(next) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun goHome() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }

    fun gallery() = SAMPLES.map { it.copy(yours = home.tiles.orEmpty().any { tile -> tile.id == it.id }) }
    fun sample(id: String) = gallery().first { it.id == id.base() }
    fun nameOf(id: String) = NAMES.getValue(id.base())

    private fun tile(id: String, wide: Boolean = false) = HomeTile(id, nameOf(id), lineOf(id), wide)
    private fun lineOf(id: String) = when (id.base()) {
        LIFE -> today?.let { "Today, ${MOODS[it].lowercase()}" } ?: "How was today?"
        PLANTS -> if (dry.isEmpty()) "All watered" else "${dry.size} need water"
        "days" -> "Lisbon, 3 January"
        "closet" -> "Coat weather"
        "sound" -> "Rain on the stairs"
        "tea" -> "Green tea"
        else -> "Ends at 20:00"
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

    fun make() { chat = ChatState(); go(Screen.Make) }
    fun type(text: String) { chat = chat.copy(typed = text) }

    fun dictate() {
        talking?.cancel()
        val words = (if (chat.lines.isEmpty()) IDEA else "Show the thirsty ones first.").split(' ')
        chat = chat.copy(dictated = "")
        talking = scope.launch {
            for (i in 1..words.size) { delay(150); chat = chat.copy(dictated = words.take(i).joinToString(" ")) }
        }
    }

    fun stopDictating() {
        talking?.cancel()
        chat = chat.copy(typed = listOf(chat.typed, chat.dictated.orEmpty()).filter { it.isNotBlank() }.joinToString(" "), dictated = null)
    }

    fun send() {
        if (chat.dictated != null) stopDictating()
        val text = chat.typed.trim()
        if (text.isEmpty()) return
        if (chat.lines.isNotEmpty()) return choose(text)
        building = PLANTS
        say(text, "Nine plants, and the thirsty ones stand out. What should happen when you water one?", listOf("Tap to mark it", "Add a photo too"))
    }

    fun copy(id: String) {
        building = if (home.tiles.orEmpty().any { it.id == id }) "$id-${home.tiles.orEmpty().size}" else id
        chat = ChatState(
            listOf(ChatLine("Here's your own ${nameOf(id)}. It starts empty. Want to change anything?", false)),
            listOf("Keep it as it is", "Make it simpler"),
        )
        go(Screen.Make)
    }

    fun choose(answer: String) {
        val next = building.base() == PLANTS
        chat = chat.copy(lines = chat.lines + ChatLine(answer, true), choices = emptyList(), typed = "")
        talking = scope.launch {
            delay(700)
            chat = chat.copy(lines = chat.lines + ChatLine(if (next) "Here are three ways it could look." else "On it.", false))
            delay(900)
            if (screen == Screen.Make) if (next) go(Screen.Layouts) else startBuild()
        }
    }

    private fun say(text: String, reply: String, choices: List<String>) {
        chat = chat.copy(lines = chat.lines + ChatLine(text, true), typed = "", choices = emptyList())
        talking = scope.launch {
            delay(900)
            chat = chat.copy(lines = chat.lines + ChatLine(reply, false), choices = choices)
        }
    }

    fun startBuild() {
        val id = building
        build = BuildState(nameOf(id), CHECKS, 0)
        home = home.copy(tiles = home.tiles.orEmpty().filter { it.id != id } + tile(id).copy(status = TileStatus.DRAFT, line = "Starting…"))
        goHome(); go(Screen.Build)
        home = home.copy(show = id)
        work = scope.launch { run(id) }
    }

    private suspend fun run(id: String) {
        val stuck = problemNext && id.base() == PLANTS
        while (true) {
            val state = build ?: return
            update(id) { it.copy(line = "Making it, ${state.passed}/${CHECKS.size}") }
            delay(1100)
            if (state.passed == CHECKS.size) break
            if (stuck && state.passed == 3 && state.problem == null) {
                build = state.copy(problem = TROUBLE)
                update(id) { it.copy(line = "Needs your answer") }
                return
            }
            build = state.copy(passed = state.passed + 1)
        }
        finish(id)
    }

    private fun finish(id: String) {
        update(id) { tile(id).copy(line = "New", wide = it.wide) }
        feel()
        if (screen == Screen.Build) { goHome(); go(Screen.Access(id, justMade = true)) }
        build = null
    }

    fun chooseFix(i: Int) { build = build?.copy(fix = i) }
    fun fix() {
        problemNext = false
        build = build?.copy(problem = null, passed = 4)
        work = scope.launch { run(building) }
    }
    fun stopBuild() {
        work?.cancel(); build = null
        home = home.copy(tiles = home.tiles.orEmpty().filter { it.id != building })
        goHome()
    }
    val making get() = building
    fun progress() = (build?.passed ?: 0) / CHECKS.size.toFloat()

    // Using apps

    fun open(id: String) {
        // Going back from an app that was just made leads home.
        if ((screen as? Screen.Access)?.justMade == true) goHome()
        val tile = home.tiles.orEmpty().firstOrNull { it.id == id }
        if (id != home.show) home = home.copy(show = null)
        if (tile?.status == TileStatus.DRAFT) go(Screen.Build) else {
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

    fun water(i: Int) {
        if (i in dry) dry.remove(i) else dry.add(i)
        for (tile in home.tiles.orEmpty()) if (tile.id.base() == PLANTS) update(tile.id) { it.copy(line = lineOf(PLANTS)) }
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
                !has -> AssistantState(SPOKEN, true, "You don't have an app for that yet", "Life in Pixels keeps a color for every day. You can find it when you make an app.")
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

/** The app that a copy came from. */
fun String.base() = substringBefore('-')

private val NAMES = mapOf(
    LIFE to "Life in Pixels", PLANTS to "Thirsty Plants", "days" to "Days Until", "closet" to "Closet",
    "sound" to "Sound Diary", "quest" to "Side Quest", "tea" to "Tea Timer",
)

private val SAMPLES = listOf(
    GalleryApp(LIFE, "Life in Pixels", "Your year as one picture. A color for every day.", listOf("How was my week?", "Today was good", "Which month was the best?"), "One mood and one short note for each day."),
    GalleryApp("tea", "Tea Timer", "Picks the right time for the tea you made, and counts it down.", listOf("Three minutes for green tea", "How long for oolong?"), "Your teas and how long each one takes."),
    GalleryApp("closet", "Closet", "Knows your clothes and the weather, and suggests what to wear.", listOf("What should I wear today?", "When did I last wear the gray coat?"), "Your clothes, and the days you wore them."),
    GalleryApp("quest", "Side Quest", "One small thing to find on your way, every day.", listOf("Give me an easier one", "What did I find last week?"), "Your quests and what you found."),
    GalleryApp("sound", "Sound Diary", "Short sounds from your days, kept in order.", listOf("Play the rain from Tuesday", "How many sounds this month?"), "Your recordings, with a name and a date."),
    GalleryApp("days", "Days Until", "Counts down to what you're looking forward to.", listOf("How long until Lisbon?", "Add Mina's birthday"), "Names and dates."),
)

val LAYOUTS = listOf(
    LayoutDraft("The shelf", "All nine at once. The thirsty ones stand out."),
    LayoutDraft("One at a time", "Large and calm. You see one plant, then the next."),
    LayoutDraft("The week", "Shows what's coming. Smaller pictures."),
)

private val CHECKS = listOf("Drawing your app", "Remembering what you save", "Making it easy to tap", "Making text easy to read", "Trying it with the assistant")

private val TROUBLE = BuildProblem(
    "Nine plants are hard to tap", "They sit too close together on a small tile. How should it work?",
    listOf(Fix("Tap the tile, then a plant", "Keeps all nine in view. One more tap."), Fix("Show only the thirsty ones", "Larger and faster. The others are inside the app.")),
)
