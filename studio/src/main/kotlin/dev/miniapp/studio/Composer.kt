package dev.miniapp.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.screens.SendButton
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.WordsBox

/**
 * The box for words, speech and photos, with whatever is wrong right now above it.
 *
 * @param about what the words are about, shown in the box.
 * @param tall gives the words a line of their own.
 * @param canWrite false when nothing more can be sent. What the person has to know about the computer and this phone stays.
 * @param saysLink false where the screen says in another way whether the computer is there.
 * @param writesFirst true where writing is all there is to do. The field then has the keyboard when the screen opens, once.
 */
@Composable
internal fun Composer(
    model: StudioModel,
    dictation: Dictation,
    conversation: Conversation,
    photos: List<String>,
    scripted: Boolean,
    onPair: () -> Unit,
    hint: String,
    modifier: Modifier = Modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp),
    about: (@Composable () -> Unit)? = null,
    tall: Boolean = false,
    saysLink: Boolean = true,
    canWrite: Boolean = true,
    writesFirst: Boolean = false,
    onSend: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val focus = LocalFocusManager.current
    val adding by model.addingPhotos.collectAsStateWithLifecycle()
    val photoProblem by model.photoProblem.collectAsStateWithLifecycle()
    val hasWords = model.message.text.isNotBlank()
    val link by model.sync.link.collectAsStateWithLifecycle()
    val notice by model.sync.notice.collectAsStateWithLifecycle()
    val storageFailed by model.storageFailed.collectAsStateWithLifecycle()
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Kept when the screen turns, so that a keyboard the person closed stays closed.
    var offered by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(Space.S.dp)) {
        if (storageFailed) Support("This phone couldn't save your work. Free some space, then open this again.")
        if (saysLink && link != Link.FINE) Row(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(Space.S.dp),
            Alignment.CenterVertically,
        ) {
            Support(
                if (link == Link.LOST) "Can't reach your computer. Trying again. Nothing you sent is lost."
                else "Not paired with your computer. Nothing you sent is lost.",
                Modifier.weight(1f),
            )
            if (link == Link.LOST) SmallButton("Try now", model.sync::retryNow) else SmallButton("Pair", onPair)
        }
        notice?.let { why ->
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(Space.S.dp),
                Alignment.CenterVertically,
            ) {
                Support(why.words, Modifier.weight(1f))
                SmallButton("Dismiss", onClick = model.sync::dismissNotice)
            }
        }
        if (!canWrite) return@Column
        val dictating by dictation.state.collectAsStateWithLifecycle()
        // The microphone is never left on behind another app.
        LifecycleStartEffect(dictation) { onStopOrDispose { dictation.leave() } }
        (dictating as? DictationState.Problem)?.let { DictationTrouble(it.kind, dictation::dismissProblem) }
        (dictating as? DictationState.Listening)?.let {
            // Takes the place of the field and of Send, so that nothing unfinished can be sent.
            Listening(it, model.message.text.toString(), dictation.service, dictation::stop)
            return@Column
        }
        WordsBox(
            tall = tall || LocalDensity.current.fontScale >= LARGE_TEXT,
            above = {
                about?.invoke()
                if (photos.isNotEmpty() || adding || photoProblem != null) Column(
                    Modifier.padding(Space.S.dp),
                    Arrangement.spacedBy(Space.S.dp),
                ) {
                    DraftPhotos(model, photos, conversation.photos, adding, hasWords, scripted)
                    photoProblem?.let { Support(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            },
            first = {
                AddPhotosButton(enabled = !adding && photos.size < MAX_PHOTOS) { model.addPhotos(it, resolver) }
            },
            words = { MessageField(model, hint, it.focusRequester(field)) },
            last = {
                DictateButton(dictation, model::addWords)
                if (hasWords) SendButton(enabled = conversation.canWrite && !adding) {
                    onSend()
                    // What comes next is something to look at, and the keyboard would cover most of it.
                    focus.clearFocus()
                }
            },
        )
        // After the field is there. Not an animation, so it is the same with animations removed.
        if (writesFirst && !offered) LaunchedEffect(Unit) {
            offered = true
            field.requestFocus()
            keyboard?.show()
        }
    }
}

internal const val LARGE_TEXT = 1.5f

private val Notice.words
    get() = when (this) {
        Notice.BUSY -> "Still working. Your message is back in the field. Stop it first, or wait."
        Notice.TOO_LATE -> "That choice was already closed. Nothing changed."
        Notice.TOO_LARGE -> "Too large to send. Try fewer photos."
        Notice.TOO_MANY -> "Your computer is busy. Try again later."
        Notice.NOT_TAKEN -> "Your computer didn't take that. Nothing changed."
    }

@Composable
private fun MessageField(model: StudioModel, hint: String, modifier: Modifier) = BasicTextField(
    model.message,
    modifier.semantics { contentDescription = hint },
    inputTransformation = InputTransformation.maxLengthTrim(MAX_TEXT),
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
    // Large text needs the room for the conversation.
    lineLimits = TextFieldLineLimits.MultiLine(1, if (LocalDensity.current.fontScale >= LARGE_TEXT) 2 else 5),
    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
    decorator = { field ->
        Box(Modifier.fillMaxWidth().heightIn(min = Size.TOUCH.dp).padding(Space.M.dp), Alignment.CenterStart) {
            if (model.message.text.isEmpty()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            field()
        }
    },
)
