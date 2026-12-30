package dev.miniapp.demo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import dev.miniapp.screens.AskState
import dev.miniapp.screens.Asking
import dev.miniapp.screens.FirstState
import dev.miniapp.screens.FirstStep
import dev.miniapp.screens.Form
import dev.miniapp.screens.GalleryState
import dev.miniapp.screens.Glyph
import dev.miniapp.screens.Meeting
import dev.miniapp.screens.Piece
import dev.miniapp.screens.Reach
import dev.miniapp.screens.Stand
import dev.miniapp.screens.WORDS_TO_MAKE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The first launch, from the gallery of other people's apps to the person's own app in it.
 * Making and sharing use the same screens as always, so that nothing has to be learned twice.
 */
class FirstLaunch(private val demo: Demo, private val scope: CoroutineScope) {
    val gallery = GalleryState()
    var step by mutableStateOf(FirstStep.ARRIVE)
        private set
    /** What the person said is missing. */
    var words by mutableStateOf("")
        private set
    private var idea: Idea? = null
    private var near by mutableStateOf<String?>(null)
    private var added by mutableStateOf(false)
    /** The person's own app. While it is made, this is the ID of its project. */
    var app by mutableStateOf<String?>(null)
        private set
    private var place by mutableStateOf<Int?>(null)
    private var asking by mutableStateOf(Asking.READY)
    private var touched by mutableStateOf(false)
    /** Where the next picture grows from. */
    var from: Rect? = null
        private set

    val parts = 6
    val part get() = when (demo.screen) {
        Screen.First -> when (step) {
            FirstStep.ARRIVE -> 1;
            FirstStep.LOOK, FirstStep.FITS, FirstStep.IDEA -> 2;
            FirstStep.GAP -> 3;
            FirstStep.JOIN -> 6
        }
        is Screen.Try -> 2
        is Screen.Work -> 4
        is Screen.Use, is Screen.Ask -> 5
        else -> 6
    }

    fun pieces(): List<Piece> = WALL.mapIndexed { i, (id, tall) ->
        val mine = app?.takeIf { i == place }
        if (mine != null) Piece(mine, demo.nameOf(mine), "you", words, 1.15f, mine = true)
        else SHARED.first { it.id == id }.let { Piece(id, it.name, it.maker, it.words, tall) }
    }
    fun state(): FirstState {
        val pieces = pieces()
        return FirstState(
            step,
            pieces,
            IDEAS.map { it.text },
            added,
            words,
            pieces.firstOrNull { it.id == near },
            app,
            checking = demo.made.any { it.id == app && it.reach == Reach.CHECKING },
        )
    }

    fun look() { step = FirstStep.LOOK }
    fun open(id: String) {
        if (step == FirstStep.JOIN) return
        from = gallery.boundsOf(id)
        demo.go(Screen.Try(id))
    }
    fun keep(id: String) {
        if (demo.home.tiles.orEmpty().none { it.id == id }) demo.get(id)
        added = true
        look()
        demo.back()
    }
    fun search(text: String) {
        val found = closest(text)
        // A letter that fits nothing is the start of a word, and no app that nobody has made.
        if (found == null && text.trim().length < WORDS_TO_MAKE) return
        idea = null
        words = text.replaceFirstChar(Char::uppercase)
        near = found
        step = if (near != null) FirstStep.FITS else FirstStep.GAP
    }
    /** Goes on to making with these words, whatever is close to them. */
    fun describe(text: String) {
        idea = null
        words = text.replaceFirstChar(Char::uppercase)
        near = closest(text)
        step = FirstStep.GAP
    }
    fun idea(i: Int) {
        idea = IDEAS[i]
        near = null
        words = IDEAS[i].text
        step = FirstStep.GAP
    }
    fun own() { step = FirstStep.GAP }

    fun make() {
        from = gallery.spaceBounds()
        // Coming back with the same words goes on where the person left.
        val started = app?.let { demo.projects[it] }
        if (started != null && started.lines.firstOrNull()?.text == words) demo.go(Screen.Work(started.id))
        else app = demo.start(words, name = idea?.name, about = idea?.glyph)
    }
    fun stopped() { app = null }

    /** The app is ready. From here on there is no way back into making it, only on. */
    fun use(project: String) {
        touched = false
        demo.startAt(Screen.Use(app ?: return))
        demo.forget(project)
    }
    fun touch(i: Int) {
        val id = app ?: return
        val marks = demo.marks[id].orEmpty()
        // The ones that need the person may come first in the picture.
        val thing =
            if (demo.designOf(id)?.stand == Stand.FIRST) (marks + (0 until 28).filter { it !in marks })[i] else i
        demo.mark(id, thing)
        touched = true
    }
    fun meet(id: String): Meeting {
        val design = demo.designOf(id)!!
        val any = "Tap any ${design.glyph.one}"
        if (id == app) return Meeting(
            demo.nameOf(id),
            null,
            if (touched) "That's saved. It's there the next time you open it." else "Your first app. $any to try it.",
            demo.lineOf(id),
            "Put it on my homepage",
            "Change something",
        )
        val shared = SHARED.first { it.id == id }
        val has = demo.home.tiles.orEmpty().any { it.id == id }
        return Meeting(
            shared.name,
            "By ${shared.maker}. “${shared.words}”",
            "It works right here. ${if (design.form == Form.WHEEL) "Tap it to spin" else any}.",
            null,
            if (has) "It's on your homepage" else "Put it on my homepage",
            "Keep looking",
            demo.countUse,
        )
    }
    /** Goes back into the talk with the app as it is. */
    fun change() { app?.let { demo.change(it) } }

    fun ask() {
        asking = Asking.READY
        app?.let { demo.go(Screen.Ask(it)) }
    }
    fun question() { if (demo.canRead[app] == true) answer() else asking = Asking.MAY_I }
    fun allow(yes: Boolean) {
        if (!yes) {
            asking = Asking.REFUSED
            return
        }
        app?.let { demo.canRead[it] = true }
        answer()
    }
    private fun answer() {
        asking = Asking.LOOKING
        scope.launch {
            delay(1300)
            asking = Asking.ANSWERED
        }
    }
    fun askState(id: String): AskState {
        val open = demo.marks[id].orEmpty().sorted()
        val glyph = demo.designOf(id)!!.glyph
        val names = open.map { glyph.items.getOrNull(it) }
        val list = if (null in names) "" else ": " + if (names.size == 1) names[0] else names.dropLast(1).joinToString(
            ", ",
        ) + " and " + names.last()
        return AskState(
            demo.nameOf(id),
            demo.lineOf(id),
            questionOf(glyph, demo.nameOf(id)),
            if (open.isEmpty()) "Nothing. All done." else "${open.size} ${glyph.left}$list.",
            asking,
        )
    }

    fun share() { app?.let(demo::share) }
    fun send(reach: Reach, name: String) {
        val id = app ?: return
        demo.send(id, reach, name)
        if (reach != Reach.DISCOVER) return
        place = gallery.closest()
        step = FirstStep.JOIN
        demo.startAt(Screen.First)
    }

    fun back() {
        when (step) {
            FirstStep.ARRIVE, FirstStep.JOIN -> finish();
            FirstStep.LOOK -> step = FirstStep.ARRIVE;
            else -> look()
        }
    }
    /** Ends the first launch at any point. What was started stays. */
    fun finish() {
        val id = app
        demo.first = null
        demo.goHome()
        if (id != null) demo.home = demo.home.copy(show = id)
        demo.projects.values.filter { it.ready }.forEach { demo.forget(it.id) }
    }

    private fun questionOf(glyph: Glyph, name: String) = when (glyph) {
        Glyph.PERSON -> "Who's up next in $name?"
        Glyph.BOOK -> "Which books are still away?"
        Glyph.PLANT -> "Which plants need water?"
        else -> "What's left in $name?"
    }

    private fun closest(text: String): String? {
        val said = text.lowercase().split(Regex("[^a-z]+")).filter { it.length > 3 && it !in SMALL }
        return SHARED.filter { app -> WALL.any { it.first == app.id } }.map { app ->
            val about =
                "${app.name} ${app.words}".lowercase().split(Regex("[^a-z]+")).filter { it.length > 3 && it !in SMALL }
            app.id to said.count { word -> about.any { it.removeSuffix("s") == word.removeSuffix("s") } }
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }
}

/** Words that say nothing about what an app is for. */
private val SMALL = setOf(
    "that", "this", "with", "which", "what", "when", "have", "haven", "many", "much", "often", "every", "each",
    "from", "show", "tell", "give", "keep", "count", "pick", "still", "want", "need", "does",
    "while", "month", "week", "small", "good", "some", "something", "home", "remember", "track", "today", "tonight",
    "none", "where", "long", "like",
)
