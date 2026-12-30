package dev.miniapp.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import kotlinx.coroutines.delay

/** How many apps are made in front of the person before the wall rests. */
private const val MADE_AT_FIRST = 3

/**
 * Shows that an app starts as a sentence. A few times, a sentence is written here and on its app, and then the app's
 * picture is drawn. After that the last sentence stays and nothing more moves.
 */
@Composable
internal fun Sentences(state: GalleryState, modifier: Modifier = Modifier) {
    var piece by remember { mutableStateOf(state.last) }
    var letters by remember { mutableIntStateOf(state.last?.words?.length ?: 0) }
    var done by remember { mutableStateOf(state.last?.let { it.id !in state.drafts } ?: false) }
    val moves = mayMove()
    LaunchedEffect(moves) {
        delay(500)
        while (state.made < MADE_AT_FIRST) {
            val next = state.next()
            if (next == null) {
                delay(500)
                continue
            }
            try {
                if (state.ideas == null && next.id !in state.drafts) state.sketch(next.id)
                done = false
                letters = 0
                piece = next
                state.last = next
                if (moves) {
                    state.written = 0
                    state.drawn.snapTo(0f)
                    state.making = next.id
                    while (letters < next.words.length) {
                        letters += 2
                        state.written = letters
                        delay(36)
                    }
                    delay(MotionMillis.INK_IN.toLong())
                    state.drawn.animateTo(1f, Motion.inkIn())
                } else letters = next.words.length
                delay(200)
            } finally {
                // Also when the person goes on in the middle of it.
                state.making = null
                if (state.ideas == null) state.ink(next.id)
            }
            // The words of an idea stay blue, like its drawing.
            done = next.id !in state.drafts
            state.made++
            // Without motion one sentence is enough. It stays.
            if (!moves) return@LaunchedEffect
            delay(1900)
            state.renew()
        }
    }
    val colors = LocalPlatformColors.current
    // Each app says its own sentence to a screen reader.
    Text(
        piece?.let { "“${it.words.take(letters)}" + if (letters >= it.words.length) "”" else "" }.orEmpty(),
        modifier.clearAndSetSemantics { },
        color = if (done) colors.ink else colors.draftText,
        style = MaterialTheme.typography.titleMedium,
        minLines = 2,
    )
}
