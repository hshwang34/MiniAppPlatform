package dev.miniapp.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.screens.QuietButton
import dev.miniapp.screens.Frame
import dev.miniapp.screens.Scrolling
import dev.miniapp.design.Support
import kotlinx.coroutines.flow.drop

/** Joins this phone to the builder on the person's computer, says how that is going, and ends it. */
@Composable
internal fun PairingScreen(pairing: Pairing, onBack: () -> Unit) {
    // Blank for the moment that it takes to read the token.
    val state = pairing.state.collectAsStateWithLifecycle().value ?: return
    // Not saveable, because Android would write the code down outside the Keystore.
    val code = remember(pairing) { TextFieldState() }
    LaunchedEffect(pairing) { snapshotFlow { code.text.toString() }.drop(1).collect { pairing.forgetMistake() } }
    LaunchedEffect(state.needsCode) { if (!state.needsCode) code.clearText() }
    val checking = state.step == PairingStep.CHECKING
    // Closed at first: most of it is done once, and the code is what this screen is for.
    var steps by rememberSaveable { mutableStateOf(false) }

    // No title in the bar: the sentence below is the title, and names the computer itself.
    Frame("", onBack) {
        Scrolling {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.L.dp)) {
                Column(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    Arrangement.spacedBy(Space.S.dp),
                ) {
                    Heading(state.step.title, style = MaterialTheme.typography.headlineLarge)
                    Text(state.step.advice)
                }
                if (state.needsCode && state.step != PairingStep.NOT_FORGOTTEN) {
                    CodeField(code)
                    MainButton("Connect", { pairing.enter(code.text.toString()) }, enabled = !checking && code.text.isNotBlank())
                } else if (state.step == PairingStep.NOT_FOUND || state.step == PairingStep.SOMETHING_ELSE) {
                    MainButton("Try again", pairing::check)
                }
                // Something else may have answered for a while, so the code can still be the right one.
                if (state.needsCode && state.hasToken) QuietButton("Try again", pairing::check)
                // One place in the column, so that the closed steps leave no gap behind.
                if (state.step == PairingStep.NOT_PAIRED || state.step == PairingStep.NOT_FOUND) Column {
                    QuietButton(
                        "Setup steps", { steps = !steps },
                        Modifier.semantics { stateDescription = if (steps) "Expanded" else "Collapsed" },
                    )
                    AnimatedVisibility(
                        steps,
                        enter = fadeIn(Motion.move()) + expandVertically(Motion.settle(IntSize.VisibilityThreshold)),
                        exit = fadeOut(Motion.move()) + shrinkVertically(Motion.settle(IntSize.VisibilityThreshold)),
                    ) { Box(Modifier.padding(top = Space.L.dp)) { HowToConnect() } }
                }
                if (state.hasToken || state.step == PairingStep.NOT_FORGOTTEN) {
                    QuietButton("Unpair", pairing::unpair)
                    Support("Your apps and chats stay on this phone. Pair again to go on with them.")
                }
            }
        }
    }
}

/** Today this takes the source code, a terminal and a cable, so this says so. The builder's README has the details. */
internal val CONNECTING = listOf(
    "First time only: in the MiniApps builder folder on your computer, run “npm run setup”. It needs Google Chrome and Node 24.16 or later.",
    "No signing key yet? Run “node ../tools/keygen.mjs”. Then build MiniApps again and install it here, so this phone accepts your computer's apps.",
    "Run “npm run serve” and leave it running. It shows the pairing code.",
    "Connect this phone to the computer with a USB cable.",
    "On this phone, turn on USB debugging in Settings, under Developer options. Allow your computer when asked.",
    "In a second terminal, run “adb reverse tcp:8737 tcp:8737”. Repeat it each time you plug in the cable.",
)

@Composable
private fun HowToConnect() = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.M.dp)) {
    // Every number has the same room, as wide as the widest digit at this text size, so all steps begin on one edge.
    val numbers = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
    val room = with(LocalDensity.current) { (numbers.fontSize * NUMBER_ROOM).toDp() }
    CONNECTING.forEachIndexed { i, step ->
        Row(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(Space.S.dp)) {
            Text("${i + 1}", Modifier.width(room).alignByBaseline(), style = numbers)
            Text(step, Modifier.weight(1f).alignByBaseline())
        }
    }
    Support("“npm run serve” is free and makes only a prepared app. Real apps need an AI key, and each one costs money. See the builder's README.")
    Support("USB debugging lets that computer control this phone. Turn it off when you're done.")
}

/** The room for a step's number, in parts of its text size. One digit needs about 0.6. */
private const val NUMBER_ROOM = 1f

private val PairingStep.title
    get() = when (this) {
        PairingStep.NOT_PAIRED -> "Connect your computer"
        PairingStep.TYPO -> "Check the code"
        PairingStep.CHECKING -> "Checking your computer"
        PairingStep.PAIRED -> "Paired"
        PairingStep.WRONG_CODE -> "That's a different code"
        PairingStep.NOT_FOUND -> "Can't find your computer"
        PairingStep.SOMETHING_ELSE -> "That isn't your computer"
        PairingStep.NEW_CODE -> "Pair your computer again"
        PairingStep.NOT_KEPT -> "The code wasn't saved"
        PairingStep.NOT_FORGOTTEN -> "The code is still on this phone"
    }

/** What it means, and what to do now. */
private val PairingStep.advice
    get() = when (this) {
        PairingStep.NOT_PAIRED ->
            "Run the builder on your computer, then enter the code it shows."
        PairingStep.TYPO -> "It has a typing mistake. The code is 9 groups of 3 characters."
        PairingStep.CHECKING -> "It must prove it knows the code before this phone sends it anything."
        PairingStep.PAIRED -> "Studio can make apps now. It checks your computer each time it connects."
        PairingStep.WRONG_CODE ->
            "Enter the code your computer shows now. The one you entered was not sent."
        PairingStep.NOT_FOUND ->
            "Nothing answers yet. Check the setup steps, then try again."
        PairingStep.SOMETHING_ELSE ->
            "Something else answered, so your code was not sent. Update MiniApps on your computer and restart it. " +
                "If it stays, another app on this phone may be in the way."
        PairingStep.NEW_CODE ->
            "Your computer changed, or made a new code. Enter the code it shows now. Nothing you made or sent is lost."
        PairingStep.NOT_KEPT ->
            "It was right, but this phone couldn't store it safely. Free some space, then connect again."
        PairingStep.NOT_FORGOTTEN -> "Studio has stopped using it but couldn't delete it. Unpair again."
    }

/** The code can be read while it is typed, so that it can be compared. The keyboard is told not to learn it. */
@Composable
private fun CodeField(code: TextFieldState) = BasicTextField(
    code,
    Modifier.fillMaxWidth().semantics { contentDescription = "Pairing code" },
    inputTransformation = InputTransformation.maxLengthTrim(MAX_CODE),
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
    keyboardOptions = KeyboardOptions(
        autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
    ),
    lineLimits = TextFieldLineLimits.MultiLine(1, 4),
    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
    decorator = { field ->
        Box(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                .padding(16.dp),
            Alignment.CenterStart,
        ) {
            if (code.text.isEmpty()) Text("Pairing code", color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
        }
    },
)

private const val MAX_CODE = 200
