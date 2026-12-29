package dev.miniapp.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.miniapp.design.IconAction
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Panel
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
 * @param tagline what kind of app it is, in two or three words, or null if it has none.
 */
data class ReadyApp(
    val id: String, val name: String, val tagline: String?,
    /** True if the one on the homepage is older. */
    val isNewer: Boolean = false,
)

/** Something that nobody has made. It is always a blue drawing, so nobody takes it for an app. */
data class Idea(
    val id: String, val name: String, val tagline: String,
    /** What the person would ask for. It starts the conversation, and isn't shown in the Playground. */
    val words: String,
)

data class BrowseState(val query: String, val ready: List<ReadyApp>, val ideas: List<Idea>)

class BrowseActions(
    val search: (String) -> Unit, val open: (String) -> Unit, /** Starts making an app from these words. */ val make: (String) -> Unit,
    /** An idea was tapped. Whoever shows [IdeaSheet] asks there before anything is made. */
    val pick: (Idea) -> Unit = { make(it.words) },
)

/**
 * One idea, before it is made: its drawing and its sentence, and the same two ways on as in the first launch.
 *
 * @param art draws the idea.
 */
@Composable
fun IdeaSheet(idea: Idea, onMake: () -> Unit, onClose: () -> Unit, art: @Composable () -> Unit) = BottomPanel(idea.name, onClose) {
    Box(Modifier.padding(top = Space.S.dp).fillMaxWidth().height(if (isShort()) 96.dp else 148.dp).draftFrame().clearAndSetSemantics { }) { art() }
    // Blue alone never says that something is a draft.
    Text("An idea: “${idea.words}”", Modifier.padding(vertical = Space.M.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    MainButton("Make it", onMake)
    QuietButton("Keep looking", onClose, Modifier.padding(top = Space.S.dp))
}

/** What scrolls away fades out at the top instead of being cut in a line. Nothing is covered before it has scrolled. */
@Composable
internal fun Modifier.softTop(scroll: ScrollState): Modifier {
    val ground = MaterialTheme.colorScheme.background
    return drawWithContent {
        drawContent()
        val high = minOf(Space.XXL.dp.toPx(), scroll.value.toFloat())
        if (high > 0f) drawRect(Brush.verticalGradient(0f to ground, 1f to ground.copy(alpha = 0f), endY = high), size = size.copy(height = high))
    }
}

/**
 * The Playground while everything in it is on the phone, on the same grid as Home. The box to find or describe an app
 * opens from the magnifier, and what a search finds comes directly under it.
 */
@Composable
fun BrowseScreen(state: BrowseState, actions: BrowseActions, top: @Composable () -> Unit = {}, art: @Composable (id: String) -> Unit) {
    // The words outlive the screen, so the box is there again with them.
    var open by rememberSaveable { mutableStateOf(state.query.isNotEmpty()) }
    val close = { open = false; actions.search("") }
    BackHandler(open, close)
    Frame(
        if (isShort()) "" else "Playground", bar = true,
        actions = { IconAction(R.drawable.ic_search, "Find or describe an app") { if (open) close() else open = true } },
    ) {
        val looking = state.query.isNotBlank()
        val scroll = rememberScrollState()
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        // A tap on what was found ends the typing. The field lets go too, or the keyboard would be back with the screen.
        fun done() { focus.clearFocus(); keyboard?.hide() }
        // A finger on the results wants to see them, so the keyboard gives way. Typing moves nothing by itself.
        LaunchedEffect(scroll, keyboard) { scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() } }
        // What a search finds is seen from its start, wherever the page was before.
        LaunchedEffect(state.query) { if (looking) scroll.scrollTo(0) }
        if (open) {
            val field = remember { FocusRequester() }
            // Only a tap on the magnifier brings the keyboard, not coming back to words from before.
            LaunchedEffect(field) { if (state.query.isEmpty()) field.requestFocus() }
            SearchBox(state.query, actions.search, Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp).focusRequester(field))
        }
        // The last result can come up over the keyboard.
        Scrolling(modifier = Modifier.imePadding().softTop(scroll), state = scroll) {
            top()
            if (state.ready.isNotEmpty()) {
                if (looking) Section("Ready to try", first = true)
                Grid(state.ready) { app, modifier -> ReadyCard(app, modifier, { done(); actions.open(app.id) }) { art(app.id) } }
            }
            if (state.ideas.isNotEmpty()) {
                Section("Ideas to make", first = state.ready.isEmpty())
                Grid(state.ideas) { idea, modifier -> IdeaCard(idea, modifier, { done(); actions.pick(idea) }) { art(idea.id) } }
            }
            if (looking) {
                val found = state.ready.size + state.ideas.size
                val words = state.query.trim()
                TextAndAction(
                    Modifier.fillMaxWidth().padding(top = if (found == 0) 0.dp else Space.XL.dp),
                    action = { SmallButton("Make ${inQuotes(words)}", { done(); actions.make(words) }, "Make an app from “$words”") },
                ) {
                    // Told when the results change, because they are below what was typed.
                    Text(
                        if (found == 0) "Nothing fits yet." else "Not quite it?",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite; if (found > 0) contentDescription = if (found == 1) "1 fits. Not quite it?" else "$found fit. Not quite it?" },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** What was typed, short enough for a button. */
internal fun inQuotes(words: String) = "“" + (if (words.length > MAKE_WORDS) words.take(MAKE_WORDS - 1).trimEnd() + "…" else words) + "”"

private const val MAKE_WORDS = 18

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

/** A picture of the app says what it is before anything is read. Below it are only its name and a tagline. */
@Composable
private fun ReadyCard(app: ReadyApp, modifier: Modifier, onOpen: () -> Unit, art: @Composable () -> Unit) = Column(modifier.tappable("Try it", onOpen)) {
    Picture(Modifier.aspectRatio(SMALL_PICTURE), art)
    val colors = LocalPlatformColors.current
    // An update is worth seeing, so it isn't as soft as a tagline.
    Words(app.name, if (app.isNewer) "A new version of yours" else app.tagline, colors.ink, if (app.isNewer) colors.ink else colors.inkSoft)
}

/** The same place on the grid as an app, but only a blue drawing, because nobody has made it. */
@Composable
private fun IdeaCard(idea: Idea, modifier: Modifier, onPick: () -> Unit, art: @Composable () -> Unit) = Column(modifier.tappable("See the idea", onPick)) {
    val blue = LocalPlatformColors.current.draftText
    Box(Modifier.fillMaxWidth().aspectRatio(SMALL_PICTURE).draftFrame(overrun = 5.dp)) { art() }
    Words(idea.name, idea.tagline, blue, blue)
}

/** As a small widget on Home. */
private const val SMALL_PICTURE = 170f / 136f

/** A name and one line, on the background itself, as below a tile on Home. */
@Composable
private fun Words(name: String, line: String?, ink: Color, soft: Color) = Column(Modifier.fillMaxWidth().padding(start = 2.dp, top = 7.dp, end = 2.dp)) {
    Text(name, color = ink, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    line?.let { Text(it, color = soft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

/** What an app looks like, from the top of its screen. The words beside it say what it is. */
@Composable
fun AppPicture(picture: ImageBitmap) = Image(picture, null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.FillWidth)

/**
 * An app's own picture of its state, drawn for exactly this place, so it fills it edge to edge. One that was drawn for
 * another size, shown while a new one is made, is cut and never squeezed.
 */
@Composable
fun WidgetPicture(picture: ImageBitmap) = Image(picture, null, Modifier.fillMaxSize(), Alignment.TopStart, ContentScale.Crop)

/**
 * The app itself, before it is on the homepage. Everything above the buttons belongs to the app, and Android's Back leaves.
 *
 * @param isNewer true if the one on the homepage is older. Adding it is an update then, and asks as well.
 * @param above the color the app's page starts in, for the place behind the clock.
 * @param checking true from the tap until the question is there.
 */
@Composable
fun TryScreen(name: String, onHome: Boolean, isNewer: Boolean, onAdd: () -> Unit, onOpen: () -> Unit, ready: Boolean, problem: String?, onDismiss: () -> Unit, checking: Boolean = false, above: Color = Color.Unspecified, app: @Composable () -> Unit) = AppScreen(name, above) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { app() }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp)) {
                ProblemCard(problem, onDismiss)
                val about = if (isNewer) "A new version to try. Updating keeps what you saved." else if (onHome) "A copy to try. What you saved is in yours." else "Nothing you do here is kept."
                val act = @Composable { modifier: Modifier ->
                    if (checking) MainButton("Checking", {}, modifier, enabled = false) else if (isNewer) MainButton("Update yours", onAdd, modifier, ready) else if (onHome) MainButton("Open yours", onOpen, modifier) else MainButton("Add to Home", onAdd, modifier, ready)
                }
                if (isShort()) Row(horizontalArrangement = Arrangement.spacedBy(Space.L.dp), verticalAlignment = Alignment.CenterVertically) { Support(about, Modifier.weight(1f)); act(Modifier.weight(1f)) }
                else { Support(about, Modifier.padding(bottom = Space.S.dp)); act(Modifier) }
            }
        }
    }
}

/** @param access what the assistant may do with it now, in a word or two, such as "Reads and changes" or "Off". */
data class MineApp(val id: String, val name: String, val access: String)

/** An app that the person made. */
data class MadeHere(val id: String, val name: String)

/** @param name what the person calls themselves, or empty. It is only on this phone. */
data class ProfileState(val name: String, val apps: List<MadeHere>)

class ProfileActions(val settings: () -> Unit, val rename: (String) -> Unit, val open: (String) -> Unit, val make: () -> Unit)

/** The longest name that is kept. */
const val LONGEST_NAME = 40

/** What stands under the name. It counts only what is on this phone, because nothing can be shared yet. */
fun madeInWords(apps: Int): String = when (apps) {
    0 -> "No apps made yet"
    1 -> "1 app, only on this phone"
    else -> "$apps apps, only on this phone"
}

/** The first letter as a person sees it, also when it takes more than one character, or null without a name. */
fun initialOf(name: String): String? = name.trim().ifEmpty { null }?.let { it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() }

/**
 * You, as someone who makes apps: the name, then the apps on the grid of Home. Downloads, stars and followers get
 * their place under the name once apps can be shared. Until then nothing here pretends that they exist.
 *
 * @param pictureArea told how large each app's picture is, in pixels.
 */
@Composable
fun ProfileScreen(
    state: ProfileState, actions: ProfileActions, top: @Composable () -> Unit = {},
    pictureArea: (id: String, IntSize) -> Unit = { _, _ -> }, art: @Composable (id: String) -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    Frame(if (isShort()) "" else "You", bar = true, actions = { IconAction(R.drawable.ic_tune, "Settings", actions.settings) }) {
        val scroll = rememberScrollState()
        Scrolling(modifier = Modifier.softTop(scroll), state = scroll) {
            top()
            Who(state) { naming = true }
            Grid(state.apps + null) { app, modifier ->
                if (app == null) MakeCard(state.apps.isEmpty(), modifier, actions.make)
                else Column(modifier.tappable("Open") { actions.open(app.id) }) {
                    Picture(Modifier.aspectRatio(SMALL_PICTURE).onSizeChanged { pictureArea(app.id, it) }) { art(app.id) }
                    val colors = LocalPlatformColors.current
                    Words(app.name, "Only you", colors.ink, colors.inkSoft)
                }
            }
        }
    }
    if (naming) NamePanel(state.name, { naming = false }) { actions.rename(it); naming = false }
}

@Composable
private fun Who(state: ProfileState, onName: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(bottom = Space.XL.dp).tappable(if (state.name.isEmpty()) "Add your name" else "Change your name", onName),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    val colors = LocalPlatformColors.current
    Box(Modifier.size(64.dp).background(colors.ink, CircleShape).clearAndSetSemantics { }, Alignment.Center) {
        val initial = initialOf(state.name)
        if (initial != null) Text(initial, color = MaterialTheme.colorScheme.background, style = MaterialTheme.typography.headlineMedium)
        else Icon(painterResource(R.drawable.ic_you), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.background)
    }
    Column(Modifier.weight(1f)) {
        Text(state.name.ifEmpty { "Add your name" }, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Support(madeInWords(state.apps.size))
    }
}

/** The next place on the grid. Blue, because there is no app in it yet. */
@Composable
private fun MakeCard(first: Boolean, modifier: Modifier, onMake: () -> Unit) = Box(
    modifier.tappable(onClick = onMake).aspectRatio(SMALL_PICTURE).draftFrame(overrun = 5.dp), Alignment.Center,
) {
    Text(
        if (first) "Make your first app" else "Make another", Modifier.padding(Space.M.dp), LocalPlatformColors.current.draftText,
        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center,
    )
}

@Composable
private fun NamePanel(name: String, onClose: () -> Unit, onSave: (String) -> Unit) = BottomPanel("Your name", onClose) {
    var typed by rememberSaveable { mutableStateOf(name) }
    val field = remember { FocusRequester() }
    val colors = LocalPlatformColors.current
    LaunchedEffect(field) { field.requestFocus() }
    Column(Modifier.imePadding()) {
        Support("Only on this phone.", Modifier.padding(bottom = Space.M.dp))
        BasicTextField(
            typed, { typed = it.take(LONGEST_NAME) },
            Modifier.fillMaxWidth().background(colors.sheetInset, MaterialTheme.shapes.medium).padding(Space.L.dp).focusRequester(field).semantics { contentDescription = "Your name" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink), singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave(typed) }),
        )
        MainButton("Save", { onSave(typed) }, Modifier.padding(top = Space.L.dp))
    }
}

/** What a build says and may do that is not about making: the assistant, then the little about MiniApps itself. */
class SettingsActions(
    val back: () -> Unit, val access: (String) -> Unit,
    /** Opens the assistant's own set-up. */
    val setUp: () -> Unit,
    val licenses: () -> Unit,
    /** Both are for developers, and null in a build that people get. */
    val install: (() -> Unit)? = null, val command: (() -> Unit)? = null,
)

@Composable
fun SettingsScreen(apps: List<MineApp>, actions: SettingsActions, top: @Composable () -> Unit = {}) = Frame("Settings", actions.back) {
    Scrolling {
        top()
        Section("The assistant", first = true)
        Panel {
            Text("Ask it from anywhere on the phone. It uses your apps for you.")
            Box(Modifier.padding(top = Space.M.dp)) { SmallButton("Set up", actions.setUp, "Set up the assistant") }
        }
        if (apps.isNotEmpty()) {
            Support("What it may do in each app", Modifier.padding(top = Space.L.dp, bottom = Space.S.dp))
            Rows(apps) { app ->
                Row(Modifier.fillMaxWidth().tappable("Change access") { actions.access(app.id) }, Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
                    Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Support(app.access)
                }
            }
        }

        Section("About")
        val tests = listOf(Triple("Install an app", "From a file. For testing.", actions.install), Triple("Command", "The assistant's tools. For testing.", actions.command))
            .mapNotNull { (title, line, act) -> act?.let { Triple(title, line, it) } }
        // Only in a test build, and after everything a person came for.
        Rows(listOf(Triple("Licenses", "Built with work that others share.", actions.licenses)) + tests) { (title, line, act) ->
            Column(Modifier.fillMaxWidth().tappable(onClick = act)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Support(line)
            }
        }
    }
}

/**
 * What a tile shows while there is no true picture of its app: how much is saved in it, as large as a title. The
 * app's name stands below the tile already. Nothing in it looks like something that is still loading, because nothing
 * is. A screen reader hears the same words from the tile itself.
 */
@Composable
fun SavedFace(line: String) = Box(Modifier.fillMaxSize().background(LocalPlatformColors.current.sheet).clearAndSetSemantics { }) {
    Text(
        line, Modifier.padding(Space.L.dp), LocalPlatformColors.current.ink,
        style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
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
