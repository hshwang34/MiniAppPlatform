package dev.miniapp.studio

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.IconAction
import dev.miniapp.design.Support
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors
import dev.miniapp.screens.SmallButton

/** Asks for the microphone only now, when the reason is clear. */
@Composable
internal fun DictateButton(dictation: Dictation, onWords: (String) -> Unit) {
    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (allowed) dictation.start(onWords) else dictation.refused()
    }
    IconAction(R.drawable.ic_studio_mic, "Dictate") {
        // Without a speech service there is no reason to ask. Starting then says so.
        if (dictation.service == null || dictation.allowed) dictation.start(onWords)
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}

/** Words that can still change are blue, and so is Stop, because it makes them real. */
@Composable
internal fun Listening(state: DictationState.Listening, before: String, service: SpeechService?, onStop: () -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(state.words, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 160.dp)
                .background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.medium)
                .verticalScroll(scroll).padding(16.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            if (before.isNotBlank()) Text(before, color = MaterialTheme.colorScheme.onSurface)
            Text(
                state.words.ifEmpty { if (state.finishing) "Finishing" else "Listening" },
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        Support(
            if (service == SpeechService.ON_DEVICE) "Your voice stays on this phone."
            else "This phone's speech service may send your voice to the company that makes it.",
        )
        WideButton(
            if (state.finishing) "Finish now" else "Stop dictating",
            onStop,
            Modifier,
            enabled = true,
            buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary),
        )
    }
}

@Composable
internal fun DictationTrouble(kind: DictationProblem, onDismiss: () -> Unit) = Row(
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
) {
    val context = LocalContext.current
    Support(
        when (kind) {
            DictationProblem.NO_SERVICE -> "This phone has no speech service, so please type instead."
            DictationProblem.REFUSED ->
                "The microphone isn't allowed for this app. You can type, or allow it in the phone's settings."
            DictationProblem.NO_WORDS -> "No words were heard. Try again, or type."
            DictationProblem.BUSY -> "The phone's speech service is busy. Try again in a moment, or type."
            DictationProblem.NO_LANGUAGE ->
                "The phone's speech service can't understand your phone's language yet. Please type instead."
            DictationProblem.FAILED -> "Dictation stopped working. Try again, or type."
        },
        Modifier.weight(1f),
    )
    if (kind == DictationProblem.REFUSED) SmallButton("Settings", onClick = {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        } catch (_: ActivityNotFoundException) {
            // Nothing to open. The sentence still says where to look.
        }
        onDismiss()
    }) else SmallButton("Dismiss", onDismiss)
}
