package dev.miniapp.studio

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.IconAction
import dev.miniapp.design.Support

/** Opens the system's photo picker, which hands over only what the person picks. No permission is needed. */
@Composable
internal fun AddPhotosButton(enabled: Boolean, onPicked: (List<Uri>) -> Unit) {
    val pick = rememberLauncherForActivityResult(PickMultipleVisualMedia(MAX_PHOTOS), onPicked)
    SwitchableIcon(R.drawable.ic_studio_photo, "Add photos", enabled) {
        pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }
}

/** The builder shows its AI no more than this from one conversation. */
private const val SEEN_PHOTOS = 4

/** The photos that go with the message, and where they go. */
@Composable
internal fun DraftPhotos(
    model: StudioModel,
    photos: List<String>,
    allPhotos: Int,
    adding: Boolean,
    hasWords: Boolean,
    scripted: Boolean,
) {
    if (photos.isEmpty() && !adding) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            photos.forEachIndexed { index, name ->
                key(name) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Loaded(name, "Photo ${index + 1}", Modifier.size(64.dp), photo = true) {
                            model.pictures.own(name)
                        }
                        IconAction(R.drawable.ic_studio_close, "Remove photo ${index + 1}") { model.removePhoto(name) }
                    }
                }
            }
        }
        Support(
            when {
                adding -> "Adding photos"
                model.isOnPhone -> "Photos stay on this phone, because this is a demo."
                scripted -> "Photos go to your computer. No AI sees them, because this is a demo."
                else ->
                    "Photos go to your computer, and from there to the AI service it uses." +
                        " They are made smaller, and the place and time are taken out."
            } + if (hasWords || adding) "" else " Write a few words to send them.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!scripted && allPhotos > SEEN_PHOTOS) {
            Support("The AI looks at the newest $SEEN_PHOTOS photos of a conversation, so it won't see the older ones.")
        }
    }
}
