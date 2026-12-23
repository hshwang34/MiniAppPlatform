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
    val typed: String = "",
    val dictated: String? = null,
    /** A picture that goes with the words. */
    val photo: Boolean = false,
)

class ChatActions(
    val type: (String) -> Unit,
    val dictate: () -> Unit,
    val stopDictating: () -> Unit,
    val send: () -> Unit,
    val photo: () -> Unit,
)

@Composable
internal fun Composer(state: ChatState, actions: ChatActions, hint: String) {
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
                        hint,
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
                    Round(R.drawable.ic_photo, if (state.photo) "Remove the photo" else "Add a photo", false, actions.photo)
                    if (state.photo) Support("1 photo")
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
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 280.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        ) { Box(Modifier.heightIn(max = 164.dp)) { art() } }
        Heading("Assistant", Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp))
        AccessSwitch("Can read what you saved", null, canRead, onRead)
        AccessSwitch("Can make changes", "They save at once. You can undo the last one.", canChange, onChange)
    }
}

@Composable
internal fun AccessSwitch(text: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 64.dp),
    Arrangement.spacedBy(Space.L.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(text)
        if (detail != null) Support(detail)
    }
    Switch(on, null)
}
