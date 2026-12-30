package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Panel
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** Who can get an app. */
enum class Reach(val line: String) {
    ONLY_YOU("Only you"),
    LINK("Anyone with the link"),
    CHECKING("Being checked"),
    DISCOVER("In the Playground"),
}

/** @param week how often something happened on each of the last days. The last one is today. */
data class Measure(val title: String, val total: Int, val week: List<Int>, val note: String)

/** @param action what the button says. */
data class Need(val id: String, val app: String, val title: String, val detail: String, val action: String)

data class MadeApp(val id: String, val name: String, val reach: Reach, val usedThisWeek: Int, val version: Int)

data class YouState(
    val name: String,
    val apps: List<MadeApp>,
    val measures: List<Measure>,
    val needs: List<Need>,
    val countUse: Boolean,
)

class YouActions(
    val open: (String) -> Unit,
    val need: (String) -> Unit,
    val page: () -> Unit,
    val countUse: (Boolean) -> Unit,
    val make: () -> Unit,
    val discover: () -> Unit,
)

@Composable
internal fun Number(value: Int, label: String, modifier: Modifier = Modifier, large: Boolean = false) {
    // Counts up once, the first time it is seen.
    var target by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(value) { target = value }
    val shown by animateIntAsState(target, tween(MotionMillis.INK_IN * 2), label = label)
    Column(modifier.semantics(mergeDescendants = true) { contentDescription = "$value $label" }) {
        Text(
            "%,d".format(shown),
            style = if (large) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall,
            maxLines = 1,
        )
        if (large) Text(label, style = MaterialTheme.typography.titleSmall) else Support(label)
    }
}

@Composable
fun YouScreen(state: YouState, actions: YouActions, badge: @Composable () -> Unit, art: @Composable (String) -> Unit) =
    Frame("", bar = true) {
        Scrolling {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(Modifier.size(56.dp), shape = CircleShape) { badge() }
                Column(Modifier.weight(1f)) {
                    Heading(state.name.ifEmpty { "Your maker page" })
                    Support(if (state.apps.isEmpty()) "Apps you make show up here." else "${state.apps.size} apps made")
                }
                if (state.apps.any { it.reach == Reach.DISCOVER }) SmallButton(
                    "Your page",
                    actions.page,
                    "See the page others see",
                )
            }
            if (state.apps.isEmpty()) {
                MainButton("Make an app", actions.make, Modifier.padding(top = Space.XL.dp))
                QuietButton("Open the Playground", actions.discover, Modifier.padding(top = Space.S.dp))
            } else {
                Measures(state.measures, Modifier.padding(top = 36.dp))
                if (state.needs.isNotEmpty()) {
                    Section("Needs you")
                    Rows(state.needs) { need ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(need.title, style = MaterialTheme.typography.titleSmall)
                                Support("${need.app}. ${need.detail}")
                            }
                            SmallButton(need.action, { actions.need(need.id) })
                        }
                    }
                }
                Section("Your apps")
                for (app in state.apps) Row(
                    Modifier.fillMaxWidth().tappable("Look after") { actions.open(app.id) }.padding(
                        vertical = Space.S.dp,
                    ),
                    Arrangement.spacedBy(Space.L.dp),
                    Alignment.CenterVertically,
                ) {
                    Picture(Modifier.size(108.dp, 80.dp)) { art(app.id) }
                    Column(Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.titleSmall)
                        Support(app.reach.line)
                        if (app.usedThisWeek > 0) Support("${app.usedThisWeek} people this week")
                    }
                }
            }
            Section("Privacy")
            Rows(listOf(Unit)) {
                AccessSwitch(
                    "Help makers see that their apps are used",
                    "Counts that an app was used in a week. Never who you are or what you saved.",
                    state.countUse,
                    actions.countUse,
                )
            }
        }
    }

/** One number is large, with its week under it. The others are a tap away. The bars change height in place. */
@Composable
internal fun Measures(measures: List<Measure>, modifier: Modifier = Modifier) {
    var at by rememberSaveable { mutableIntStateOf(0) }
    val chosen = measures[at.coerceAtMost(measures.lastIndex)]
    Column(modifier.fillMaxWidth()) {
        Number(chosen.total, chosen.title, large = true)
        Bars(chosen.week, Modifier.padding(top = Space.XL.dp).fillMaxWidth().height(112.dp))
        Row(Modifier.padding(top = Space.S.dp), Arrangement.spacedBy(Space.L.dp)) {
            Support(chosen.note, Modifier.weight(1f))
            Support("Today")
        }
        if (measures.size > 1) FlowRow(
            Modifier.padding(top = Space.L.dp).selectableGroup(),
            Arrangement.spacedBy(Space.S.dp),
            Arrangement.spacedBy(Space.S.dp),
        ) {
            measures.forEachIndexed { i, measure ->
                ChoiceChip(measure.title.replaceFirstChar(Char::uppercase), i == at) { at = i }
            }
        }
    }
}

/** What anyone sees when they tap a maker's name. */
@Composable
fun MakerPageScreen(
    name: String,
    apps: List<StoreApp>,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    badge: @Composable () -> Unit,
    art: @Composable (String) -> Unit,
) = Frame("Your page", onBack) {
    Scrolling {
        Support("What others see. Apps you keep to yourself aren't here.")
        Row(Modifier.padding(vertical = Space.XL.dp), Arrangement.spacedBy(Space.L.dp), Alignment.CenterVertically) {
            Surface(Modifier.size(84.dp), shape = CircleShape) { badge() }
            Heading(name, style = MaterialTheme.typography.headlineLarge)
        }
        for (app in apps) PictureCard(
            app.name,
            "%,d downloads, %,d remixes".format(app.downloads, app.remixes),
            { onOpen(app.id) },
            height = 180.dp,
        ) { art(app.id) }
    }
}

data class CareState(
    val app: MadeApp,
    val measure: Measure?,
    val needs: List<Need>,
    val versions: List<Triple<Int, String, String>>,
)

class CareActions(
    val back: () -> Unit,
    val open: () -> Unit,
    val change: () -> Unit,
    val share: () -> Unit,
    val need: (String) -> Unit,
    val goBackTo: (Int) -> Unit,
    val takeDown: () -> Unit,
)

/** Looking after one app: who it reaches, what people run into, and every version. */
@Composable
fun CareScreen(state: CareState, actions: CareActions, art: @Composable () -> Unit) = Frame(
    state.app.name,
    actions.back,
    bottom = {
        SideBySide(
            first = { QuietButton("Change it", actions.change, it) },
            second = {
                if (state.app.reach == Reach.ONLY_YOU) MainButton("Share it", actions.share, it) else MainButton(
                    "Open",
                    actions.open,
                    it,
                )
            },
        )
    },
) {
    Scrolling {
        Picture(Modifier.height(240.dp), art)
        Row(Modifier.padding(top = Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(state.app.reach, Modifier.weight(1f), label = "reach") {
                Text(it.line, style = MaterialTheme.typography.titleSmall)
            }
            if (state.app.reach != Reach.ONLY_YOU) SmallButton("Sharing", actions.share, "Change who can get it")
        }
        state.measure?.let { Measures(listOf(it), Modifier.padding(top = Space.XL.dp)) }
        for (need in state.needs) Panel(Modifier.padding(top = Space.L.dp)) {
            Text(need.title, style = MaterialTheme.typography.titleSmall)
            Support(need.detail, Modifier.padding(bottom = Space.S.dp))
            SmallButton(need.action, { actions.need(need.id) })
        }
        Section("Versions")
        Rows(state.versions.withIndex().toList()) { (i, version) ->
            val (number, what, time) = version
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(what, style = MaterialTheme.typography.titleSmall)
                    Support(if (i == 0) "Version $number, in use. $time" else "Version $number. $time")
                }
                if (i > 0) SmallButton("Go back", { actions.goBackTo(number) }, "Go back to version $number")
            }
        }
        if (state.app.reach != Reach.ONLY_YOU) {
            Support(
                "Hides it from new people. Those who have it keep it.",
                Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp),
            )
            SmallButton("Take it down", actions.takeDown)
        }
    }
}

/** A fix to look at before it goes out. Dragging the line shows more of one side or the other. */
@Composable
fun FixScreen(
    title: String,
    why: String,
    onBack: () -> Unit,
    onSend: () -> Unit,
    onChange: () -> Unit,
    before: @Composable () -> Unit,
    after: @Composable () -> Unit,
) = Frame(
    "A fix to look at",
    onBack,
    bottom = {
        MainButton("Send update", onSend)
        QuietButton("Change it first", onChange, Modifier.padding(top = Space.S.dp))
    },
) {
    val colors = LocalPlatformColors.current
    var line by rememberSaveable { mutableFloatStateOf(1f) }
    var moved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!moved) {
            kotlinx.coroutines.delay(350)
            line = 0.5f
        }
    }
    // It opens once by itself. After that it stays under the finger.
    val shown by animateFloatAsState(line, tween(if (moved) 0 else MotionMillis.INK_IN * 2), label = "line")
    Scrolling {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(280.dp).clip(MaterialTheme.shapes.large)
                .semantics {
                    contentDescription = "Before and after"
                    progressBarRangeInfo = ProgressBarRangeInfo(line, 0f..1f)
                    setProgress {
                        moved = true
                        line = it.coerceIn(0f, 1f)
                        true
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures {
                        moved = true
                        line = (it.x / size.width).coerceIn(0f, 1f)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        moved = true
                        line = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                },
        ) {
            after()
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    clipRect(right = size.width * shown) { this@drawWithContent.drawContent() }
                },
            ) { before() }
            Box(Modifier.offset(x = maxWidth * shown - 1.5.dp).width(3.dp).fillMaxHeight().background(colors.ink))
            Box(
                Modifier.offset(x = maxWidth * shown - 18.dp).align(Alignment.CenterStart).size(36.dp).background(
                    colors.ink,
                    CircleShape,
                ),
                Alignment.Center,
            ) {
                Box(Modifier.size(12.dp).background(colors.sheet, CircleShape))
            }
        }
        Row(Modifier.padding(top = Space.S.dp)) {
            Support("Before", Modifier.weight(1f))
            Support("After")
        }
        Heading(title, Modifier.padding(top = Space.L.dp), MaterialTheme.typography.headlineLarge)
        Text(why, Modifier.padding(top = Space.XS.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Support(
            "People who have it keep everything they saved. You can go back to the version before.",
            Modifier.padding(top = Space.L.dp),
        )
    }
}

/** @param name the name others see, or empty if the person has not chosen one. */
data class ShareState(val app: String, val reach: Reach, val name: String, val done: Boolean, val lead: String? = null)

class ShareActions(
    val back: () -> Unit,
    val done: () -> Unit = back,
    /** Goes on without sharing. Only where the person didn't ask to share. */
    val keep: (() -> Unit)? = null,
    val send: (Reach, String) -> Unit,
)

/** What goes and what stays is always on the screen before anything is shared. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareScreen(state: ShareState, actions: ShareActions, art: @Composable () -> Unit) {
    var reach by rememberSaveable {
        mutableStateOf(
            if (state.lead != null || state.reach == Reach.DISCOVER || state.reach == Reach.CHECKING) Reach.DISCOVER
            else Reach.LINK,
        )
    }
    var name by rememberSaveable { mutableStateOf(state.name) }
    val needsName = reach == Reach.DISCOVER && state.name.isEmpty()
    Frame(
        "Share ${state.app}",
        actions.back,
        bottom = {
            if (state.done) MainButton("Done", actions.done)
            else {
                MainButton(
                    if (reach == Reach.LINK) "Make a link" else "Add to Playground",
                    { actions.send(reach, name.trim()) },
                    enabled = !needsName || name.isNotBlank(),
                )
                // The keyboard needs the room.
                if (!WindowInsets.isImeVisible) actions.keep?.let {
                    QuietButton("Keep it private", it, Modifier.padding(top = Space.S.dp))
                }
            }
        },
    ) {
        Scrolling {
            if (!state.done) state.lead?.let {
                Heading(it, Modifier.padding(bottom = Space.L.dp), MaterialTheme.typography.headlineLarge)
            }
            Picture(Modifier.height(if (state.lead == null) 180.dp else 120.dp), art)
            if (state.done) {
                Heading(
                    if (reach == Reach.LINK) "Your link is ready" else "We're checking it now",
                    Modifier.padding(top = Space.XL.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    MaterialTheme.typography.headlineLarge,
                )
                Text(
                    if (reach == Reach.LINK) "Whoever opens it can try ${state.app} and keep their own copy."
                    else "We check that it's safe and honest. Then it's in the Playground.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Scrolling
            }
            Column(Modifier.padding(top = Space.L.dp).selectableGroup(), Arrangement.spacedBy(Space.S.dp)) {
                val link = @Composable {
                    Option("A link", "For friends. Only people with the link find it.", reach == Reach.LINK) {
                        reach = Reach.LINK
                    }
                }
                val everyone = @Composable {
                    Option("The Playground", "For everyone. We check it first.", reach == Reach.DISCOVER) {
                        reach = Reach.DISCOVER
                    }
                }
                if (state.lead != null) {
                    everyone()
                    link()
                } else {
                    link()
                    everyone()
                }
            }
            AnimatedVisibility(needsName) {
                Column(Modifier.padding(top = Space.L.dp)) {
                    Heading("Choose the name others see", style = MaterialTheme.typography.titleSmall)
                    val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
                    Surface(
                        Modifier.padding(top = Space.S.dp).fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        BasicTextField(
                            name,
                            { name = it },
                            Modifier.padding(Space.L.dp).semantics { contentDescription = "The name others see" },
                            textStyle = style,
                            singleLine = true,
                            cursorBrush = SolidColor(style.color),
                        )
                    }
                    Support("This makes your account, so people know who made it.", Modifier.padding(top = Space.S.dp))
                }
            }
            Goes("Goes with it", if (reach == Reach.DISCOVER) "The app, and the name you go by." else "The app.")
            Goes("Stays with you", "Everything you saved in it.")
            Goes("What others can do", "Use it and remix their own copy. You stay named as the maker.")
        }
    }
}

@Composable
private fun Goes(title: String, text: String) = Column(Modifier.padding(top = Space.L.dp)) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Option(title: String, line: String, on: Boolean, onPick: () -> Unit) {
    val colors = LocalPlatformColors.current
    val ground by animateColorAsState(if (on) colors.ink else colors.sheet, Motion.tap(), label = "ground")
    val ink by animateColorAsState(if (on) colors.sheet else colors.ink, Motion.tap(), label = "ink")
    Surface(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).selectable(
            on,
            role = Role.RadioButton,
            onClick = onPick,
        ),
        shape = MaterialTheme.shapes.large,
        color = ground,
        contentColor = ink,
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = Space.L.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(line, style = MaterialTheme.typography.bodySmall)
        }
    }
}
