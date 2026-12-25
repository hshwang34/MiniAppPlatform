package dev.miniapp.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.miniapp.core.visibleText
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton

/** What the panel can do besides talking. */
interface PanelActions {
    fun type(text: String)
    fun close()
    fun retry()
    fun openSetUp()
    fun openPlatform()

    /** Where the person says what the assistant may do with each app. */
    fun openAccess()
}

/**
 * The whole panel, at the bottom of the screen.
 *
 * @param opened goes up each time the panel opens.
 */
@Composable
internal fun PanelSheet(
    state: PanelState,
    actions: PanelActions,
    modifier: Modifier = Modifier,
    opened: Int = 1,
    notice: @Composable () -> Unit = {},
) = Surface(
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StageLine(state, Modifier.weight(1f))
            IconButton(onClick = actions::close, Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_close), "Close")
            }
        }
        // Measured after everything below it, so the text box always has its full height. In here the notice comes
        // first, and the conversation gets what is left. Only a notice with very large text scrolls.
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.words.isNotEmpty()) Said(state.words, Modifier.weight(1f, fill = false))
            Box(Modifier.verticalScroll(rememberScrollState())) { notice() }
        }
        val problem = state.problem
        if (problem != null) {
            ProblemHelp(problem, actions)
        } else {
            if (state.hears && !state.microphone) MicrophoneOff(actions)
            Composer(enabled = state.stage != Stage.CONNECTING, typedOnly = !state.hears, opened, onSend = actions::type)
        }
    }
}

internal fun stageName(stage: Stage, problem: Problem?, listens: Boolean = true, hears: Boolean = true): String = when (stage) {
    Stage.CONNECTING -> "Connecting"
    Stage.LOADING -> "Getting ready"
    Stage.LISTENING -> if (listens) "Listening" else "What can I do?"
    Stage.THINKING -> "Thinking"
    Stage.SPEAKING -> if (hears) "Speaking" else "Answering"
    Stage.DONE -> "Done"
    Stage.FAILED -> "That didn't work"
    Stage.STOPPED -> when (problem) {
        Problem.LOCKED -> "Unlock your phone first"
        Problem.NOT_SET_UP -> "Almost ready"
        Problem.NO_MODEL -> "I can't answer on this phone yet"
        Problem.PLATFORM_MISSING -> "MiniApps didn't answer"
        Problem.OTHER_PLATFORM -> "I can't use this MiniApps app"
        Problem.OUTDATED -> "One app needs an update"
        Problem.NO_APPS -> "No mini-app allows me yet"
        Problem.NO_CONNECTION -> "No connection"
        Problem.CONNECTION_LOST, null -> "Connection lost"
    }
}

internal fun whoAnswers(who: WhoAnswers?): String? = when (who) {
    WhoAnswers.PHONE -> "On this phone"
    WhoAnswers.COMPUTER -> "On your computer"
    null -> null
}

@Composable
private fun StageLine(state: PanelState, modifier: Modifier) = Row(
    modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; heading() },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    val listens = state.hears && state.microphone
    StageMark(state.stage, state.problem, listens)
    Column {
        Text(
            stageName(state.stage, state.problem, listens, state.hears),
            Modifier.testTag("stage"), style = MaterialTheme.typography.titleLarge,
        )
        whoAnswers(state.who)?.let {
            Text(it, Modifier.testTag("who"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A different drawing for each stage. The movement stops when the phone's animations are turned off. */
@Composable
private fun StageMark(stage: Stage, problem: Problem?, microphone: Boolean = true) {
    val ink = MaterialTheme.colorScheme.onSurface
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val moving = when (stage) {
        Stage.CONNECTING, Stage.LOADING, Stage.THINKING, Stage.SPEAKING -> true
        Stage.LISTENING -> microphone
        Stage.DONE, Stage.FAILED, Stage.STOPPED -> false
    }
    val beat = if (moving) {
        rememberInfiniteTransition("stage").animateFloat(
            0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), "beat",
        ).value
    } else {
        0.5f
    }
    Canvas(Modifier.size(28.dp)) {
        val line = 2.dp.toPx()
        fun bar(at: Float, height: Float, width: Float) = drawLine(
            ink, Offset(size.width * at, size.height * (0.5f - height / 2)),
            Offset(size.width * at, size.height * (0.5f + height / 2)), width,
        )
        when (stage) {
            // Thin bars take sound in, thick ones give it out.
            Stage.LISTENING -> if (microphone) {
                listOf(0.3f, 0.55f, 0.8f, 0.55f, 0.3f).forEachIndexed { i, h -> bar(0.1f + i * 0.2f, h * (0.6f + 0.4f * beat), line) }
            } else {
                bar(0.5f, 0.7f, line)
            }
            Stage.SPEAKING -> listOf(0.5f, 0.9f, 0.6f).forEachIndexed { i, h ->
                bar(0.2f + i * 0.3f, h * if (i == 1) 1f - 0.5f * beat else 0.5f + 0.5f * beat, line * 2.5f)
            }
            Stage.THINKING, Stage.CONNECTING, Stage.LOADING -> squares(soft, stage, beat, line)
            Stage.DONE -> {
                drawLine(ink, Offset(size.width * 0.12f, center.y), Offset(size.width * 0.4f, size.height * 0.78f), line)
                drawLine(ink, Offset(size.width * 0.4f, size.height * 0.78f), Offset(size.width * 0.9f, size.height * 0.22f), line)
            }
            Stage.FAILED -> {
                drawCircle(ink, size.width * 0.4f, style = Stroke(line))
                bar(0.5f, 0.35f, line)
            }
            Stage.STOPPED -> if (problem == Problem.NO_CONNECTION || problem == Problem.CONNECTION_LOST) {
                drawLine(ink, Offset(0f, center.y), Offset(size.width * 0.35f, center.y), line)
                drawLine(ink, Offset(size.width * 0.65f, center.y), Offset(size.width, center.y), line)
                drawLine(ink, Offset(size.width * 0.42f, size.height * 0.7f), Offset(size.width * 0.58f, size.height * 0.3f), line)
            } else {
                drawCircle(ink, size.width * 0.4f, style = Stroke(line))
                bar(0.5f, 0.35f, line)
            }
        }
    }
}

/** Three squares. While connecting they are empty. */
private fun DrawScope.squares(color: Color, stage: Stage, beat: Float, line: Float) {
    val side = size.width * 0.2f
    repeat(3) { i ->
        val on = 1f - kotlin.math.abs(beat * 2 - i) * 0.4f
        drawRect(
            color.copy(alpha = on.coerceIn(0.25f, 1f)),
            Offset(size.width * (0.05f + i * 0.35f), center.y - side / 2), Size(side, side),
            style = if (stage == Stage.THINKING) androidx.compose.ui.graphics.drawscope.Fill else Stroke(line),
        )
    }
}

@Composable
private fun Said(words: List<Words>, modifier: Modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(words, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Column(
        modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (one in words) {
            if (one.mine) Mine(one) else Answer(one.text)
        }
    }
}

@Composable
private fun Answer(text: String) {
    val (lines, more) = remember(text) { answerLines(text) }
    Column {
        Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodyLarge)
        if (more) Text("The answer is longer than this.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * An answer can hold words that an app saved. So nothing in it is hidden or moves the text around it, and it can't
 * push everything else away.
 *
 * @return the lines to show, and whether something was left out.
 */
internal fun answerLines(text: String): Pair<List<String>, Boolean> {
    val whole = text.trim()
    val lines = whole.take(MAX_ANSWER).trimEnd { it.isHighSurrogate() }.replace("\r\n", "\n").replace('\t', ' ').split('\n')
    return lines.take(MAX_ANSWER_LINES).map { visibleText(it.trimEnd()) } to (whole.length > MAX_ANSWER || lines.size > MAX_ANSWER_LINES)
}

internal const val MAX_ANSWER_LINES = 40
internal const val MAX_ANSWER = 4_000

/** Blue while the words can still change. */
@Composable
private fun Mine(words: Words) = Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
    val look = LocalPlatformColors.current
    Text(
        words.text,
        Modifier.widthIn(max = 300.dp)
            .background(if (words.settled) look.sheetInset else look.draftFill, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        color = if (words.settled) look.ink else look.onDraft,
    )
}

@Composable
private fun MicrophoneOff(actions: PanelActions) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
        "The microphone is off. You can type.", Modifier.weight(1f),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = actions::openSetUp, Modifier.heightIn(min = 48.dp)) { Text("Turn on") }
}

@Composable
private fun ProblemHelp(problem: Problem, actions: PanelActions) {
    val (text, button, action) = when (problem) {
        Problem.LOCKED -> Triple("I can't read or save anything while the phone is locked.", null) {}
        Problem.NOT_SET_UP -> Triple("Choose who answers: this phone or your computer.", "Set up", actions::openSetUp)
        Problem.NO_MODEL -> Triple("This phone can't answer yet, because its model is missing or damaged. Your computer can answer for now.", "Choose who answers", actions::openSetUp)
        Problem.PLATFORM_MISSING -> Triple("I need the MiniApps app on this phone.", "Try again", actions::retry)
        Problem.OTHER_PLATFORM -> Triple("It comes from someone else, so I won't connect to it.", null) {}
        Problem.OUTDATED -> Triple("Update MiniApps and MiniApps Assistant to the same version.", "Open MiniApps", actions::openPlatform)
        Problem.NO_APPS -> Triple("I can't use any of your apps yet. Choose what I may read and change.", "Choose access", actions::openAccess)
        Problem.NO_CONNECTION -> Triple("I can't reach your computer. Check that the assistant is running there and that you are online.", "Try again", actions::retry)
        Problem.CONNECTION_LOST -> Triple("I lost the connection to your computer. Nothing changes by itself.", "Try again", actions::retry)
    }
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (button != null) MainButton(button, action)
}

@Composable
private fun Composer(enabled: Boolean, typedOnly: Boolean, opened: Int, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Typing is all there is, so it can start at once, even while still connecting.
    // Android keeps the panel between two openings, so each opening counts. Without the window's focus, the keyboard
    // would not come and the words would go to the app behind.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(typedOnly, opened, focused) {
        if (typedOnly && focused) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    fun send() {
        if (text.isBlank() || !enabled) return
        onSend(text)
        text = ""
    }
    Row(
        Modifier.fillMaxWidth().border(1.5.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            text, { text = it },
            // Enter on a keyboard with real keys.
            Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent {
                (it.key == Key.Enter && !it.isShiftPressed).also { enter -> if (enter && it.type == KeyEventType.KeyDown) send() }
            }.padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { contentDescription = "Type to the assistant" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            maxLines = 4,
            decorationBox = { field ->
                if (text.isEmpty()) Text(if (typedOnly) "Type a message" else "Or type", color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            },
        )
        IconButton(onClick = ::send, Modifier.size(56.dp), enabled = enabled && text.isNotBlank()) {
            Icon(painterResource(R.drawable.ic_send), "Send")
        }
    }
}
