package dev.miniapp.studio

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.rememberHaptics
import dev.miniapp.screens.ChoiceChip
import dev.miniapp.screens.CloserLook
import dev.miniapp.screens.DrawnPart
import dev.miniapp.screens.DrawnScreen
import dev.miniapp.screens.DrawnScreens
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.Versions
import dev.miniapp.screens.draftFrame
import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent.Draft
import dev.miniapp.studio.connection.BuilderEvent.DraftPart
import dev.miniapp.studio.connection.BuilderEvent.DraftScreen

/** What the person looks at in the drawing. Nothing here is kept with the project. */
@Stable
internal class Look(
    private var drafts: Int,
    version: String? = null,
    screen: String? = null,
    part: String? = null,
    isCloser: Boolean = false,
) {
    /** Null for the newest one, also when a newer one arrives. */
    var version by mutableStateOf(version)
    var screen by mutableStateOf(screen)
    var part by mutableStateOf(part)
    var isCloser by mutableStateOf(isCloser)

    /** A new drawing is what the person waited for, so it comes in front. */
    fun follow(drafts: Int) {
        if (drafts == this.drafts) return
        this.drafts = drafts
        version = null
        part = null
    }

    fun at(conversation: Conversation): Shown? {
        if (!conversation.showsDraft) return null
        return shown(conversation.drafts, version, screen, part)
    }

    companion object {
        val Saver = listSaver<Look, Any?>(
            { listOf(it.drafts, it.version, it.screen, it.part, it.isCloser) },
            { Look(it[0] as Int, it[1] as String?, it[2] as String?, it[3] as String?, it[4] as Boolean) },
        )
    }
}

@Composable
internal fun rememberLook(drafts: Int): Look {
    val look = rememberSaveable(saver = Look.Saver) { Look(drafts) }
    LaunchedEffect(drafts) { look.follow(drafts) }
    return look
}

/** @property number as the person counts the drawings, from 1. */
internal data class Shown(
    val draft: Draft,
    val number: Int,
    val isNewest: Boolean,
    val screen: DraftScreen?,
    val part: DraftPart?,
) {
    /** @param closer true when only this one screen is in view. */
    fun about(closer: Boolean) = About(draft.version, screen?.id.takeIf { closer || part != null }, part?.id)

    /**
     * A part is picked in the large drawing, and the next words from there are about it. Once the large drawing is
     * left without sending, or something to decide or the build has taken its place, no part is attached to the
     * message box any more.
     *
     * @param closer whether the large drawing is in view.
     */
    fun inView(closer: Boolean) = if (closer || part == null) this else copy(part = null)
}

/** Falls back to what is there, because a newer drawing may no longer have the same screens and parts. */
internal fun shown(drafts: List<Draft>, version: String?, screen: String?, part: String?): Shown? {
    val at = drafts.indexOfFirst { it.version == version }.takeIf { it >= 0 } ?: drafts.lastIndex
    val draft = drafts.getOrNull(at) ?: return null
    val open = draft.screens.find { it.id == screen } ?: draft.screens.firstOrNull()
    return Shown(draft, at + 1, at == drafts.lastIndex, open, open?.parts?.find { it.id == part })
}

/** For the shared views. A screen reader hears what a part is called, or else which one it is, and where it leads. */
private fun DraftScreen.drawn(draft: Draft) = plainLine(title).let { title ->
    DrawnScreen(
        title,
        picture.width,
        picture.height,
        parts.mapIndexed { i, part ->
            val leads =
                draft.screens.find { it.id == part.leadsTo }?.let { ". It leads to ${plainLine(it.title)}" }.orEmpty()
            DrawnPart(
                part.id,
                part.x,
                part.y,
                part.width,
                part.height,
                (part.words?.let { "$it, on $title" } ?: "Part ${i + 1} of ${parts.size} on $title") + leads,
            )
        },
    )
}

private val DraftPart.words get() = name?.let { plainLine(it, 60) }?.takeIf(String::isNotBlank)

private fun DraftScreen.inWords() = "${plainLine(title)}, drawn: ${plainLine(picture.description, 300)}"

/** All screens of the version in view, and the versions before it. */
@Composable
internal fun DraftAtTheTop(shown: Shown, drafts: List<Draft>, model: StudioModel, look: Look, typing: Boolean) {
    val link by model.sync.link.collectAsStateWithLifecycle()
    val screens = shown.draft.screens
    val fontScale = LocalDensity.current.fontScale
    if (screens.isEmpty()) Support("This drawing can't be shown.", Modifier.padding(Space.L.dp))
    else DrawnScreens(
        screens.map { it.drawn(shown.draft) },
        // The talk needs its room when the keyboard is open or the text is large.
        if (typing || fontScale >= LARGE_TEXT) 130.dp else 232.dp,
        onLook = {
            look.screen = screens[it].id
            look.isCloser = true
        },
    ) { i ->
        val screen = screens[i]
        Loaded(screen.picture.fileId, screen.inWords(), Modifier.fillMaxSize(), again = link) {
            model.pictures.drawn(screen.picture)
        }
    }
    val haptics = rememberHaptics()
    // They are drawings here. Only a built app has versions.
    if (drafts.size > 1 && !typing) Versions(drafts.size, shown.number - 1, onShow = {
        // Dragging across the drawings asks for the same one many times.
        if (it != shown.number - 1) haptics.tick()
        look.version = drafts[it].version
        look.part = null
    }, name = "Drawing") { i ->
        drafts[i].screens.firstOrNull()?.picture?.let { picture ->
            Loaded(picture.fileId, null, Modifier.fillMaxSize(), ContentScale.Crop, again = link) {
                model.pictures.drawn(picture, Pictures.SMALL)
            }
        }
    }
}

/**
 * The drawing made small, for while something else needs the room: a card that waits for a decision, the build, or
 * large text. A tap brings it back.
 */
@Composable
internal fun DraftStrip(shown: Shown, model: StudioModel, onShow: () -> Unit) {
    val link by model.sync.link.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Show it large", role = Role.Button, onClick = onShow)
            .padding(horizontal = Space.XL.dp, vertical = Space.S.dp),
        Arrangement.spacedBy(Space.L.dp),
        Alignment.CenterVertically,
    ) {
        for (screen in shown.draft.screens.take(STRIP_SCREENS)) key(screen.id) {
            val ratio = (screen.picture.width.toFloat() / screen.picture.height.coerceAtLeast(1)).coerceIn(0.4f, 1.5f)
            Loaded(
                screen.picture.fileId,
                null,
                Modifier.height(STRIP_PICTURE.dp).aspectRatio(ratio).draftFrame(),
                again = link,
            ) {
                model.pictures.drawn(screen.picture, Pictures.SMALL)
            }
        }
        Support("Drawing ${shown.number}", Modifier.weight(1f))
    }
}

/** With the space above and below it, the strip is 64 dp high. */
private const val STRIP_PICTURE = 48
private const val STRIP_SCREENS = 4

/**
 * One screen as large as possible, where a tap says which part the next words are about.
 *
 * @param onPictured called once there is nothing more to wait for: the picture is there, or it can't be had.
 */
@Composable
internal fun ColumnScope.Closer(shown: Shown, model: StudioModel, look: Look, onPictured: () -> Unit = {}) {
    val screen = shown.screen ?: return
    val link by model.sync.link.collectAsStateWithLifecycle()
    // Made again for another picture, so that the parts of one never lie on another.
    key(screen.picture.fileId) {
        // The small view above the talk has usually shown the same picture, and then it is here at once.
        val have = remember { model.pictures.kept(screen.picture) }
        var seen by remember { mutableStateOf(have != null) }
        if (have != null) LaunchedEffect(Unit) { onPictured() }
        CloserLook(
            screen.drawn(shown.draft),
            shown.part?.id,
            seen,
            onPart = { look.part = if (look.part == it) null else it },
        ) {
            Loaded(screen.picture.fileId, screen.inWords(), Modifier.fillMaxSize(), again = link, have = have) {
                model.pictures.drawn(screen.picture).also {
                    seen = it != null
                    onPictured()
                }
            }
        }
    }
    val haptics = rememberHaptics()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.L.dp),
        Arrangement.spacedBy(Space.S.dp),
    ) {
        SmallButton("Back to chat", { look.isCloser = false })
        if (shown.draft.screens.size > 1) Row(Modifier.selectableGroup(), Arrangement.spacedBy(Space.S.dp)) {
            for (other in shown.draft.screens) ChoiceChip(plainLine(other.title), other.id == screen.id) {
                if (other.id != screen.id) haptics.tick()
                look.screen = other.id
                look.part = null
            }
        }
    }
}

/**
 * Sits in the message box, so that it is clear what the next words will change.
 *
 * @param large true beside the one large screen. The line for a part has its room there before a part is tapped and
 * stays one line, so that a tap on a part never changes how large the drawing is.
 */
@Composable
internal fun AboutWords(shown: Shown, look: Look, large: Boolean = false) = Row(
    Modifier.fillMaxWidth().heightIn(min = Size.TOUCH.dp).padding(start = Space.S.dp),
    Arrangement.spacedBy(Space.S.dp),
    Alignment.CenterVertically,
) {
    val part = shown.part
    if (part == null && large && shown.isNewest) {
        Text(
            "Tap a part to change only that.",
            Modifier.weight(1f),
            MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return@Row
    }
    if (part == null) {
        Support(
            "Drawing ${shown.number}. Your next words change this one and drop what came after.",
            Modifier.weight(1f),
        )
        SmallButton("Newest", { look.version = null }, "Go to the newest drawing")
        return@Row
    }
    Box(Modifier.size(12.dp).border(2.dp, LocalPlatformColors.current.draftLine, CircleShape))
    val version = if (shown.isNewest) "" else ", drawing ${shown.number}"
    Text(
        "${part.words?.let { "“$it” on" } ?: "A part of"} ${plainLine(shown.screen?.title.orEmpty())}$version",
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleSmall,
        maxLines = if (large) 1 else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
    )
    shown.draft.screens.find { it.id == part.leadsTo }?.let { next ->
        SmallButton("Go to ${plainLine(next.title, 24)}", {
            look.screen = next.id
            look.part = null
        }, "Go to ${plainLine(next.title)}")
    }
    IconAction(R.drawable.ic_studio_close, "Not this part") { look.part = null }
}
