package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.rememberHaptics

/** @param paints each has a name and two colors to show. */
data class RemixState(
    val name: String,
    val from: String,
    val about: List<String>,
    val aboutAt: Int,
    val looks: List<String>,
    val lookAt: Int,
    val paints: List<Triple<String, Color, Color>>,
    val paintAt: Int,
)

class RemixActions(
    val back: () -> Unit,
    val about: (Int) -> Unit,
    val look: (Int) -> Unit,
    val paint: (Int) -> Unit,
    val keep: () -> Unit,
    val talk: () -> Unit,
)

/** A few things to change. Each one shows in the picture at once. */
@Composable
fun RemixScreen(
    state: RemixState,
    actions: RemixActions,
    canvas: @Composable () -> Unit,
    look: @Composable (Int) -> Unit,
) = Frame(
    "Remix",
    actions.back,
    bottom = {
        MainButton("Make it mine", actions.keep)
        QuietButton("Change more", actions.talk, Modifier.padding(top = Space.S.dp))
    },
) {
    Box(Modifier.padding(horizontal = Space.XL.dp, vertical = Space.M.dp).fillMaxWidth().height(200.dp).draftFrame()) {
        canvas()
    }
    Scrolling {
        AnimatedContent(state.name, label = "name") { Heading(it, style = MaterialTheme.typography.headlineLarge) }
        Support("Made from ${state.from}")
        Heading(
            "What's it for?",
            Modifier.padding(top = Space.L.dp, bottom = Space.XS.dp),
            MaterialTheme.typography.titleSmall,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
            state.about.forEachIndexed { i, name -> ChoiceChip(name, i == state.aboutAt) { actions.about(i) } }
        }
        Heading(
            "How should it look?",
            Modifier.padding(top = Space.L.dp, bottom = Space.S.dp),
            MaterialTheme.typography.titleSmall,
        )
        PictureChoices(state.looks, state.lookAt, actions.look, look)
        Heading("Colors", Modifier.padding(top = Space.L.dp, bottom = Space.XS.dp), MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            val ink = LocalPlatformColors.current.ink
            val haptics = rememberHaptics()
            state.paints.forEachIndexed { i, (name, ground, main) ->
                val ring by animateColorAsState(
                    if (i == state.paintAt) ink else ink.copy(alpha = 0f),
                    Motion.tap(),
                    label = "ring",
                )
                Box(
                    Modifier.size(52.dp).clip(CircleShape).selectable(i == state.paintAt, role = Role.RadioButton) {
                        if (i != state.paintAt) haptics.tick()
                        actions.paint(i)
                    }
                        .semantics { contentDescription = name }
                        .border(2.5.dp, ring, CircleShape)
                        .padding(6.dp).background(ground, CircleShape),
                    Alignment.Center,
                ) { Box(Modifier.size(20.dp).background(main, CircleShape)) }
            }
        }
    }
}

/** Answers to look at. None is chosen while [at] is -1. */
@Composable
internal fun PictureChoices(names: List<String>, at: Int, onPick: (Int) -> Unit, art: @Composable (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    Arrangement.spacedBy(Space.S.dp),
) {
    val colors = LocalPlatformColors.current
    val haptics = rememberHaptics()
    names.forEachIndexed { i, name ->
        // The ring is always there and only changes its tone, so the picture in it never changes size.
        val ring by animateColorAsState(
            if (i == at) colors.ink else colors.ink.copy(alpha = 0f),
            Motion.tap(),
            label = "ring",
        )
        Column(
            Modifier.width(112.dp).clip(SmallPicture).selectable(i == at, role = Role.RadioButton) {
                if (i != at) haptics.tick()
                onPick(i)
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                Modifier.fillMaxWidth().height(84.dp),
                shape = SmallPicture,
                color = colors.sheet,
                border = BorderStroke(3.dp, ring),
            ) { art(i) }
            Text(name, Modifier.padding(vertical = Space.XS.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** @param picks apps to choose from, each with an ID and a name. */
data class CombineState(
    val picks: List<Pair<String, String>>,
    val first: String,
    val second: String,
    val name: String,
    val about: String,
)

/** Two apps go in. What comes out changes shape in front of you. */
@Composable
fun CombineScreen(
    state: CombineState,
    onBack: () -> Unit,
    onPick: (first: Boolean, id: String) -> Unit,
    onAnother: () -> Unit,
    onMake: () -> Unit,
    canvas: @Composable () -> Unit,
    art: @Composable (String) -> Unit,
) = Frame(
    "Combine two apps",
    onBack,
    bottom = {
        SideBySide(
            first = { QuietButton("Another idea", onAnother, it) },
            second = { MainButton("Make this", onMake, it) },
        )
    },
) {
    Scrolling {
        Box(
            Modifier.padding(horizontal = Space.S.dp, vertical = Space.S.dp).fillMaxWidth().height(230.dp).draftFrame(),
        ) {
            Box(Modifier.fillMaxSize()) { canvas() }
        }
        Column(
            Modifier.padding(top = Space.M.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            AnimatedContent(state.name, label = "name") { Heading(it, style = MaterialTheme.typography.headlineLarge) }
            Text(state.about, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        for (first in listOf(true, false)) {
            Heading(
                if (first) "Take this app" else "Add this one",
                Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp),
                MaterialTheme.typography.titleSmall,
            )
            val picks = state.picks.filter { it.first != if (first) state.second else state.first }
            PictureChoices(
                picks.map { it.second },
                picks.indexOfFirst { it.first == if (first) state.first else state.second },
                { onPick(first, picks[it].first) },
            ) { art(picks[it].first) }
        }
    }
}
