package dev.miniapp.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support

data class ChatLine(val text: String, val mine: Boolean)

/** @param dictated words that are not settled yet, or null while the microphone is off. */
data class ChatState(
    val lines: List<ChatLine> = emptyList(),
    val choices: List<String> = emptyList(),
    val typed: String = "",
    val dictated: String? = null,
)

class ChatActions(
    val back: () -> Unit,
    val type: (String) -> Unit,
    val dictate: () -> Unit,
    val stopDictating: () -> Unit,
    val send: () -> Unit,
    val choose: (String) -> Unit,
)

@Composable
fun MakeScreen(
    state: ChatState,
    actions: ChatActions,
    gallery: List<GalleryApp>,
    onPick: (String) -> Unit,
    art: @Composable (String) -> Unit,
) = Frame("New app", actions.back) {
    if (state.lines.isEmpty()) {
        // The box stays in reach while the gallery scrolls.
        Heading(
            "What do you want to make?", Modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            MaterialTheme.typography.headlineLarge,
        )
        Composer(state, actions)
        if (state.typed.isEmpty() && state.dictated == null) Gallery(gallery, onPick, art)
        return@Frame
    }
    val scroll = rememberScrollState()
    LaunchedEffect(state.lines.size, state.choices.size) { scroll.animateScrollTo(scroll.maxValue) }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(Space.L.dp),
        Arrangement.spacedBy(Space.M.dp),
    ) {
        for (line in state.lines) {
            if (line.mine) Surface(
                Modifier.align(Alignment.End).padding(start = Space.XXL.dp),
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) { Text(line.text, Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp)) }
            else Text(line.text, Modifier.padding(end = Space.XL.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            for (choice in state.choices) SmallButton(choice, { actions.choose(choice) })
        }
    }
    Composer(state, actions)
}

@Composable
private fun Composer(state: ChatState, actions: ChatActions) {
    val colors = LocalPlatformColors.current
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.ink)
    Surface(Modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = colors.sheet) {
        Column(Modifier.padding(Space.S.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = Size.TOUCH.dp, max = 160.dp).padding(horizontal = Space.S.dp, vertical = Space.S.dp)) {
                if (state.dictated != null) Text(
                    buildAnnotatedString {
                        append(state.typed)
                        if (state.typed.isNotEmpty()) append(' ')
                        withStyle(SpanStyle(colors.onDraft, background = colors.draftFill)) { append(state.dictated) }
                    },
                    style = style,
                ) else {
                    if (state.typed.isEmpty()) Text(
                        if (state.lines.isEmpty()) "An app that…" else "Reply or change something",
                        style = style, color = colors.inkSoft,
                    )
                    BasicTextField(
                        state.typed, actions.type,
                        Modifier.fillMaxWidth().semantics { contentDescription = "Describe your app" },
                        textStyle = style, cursorBrush = SolidColor(colors.ink),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.dictated == null) {
                    Round(R.drawable.ic_mic, "Dictate", false, actions.dictate)
                    Spacer(Modifier.weight(1f))
                    Round(R.drawable.ic_send, "Send", true, actions.send)
                } else Surface(
                    actions.stopDictating, Modifier.fillMaxWidth().heightIn(min = Size.TOUCH.dp),
                    shape = MaterialTheme.shapes.medium, color = colors.draftFill, contentColor = colors.onDraft,
                ) {
                    Row(Modifier.padding(horizontal = Space.L.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Stop", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(Size.ICON.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Round(icon: Int, label: String, main: Boolean, onClick: () -> Unit) {
    val colors = LocalPlatformColors.current
    Surface(
        onClick, Modifier.size(Size.TOUCH.dp).semantics { contentDescription = label },
        shape = MaterialTheme.shapes.medium,
        color = if (main) colors.ink else colors.sheet, contentColor = if (main) colors.sheet else colors.ink,
    ) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(Size.ICON.dp)) } }
}

/** @param why one honest trade-off. */
data class LayoutDraft(val name: String, val why: String)

@Composable
fun LayoutsScreen(
    drafts: List<LayoutDraft>,
    onBack: () -> Unit,
    onUse: (Int) -> Unit,
    onAskAgain: () -> Unit,
    art: @Composable (Int) -> Unit,
) {
    val pager = rememberPagerState { drafts.size }
    Frame(
        "Pick a layout", onBack,
        bottom = {
            MainButton("Use this layout", { onUse(pager.currentPage) })
            QuietButton("Ask for something else", onAskAgain, Modifier.padding(top = Space.S.dp))
        },
    ) {
        HorizontalPager(
            pager, Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 52.dp), pageSpacing = 30.dp,
        ) { page ->
            Box(
                Modifier.fillMaxSize().padding(vertical = Space.L.dp).draftFrame()
                    .semantics { contentDescription = "Draft ${page + 1} of ${drafts.size}, ${drafts[page].name}" },
            ) { art(page) }
        }
        val draft = drafts[pager.currentPage]
        Column(Modifier.padding(Space.L.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Heading(draft.name)
            Text(draft.why, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

data class Fix(val name: String, val why: String)

/** @param fixes ways to go on after [title], which says what is wrong. */
data class BuildProblem(val title: String, val detail: String, val fixes: List<Fix>)

data class BuildState(val name: String, val checks: List<String>, val passed: Int, val problem: BuildProblem? = null, val fix: Int = 0)

/** Counts only checks that have passed. It never shows a made-up percentage. */
@Composable
fun BuildScreen(
    state: BuildState,
    onBack: () -> Unit,
    onStop: () -> Unit,
    onChooseFix: (Int) -> Unit,
    onFix: () -> Unit,
    art: @Composable () -> Unit,
) = Frame(
    state.name, onBack,
    bottom = {
        if (state.problem != null) MainButton("Fix it this way", onFix) else {
            Support("You can leave this screen. We'll tell you when it's ready.", Modifier.padding(bottom = Space.S.dp))
            QuietButton("Stop", onStop)
        }
    },
) {
    val colors = LocalPlatformColors.current
    Scrolling {
        Box(Modifier.align(Alignment.CenterHorizontally).padding(Space.M.dp).size(220.dp, 180.dp).background(colors.sheet).draftFrame()) { art() }
        val problem = state.problem
        if (problem != null) {
            Heading(problem.title, Modifier.padding(top = Space.L.dp), MaterialTheme.typography.headlineSmall)
            Text(problem.detail, Modifier.padding(top = Space.XS.dp, bottom = Space.M.dp))
            problem.fixes.forEachIndexed { i, fix ->
                Surface(
                    Modifier.fillMaxWidth().padding(bottom = Space.S.dp).clip(MaterialTheme.shapes.large)
                        .selectable(i == state.fix, role = Role.RadioButton) { onChooseFix(i) },
                    shape = MaterialTheme.shapes.large, color = colors.sheet,
                    border = BorderStroke(if (i == state.fix) 2.5.dp else 1.dp, if (i == state.fix) colors.ink else colors.line),
                ) {
                    Column(Modifier.padding(Space.L.dp)) {
                        Text(fix.name, style = MaterialTheme.typography.titleSmall)
                        Support(fix.why)
                    }
                }
            }
        } else {
            Heading(
                if (state.passed == state.checks.size) "Your app is ready" else "Making your app, ${state.passed + 1} of ${state.checks.size}",
                Modifier.padding(vertical = Space.M.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            state.checks.forEachIndexed { i, check ->
                Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(Size.ICON.dp), Alignment.Center) {
                        if (i < state.passed) Icon(painterResource(R.drawable.ic_check), "Done")
                        else Box(
                            Modifier.size(14.dp).background(if (i == state.passed) colors.draftFill else colors.board)
                                .border(1.75.dp, if (i == state.passed) colors.draftText else colors.inkSoft),
                        )
                    }
                    Text(
                        check,
                        color = if (i < state.passed) colors.ink else if (i == state.passed) colors.draftText else colors.inkSoft,
                        fontWeight = if (i == state.passed) FontWeight.SemiBold else null,
                    )
                }
            }
        }
    }
}

/** An app that was just made, or the access settings of one that is already here. */
@Composable
fun AccessScreen(
    name: String,
    justMade: Boolean,
    canRead: Boolean,
    canChange: Boolean,
    onRead: (Boolean) -> Unit,
    onChange: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onBack: () -> Unit,
    art: @Composable () -> Unit,
) = Frame(name, onBack, bottom = { MainButton("Open $name", onOpen) }) {
    Scrolling {
        Surface(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 280.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        ) { Box(Modifier.heightIn(max = 164.dp)) { art() } }
        if (justMade) {
            Heading("It's ready", Modifier.padding(top = Space.XL.dp), MaterialTheme.typography.headlineLarge)
            Text("What you save in it stays on this phone.")
        }
        Heading("Assistant", Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp))
        AccessSwitch("Can read what you saved", null, canRead, onRead)
        AccessSwitch("Can make changes", "They save at once. You can undo the last one.", canChange, onChange)
    }
}

@Composable
private fun AccessSwitch(text: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 64.dp),
    Arrangement.spacedBy(Space.L.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(text)
        if (detail != null) Support(detail)
    }
    Switch(on, null)
}
