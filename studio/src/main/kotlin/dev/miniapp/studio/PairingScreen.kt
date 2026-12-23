package dev.miniapp.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import dev.miniapp.design.QuietButton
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

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding()) {
            TopBar("Your computer", demo = false, onBack)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ).padding(16.dp),
                Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    Arrangement.spacedBy(8.dp),
                ) {
                    Heading(state.step.title)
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
                if (state.hasToken || state.step == PairingStep.NOT_FORGOTTEN) {
                    QuietButton("Unpair this phone", pairing::unpair)
                    Support("Your apps and conversations stay on this phone. To go on with them, pair it again.")
                }
            }
        }
    }
}

private val PairingStep.title
    get() = when (this) {
        PairingStep.NOT_PAIRED -> "Connect your computer"
        PairingStep.TYPO -> "Check the code"
        PairingStep.CHECKING -> "Checking your computer"
        PairingStep.PAIRED -> "Paired"
        PairingStep.WRONG_CODE -> "That's a different code"
        PairingStep.NOT_FOUND -> "Can't find your computer"
        PairingStep.SOMETHING_ELSE -> "That isn't the builder"
        PairingStep.NEW_CODE -> "Pair your computer again"
        PairingStep.NOT_KEPT -> "The code wasn't saved"
        PairingStep.NOT_FORGOTTEN -> "The code is still on this phone"
    }

/** What it means, and what to do now. */
private val PairingStep.advice
    get() = when (this) {
        PairingStep.NOT_PAIRED ->
            "Your apps are made by a builder on your own computer. Start it there. It shows a pairing code. Enter it here."
        PairingStep.TYPO -> "There is a typing mistake in it. It has 9 groups of 3 characters. Compare it with the code on your computer."
        PairingStep.CHECKING -> "It has to prove that it knows the code before this phone sends it anything."
        PairingStep.PAIRED -> "Studio can make apps with your computer. It checks your computer again each time it connects."
        PairingStep.WRONG_CODE ->
            "The builder on your computer uses another one. Enter the code that it shows now. The one you entered was not sent."
        PairingStep.NOT_FOUND ->
            "Check that the builder is running and that this phone is connected to your computer. Then try again."
        PairingStep.SOMETHING_ELSE ->
            "Something else answered, so your code was not sent. Update the builder on your computer and start it again. " +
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
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                .padding(16.dp),
            Alignment.CenterStart,
        ) {
            if (code.text.isEmpty()) Text("Pairing code", color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
        }
    },
)

private const val MAX_CODE = 200
