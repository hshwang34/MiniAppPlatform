package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * @param about the part of the drawing that was pointed at.
 * @param picked which of the pictures was chosen, if this answers a question.
 * @param shows the version that belongs to these words.
 * @param does something the app does from now on that a drawing can't show.
 */
data class ChatLine(
    val text: String,
    val mine: Boolean,
    val about: String? = null,
    val photo: ImageBitmap? = null,
    val picked: Int? = null,
    val shows: Int? = null,
    val does: String? = null,
)

/** @param dictated words that are not settled yet, or null while the microphone is off. */
data class ChatState(
    val lines: List<ChatLine> = emptyList(),
    val typed: String = "",
    val dictated: String? = null,
    /** A picture that goes with the words. */
    val photo: ImageBitmap? = null,
)

class ChatActions(
    val type: (String) -> Unit,
    val dictate: () -> Unit,
    val stopDictating: () -> Unit,
    val send: () -> Unit,
    val addPhoto: () -> Unit,
    val dropPhoto: () -> Unit,
)

private enum class Press(val icon: Int, val label: String) {
    DICTATE(R.drawable.ic_mic, "Dictate"),
    SEND(R.drawable.ic_send, "Send"),
    STOP(R.drawable.ic_stop, "Stop"),
    SETTLE(R.drawable.ic_stop, "Stop dictating"),
}

/**
 * One box for words, speech and photos. Its button is always the one thing that makes sense now.
 *
 * @param tall gives the words a line of their own.
 * @param stop stops what is being drawn, or null if nothing is.
 * @param about what the words are about, shown above them.
 */
@Composable
internal fun Composer(
    state: ChatState,
    actions: ChatActions,
    hint: String,
    modifier: Modifier = Modifier,
    tall: Boolean = false,
    stop: (() -> Unit)? = null,
    about: (@Composable () -> Unit)? = null,
) {
    val colors = LocalPlatformColors.current
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.ink)
    val press = when {
        state.dictated != null -> Press.SETTLE
        stop != null -> Press.STOP
        state.typed.isNotBlank() || state.photo != null -> Press.SEND
        else -> Press.DICTATE
    }
    WordsBox(
        modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp),
        tall,
        above = {
            about?.invoke()
            state.photo?.let { photo ->
                Box(Modifier.padding(Space.S.dp)) {
                    Image(
                        photo,
                        "Your photo",
                        Modifier.size(72.dp).clip(SmallPicture),
                        contentScale = ContentScale.Crop,
                    )
                    Surface(
                        actions.dropPhoto,
                        Modifier.align(Alignment.TopEnd).offset(12.dp, (-12).dp).semantics {
                            contentDescription = "Remove the photo"
                        },
                        shape = CircleShape,
                        color = colors.ink,
                        contentColor = colors.sheet,
                    ) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.padding(4.dp).size(16.dp))
                    }
                }
            }
        },
        first = {
            if (state.dictated == null) Round(
                R.drawable.ic_photo,
                "Add a photo",
                colors.sheet,
                colors.ink,
                onClick = actions.addPhoto,
            ) else Listening()
        },
        words = { place ->
            Box(
                place.heightIn(min = Size.TOUCH.dp, max = 160.dp).padding(
                    horizontal = if (tall) Space.M.dp else Space.XS.dp,
                    vertical = Space.M.dp,
                ),
                Alignment.CenterStart,
            ) {
                if (state.dictated != null) Text(
                    buildAnnotatedString {
                        append(state.typed)
                        if (state.typed.isNotEmpty()) append(' ')
                        withStyle(SpanStyle(colors.onDraft, background = colors.draftFill)) { append(state.dictated) }
                    },
                    Modifier.fillMaxWidth(),
                    style = style,
                ) else {
                    if (state.typed.isEmpty()) Text(
                        hint,
                        Modifier.fillMaxWidth(),
                        style = style,
                        color = colors.inkSoft,
                    )
                    BasicTextField(
                        state.typed,
                        actions.type,
                        Modifier.fillMaxWidth().semantics { contentDescription = hint },
                        textStyle = style,
                        cursorBrush = SolidColor(colors.ink),
                    )
                }
            }
        },
        last = {
            AnimatedContent(
                press,
                transitionSpec = {
                    (fadeIn(tween(MotionMillis.TAP)) + scaleIn(tween(MotionMillis.MOVE), 0.6f)) togetherWith (
                        fadeOut(
                            tween(MotionMillis.TAP),
                        ) + scaleOut(tween(MotionMillis.TAP), 0.6f)
                        )
                },
                label = "button",
            ) { now ->
                val (ground, ink) = when (now) {
                    Press.DICTATE -> colors.sheet to colors.ink;
                    Press.SETTLE -> colors.draftFill to colors.onDraft;
                    else -> colors.ink to colors.sheet
                }
                Round(now.icon, now.label, ground, ink) {
                    when (now) {
                        Press.DICTATE -> actions.dictate();
                        Press.SETTLE -> actions.stopDictating();
                        Press.STOP -> stop?.invoke();
                        Press.SEND -> actions.send()
                    }
                }
            }
        },
    )
}

/**
 * The box for a message, without what goes in it.
 *
 * @param tall gives the words a line of their own.
 * @param above what the words are about and what goes with them.
 */
@Composable
fun WordsBox(
    modifier: Modifier = Modifier,
    tall: Boolean = false,
    above: @Composable () -> Unit = {},
    first: @Composable () -> Unit,
    words: @Composable (Modifier) -> Unit,
    last: @Composable RowScope.() -> Unit,
) =
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = LocalPlatformColors.current.sheet) {
        Column(Modifier.animateContentSize(tween(MotionMillis.MOVE)).padding(Space.XS.dp)) {
            above()
            if (tall) words(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.Bottom) {
                first()
                if (tall) Spacer(Modifier.weight(1f)) else words(Modifier.weight(1f))
                last()
            }
        }
    }

/** The one button in a [WordsBox] that sends the words away. */
@Composable
fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalPlatformColors.current
    Round(
        R.drawable.ic_send,
        "Send",
        if (enabled) colors.ink else quiet(),
        if (enabled) colors.sheet else colors.inkSoft,
        enabled,
        onClick,
    )
}

/** Moves while the microphone is on. */
@Composable
private fun Listening() {
    val color = LocalPlatformColors.current.draftLine
    val time by rememberInfiniteTransition(label = "listening").animateFloat(
        0f,
        2 * PI.toFloat(),
        infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "wave",
    )
    Canvas(
        Modifier.size(Size.TOUCH.dp).padding(horizontal = 11.dp, vertical = 12.dp).semantics {
            contentDescription = "Listening"
        },
    ) {
        for (i in 0..4) {
            val high = size.height * (0.25f + 0.75f * abs(sin(time + i * 1.3f) * cos(time * 2 + i)))
            val x = size.width * i / 4
            drawLine(
                color,
                Offset(x, (size.height - high) / 2),
                Offset(x, (size.height + high) / 2),
                3.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun Round(icon: Int, label: String, ground: Color, ink: Color, enabled: Boolean = true, onClick: () -> Unit) =
    Surface(
        onClick,
        Modifier.size(Size.TOUCH.dp).semantics { contentDescription = label },
        enabled,
        shape = RoundedCornerShape(20.dp),
        color = ground,
        contentColor = ink,
    ) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(Size.ICON.dp)) } }

/** What the assistant may do in an app. */
@Composable
fun AccessScreen(
    name: String,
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
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) { Box(Modifier.heightIn(max = 240.dp)) { art() } }
        Section("What the assistant may do")
        Rows(listOf(false, true)) { change ->
            if (change) AccessSwitch(
                "Can make changes",
                "They save at once. You can undo the last one.",
                canChange,
                onChange,
            )
            else AccessSwitch("Can read what you saved", null, canRead, onRead)
        }
    }
}

@Composable
internal fun AccessSwitch(text: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
    Arrangement.spacedBy(Space.L.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(text)
        if (detail != null) Support(detail)
    }
    Switch(on, null)
}
