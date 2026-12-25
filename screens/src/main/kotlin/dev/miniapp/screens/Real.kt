package dev.miniapp.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/*
 * Screens for what is really on the phone. They have no place for other people, downloads or shared apps, because
 * none of that exists yet.
 */

/**
 * An app that can be tried now.
 *
 * @param words the sentence it was made from, if it is known.
 */
data class ReadyApp(
    val id: String, val name: String, val words: String?, val onHome: Boolean,
    /** True if the one on the homepage is older. */
    val isNewer: Boolean = false,
    /** True if there is a picture of its first screen. Otherwise the sentence takes its place. */
    val hasPicture: Boolean = false,
)

/** Something that nobody has made. It is always a blue drawing, so nobody takes it for an app. */
data class Idea(val id: String, val name: String, val words: String)

data class BrowseState(val query: String, val ready: List<ReadyApp>, val ideas: List<Idea>)

class BrowseActions(val search: (String) -> Unit, val open: (String) -> Unit, /** Starts making an app from these words. */ val make: (String) -> Unit)

/** The Playground while everything in it is on the phone. */
@Composable
fun BrowseScreen(state: BrowseState, actions: BrowseActions, top: @Composable () -> Unit = {}, art: @Composable (id: String) -> Unit) = Frame(if (isShort()) "" else "Playground", bar = true) {
    SearchBox(state.query, actions.search, Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp))
    val looking = state.query.isNotBlank()
    Scrolling {
        top()
        if (looking) {
            val found = state.ready.size + state.ideas.size
            Lead(if (found == 0) "Nothing here fits yet" else if (found == 1) "*This one* could fit" else "*$found* could fit")
            MainButton("Make it", { actions.make(state.query.trim()) }, Modifier.padding(top = Space.L.dp))
        }
        if (state.ready.isNotEmpty()) {
            if (looking) Section("Ready to try")
            Grid(state.ready) { app, modifier -> ReadyCard(app, modifier, { actions.open(app.id) }) { art(app.id) } }
        }
        if (state.ideas.isNotEmpty()) {
            Section("Ideas to make")
            Support("Nobody has made these yet. Pick one, and it becomes yours.", Modifier.padding(bottom = Space.L.dp))
            BoxWithConstraints {
                val columns = columns(maxWidth)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.L.dp)) {
                    repeat(columns) { column ->
                        Column(Modifier.weight(1f), Arrangement.spacedBy(Space.XL.dp)) {
                            state.ideas.filterIndexed { i, _ -> i % columns == column }.forEachIndexed { row, idea ->
                                Column(Modifier.tappable("Make it") { actions.make(idea.words) }) {
                                    Box(Modifier.fillMaxWidth().height(if ((row + column) % 2 == 0) 168.dp else 124.dp).draftFrame()) { art(idea.id) }
                                    Text(idea.name, Modifier.padding(top = Space.M.dp), LocalPlatformColors.current.draftText, style = MaterialTheme.typography.titleSmall)
                                    Support("“${idea.words}”")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Two beside each other on a phone held upright, more where there is room, and one when the text is large. */
@Composable
private fun columns(width: Dp): Int = if (LocalDensity.current.fontScale >= LARGE_TEXT) 1 else (width / 170.dp).toInt().coerceIn(2, 5)

/** In rows, so that they are read in the order they are in. */
@Composable
private fun <T> Grid(items: List<T>, item: @Composable (T, Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = columns(maxWidth)
    Column(verticalArrangement = Arrangement.spacedBy(Space.L.dp)) {
        for (row in items.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp)) {
            for (one in row) item(one, Modifier.weight(1f))
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** A picture of the app says what it is before anything is read. The sentence it was made from comes below. */
@Composable
private fun ReadyCard(app: ReadyApp, modifier: Modifier, onOpen: () -> Unit, art: @Composable () -> Unit) = Column(modifier.tappable("Try it", onOpen)) {
    Picture(Modifier.height(224.dp), art)
    Column(Modifier.padding(horizontal = Space.XS.dp, vertical = Space.S.dp)) {
        Text(app.name, style = MaterialTheme.typography.titleSmall)
        // Without a picture the sentence is already in its place.
        if (app.hasPicture && app.words != null) Text(
            "“${firstSentence(app.words)}”", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            overflow = TextOverflow.Ellipsis, maxLines = if (LocalDensity.current.fontScale >= LARGE_TEXT) Int.MAX_VALUE else 3,
        )
        if (app.isNewer) Text("A new version of yours", style = MaterialTheme.typography.bodySmall) else if (app.onHome) Support("On your homepage")
    }
}

/** What an app looks like, from the top of its screen. The words beside it say what it is. */
@Composable
fun AppPicture(picture: ImageBitmap) = Image(picture, null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.FillWidth)

/**
 * The app itself, before it is on the homepage. Everything between the bar and the buttons belongs to the app.
 *
 * @param isNewer true if the one on the homepage is older. Adding it is an update then, and asks as well.
 * @param checking true from the tap until the question is there.
 */
@Composable
fun TryScreen(name: String, onHome: Boolean, isNewer: Boolean, onBack: () -> Unit, onAdd: () -> Unit, onOpen: () -> Unit, ready: Boolean, problem: String?, onDismiss: () -> Unit, checking: Boolean = false, app: @Composable () -> Unit) = Frame(
    name, onBack,
    bottom = {
        ProblemCard(problem, onDismiss)
        val about = if (isNewer) "This is a new version to try. An update keeps what you saved." else if (onHome) "This is a copy to try. What you saved is in your own." else "Nothing you do here is kept."
        val act = @Composable { modifier: Modifier ->
            if (checking) MainButton("Checking", {}, modifier, enabled = false) else if (isNewer) MainButton("Update yours", onAdd, modifier, ready) else if (onHome) MainButton("Open yours", onOpen, modifier) else MainButton("Add to my homepage", onAdd, modifier, ready)
        }
        if (isShort()) Row(horizontalArrangement = Arrangement.spacedBy(Space.L.dp), verticalAlignment = Alignment.CenterVertically) { Support(about, Modifier.weight(1f)); act(Modifier.weight(1f)) }
        else { Support(about, Modifier.padding(bottom = Space.S.dp)); act(Modifier) }
    },
) { Box(Modifier.weight(1f).fillMaxWidth()) { app() } }

/** @param access what the assistant may do with it now. */
data class MineApp(val id: String, val name: String, val access: String)

data class MineState(val measures: List<Measure>, val apps: List<MineApp>)

class MineActions(
    val history: () -> Unit, val access: (String) -> Unit,
    /** Opens the assistant's own set-up. Null if the app that it is in isn't on this phone. */
    val setUp: (() -> Unit)?,
    val licenses: () -> Unit,
    /** Both are for testing, and null where nobody tests. */
    val install: (() -> Unit)? = null, val command: (() -> Unit)? = null,
)

/** What the person and the assistant did this week, and what the assistant may do. There is no account yet. */
@Composable
fun MineScreen(state: MineState, actions: MineActions, top: @Composable () -> Unit = {}) = Frame("", bar = true) {
    Scrolling {
        top()
        if (state.measures.isEmpty()) Lead("No changes this week") else Measures(state.measures)
        QuietButton("See every change", actions.history, Modifier.padding(top = Space.XL.dp))
        if (state.apps.isNotEmpty()) {
            Section("What the assistant may do")
            Rows(state.apps) { app ->
                Column(Modifier.fillMaxWidth().tappable("Change") { actions.access(app.id) }) {
                    Text(app.name, style = MaterialTheme.typography.titleSmall)
                    Support(app.access)
                }
            }
        }
        Section("The assistant")
        if (actions.setUp != null) {
            Support("It uses your apps when you ask it to, from anywhere on the phone.", Modifier.padding(bottom = Space.L.dp))
            QuietButton("Set up the assistant", actions.setUp)
        } else Support("It comes with a second app, MiniApps Assistant, which isn't on this phone yet.")
        Section("About this app")
        Rows(listOf("Licenses")) { title ->
            Column(Modifier.fillMaxWidth().tappable(onClick = actions.licenses)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Support("It is built with work that other people share.")
            }
        }
        val tests = listOf(Triple("Install a mini-app", "From a .miniapp file on this phone.", actions.install), Triple("Command", "Try the assistant's tools by hand.", actions.command))
            .mapNotNull { (title, line, act) -> act?.let { Triple(title, line, it) } }
        if (tests.isNotEmpty()) Section("For testing")
        if (tests.isNotEmpty()) Rows(tests) { (title, line, act) ->
            Column(Modifier.fillMaxWidth().tappable(onClick = act)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Support(line)
            }
        }
    }
}

/**
 * A pencil stroke for each saved thing, in groups of five. It is what the platform itself knows about an app, so it
 * is there for every app and never made up. The number is in words below it.
 */
@Composable
fun Tally(count: Int, modifier: Modifier = Modifier) {
    val colors = LocalPlatformColors.current
    Canvas(modifier.fillMaxSize().padding(Space.L.dp).clearAndSetSemantics { }) {
        val step = 9.dp.toPx()
        val group = 5 * step + 9.dp.toPx()
        val tall = 26.dp.toPx()
        val line = tall + 10.dp.toPx()
        val lean = 3.dp.toPx()
        val across = ((size.width + 9.dp.toPx()) / group).toInt().coerceAtLeast(1)
        val rows = ((size.height + 10.dp.toPx()) / line).toInt().coerceAtLeast(1)
        // With nothing saved, the first five places are still open.
        val drawn = if (count == 0) 5 else minOf(count, across * rows * 5)
        for (i in 0 until drawn) {
            val x = i / 5 % across * group + i % 5 * step + 2.dp.toPx()
            val y = i / 5 / across * line
            drawLine(if (count == 0) colors.line else colors.ink, Offset(x, y + tall), Offset(x + lean, y), 2.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

/**
 * The sentence an app was made from, for an app without a picture. One whose sentence isn't known shows its name.
 *
 * @param named for places that don't already say the name below.
 */
@Composable
fun Cover(name: String, words: String?, named: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().background(LocalPlatformColors.current.sheet)) {
    val small = maxWidth < 180.dp
    val sentence = words?.let(::firstSentence).orEmpty()
    val type = MaterialTheme.typography
    val ink = LocalPlatformColors.current.ink
    Column(Modifier.fillMaxSize().padding(if (small) Space.M.dp else Space.L.dp).clearAndSetSemantics { }) {
        // It gives way when there is little room, so the name is never cut.
        Box(Modifier.weight(1f)) {
            if (sentence.isNotEmpty()) Text("“$sentence”", color = ink, style = if (small) type.bodySmall else type.headlineSmall, overflow = TextOverflow.Ellipsis)
        }
        if (named || sentence.isEmpty()) Text(name, color = ink, style = if (small) type.titleMedium else type.headlineLarge)
    }
}

/** What someone wrote can be long, and its first sentence says what the app is. */
fun firstSentence(words: String): String = words.trim().split(Regex("(?<=[.!?])\\s+"), limit = 2).first()

/** An app doesn't have to give its tools a title. `add_book` reads as "Add book" then. */
fun toolWords(label: String): String =
    if (label.matches(Regex("[a-z][a-z0-9_]*"))) label.replace('_', ' ').trim().replaceFirstChar(Char::uppercase) else label
