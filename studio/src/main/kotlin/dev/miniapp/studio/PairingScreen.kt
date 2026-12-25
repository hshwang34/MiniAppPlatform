package dev.miniapp.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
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

    Frame("Your computer", onBack) {
        Scrolling {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.L.dp)) {
                Column(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    Arrangement.spacedBy(Space.S.dp),
                ) {
                    Heading(state.step.title, style = MaterialTheme.typography.headlineLarge)
                    Text(state.step.advice)
                }
                if (state.step == PairingStep.NOT_PAIRED || state.step == PairingStep.NOT_FOUND) HowToConnect()
                if (state.needsCode && state.step != PairingStep.NOT_FORGOTTEN) {
                    CodeField(code)
                    MainButton("Connect", { pairing.enter(code.text.toString()) }, enabled = !checking && code.text.isNotBlank())
                } else if (state.step == PairingStep.NOT_FOUND || state.step == PairingStep.SOMETHING_ELSE) {
                    MainButton("Try again", pairing::check)
                }
                // Something else may have answered for a while, so the code can still be the right one.
                if (state.needsCode && state.hasToken) QuietButton("Try again", pairing::check)
                if (state.hasToken || state.step == PairingStep.NOT_FORGOTTEN) {
                    QuietButton("Unpair this phone", pairing::unpair)
                    Support("Your apps and conversations stay on this phone. To go on with them, pair it again.")
                }
            }
        }
    }
}

/** Today this takes the source code, a terminal and a cable, so this says so. The builder's README has the details. */
internal val CONNECTING = listOf(
    "Only the first time: on your computer, open the builder folder of MiniApps in a terminal and run “npm run setup”. The computer needs Google Chrome and Node 24.16 or later.",
    "Only if you have no signing key yet: in the same folder, run “node ../tools/keygen.mjs”. Then build MiniApps again and install it on this phone, so that the phone accepts the apps that your computer makes.",
    "In the same folder, run “npm run serve” and leave it running. It shows the pairing code.",
    "Connect this phone to the computer with a USB cable.",
    "On this phone, turn on USB debugging. It is in Android's Settings, under Developer options. Allow your computer when the phone asks.",
    "In a second terminal, run “adb reverse tcp:8737 tcp:8737”. Do it again each time you connect the cable.",
)

@Composable
private fun HowToConnect() = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.M.dp)) {
    CONNECTING.forEachIndexed { i, step ->
        Row(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(Space.M.dp)) {
            Text("${i + 1}", style = MaterialTheme.typography.titleSmall)
            Text(step)
        }
    }
    Support("“npm run serve” is for trying this out. It costs nothing, but it makes only a prepared app: a run planner if you ask for runs or weather, and else a shelf of books. To make what you describe, your computer needs an AI key, and each app costs money. The README in the builder folder explains how.")
    Support("USB debugging lets that computer control this phone. Turn it off again when you don't need it.")
}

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
            "Your own computer makes the apps. Connect it once, and enter the pairing code that it shows."
        PairingStep.TYPO -> "There is a typing mistake in it. It has 9 groups of 3 characters. Compare it with the code on your computer."
        PairingStep.CHECKING -> "It has to prove that it knows the code before this phone sends it anything."
        PairingStep.PAIRED -> "Studio can make apps with your computer. It checks your computer again each time it connects."
        PairingStep.WRONG_CODE ->
            "Your computer uses another one. Enter the code that it shows now. The one you entered was not sent."
        PairingStep.NOT_FOUND ->
            "Nothing answers yet. Go through these steps, then try again."
        PairingStep.SOMETHING_ELSE ->
            "Something else answered, so your code was not sent. Update MiniApps on your computer and start it again. " +
                "If this stays, another app on this phone may be in the way."
        PairingStep.NEW_CODE ->
            "What answers now isn't the computer that this phone was paired with, or it has made a new code. " +
                "Enter the code that your computer shows now. Nothing you made or sent is lost."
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
