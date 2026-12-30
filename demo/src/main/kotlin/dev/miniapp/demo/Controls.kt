package dev.miniapp.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.screens.BottomPanel
import dev.miniapp.screens.ChoiceChip
import kotlinx.coroutines.launch

/** Chooses what to look at. It is not part of the design. */
@Composable
internal fun Controls(demo: Demo) = BottomPanel("Preview", { demo.controls = false }) {
    @Composable fun choices(title: String, vararg options: Triple<String, Boolean, () -> Unit>) {
        Heading(title, Modifier.padding(top = 12.dp), MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((name, on, pick) in options) ChoiceChip(name, on, onClick = pick)
        }
    }
    choices(
        "Start again with",
        Triple("My apps", false) { demo.fill() },
        Triple("The first launch", false) { demo.empty() },
        Triple("Every tile state", false) { demo.everyState() },
    )
    choices(
        "The next app",
        Triple("Goes well", !demo.problemNext) { demo.problemNext = false },
        Triple("Needs an answer", demo.problemNext) { demo.problemNext = true },
    )
    choices(
        "Colors",
        Triple("Phone", demo.dark == null) { demo.dark = null },
        Triple("Light", demo.dark == false) { demo.dark = false },
        Triple("Dark", demo.dark == true) { demo.dark = true },
    )
    choices(
        "Text",
        Triple("Phone", demo.textSize == null) { demo.textSize = null },
        Triple("Largest", demo.textSize == 2f) { demo.textSize = 2f },
    )
    MainButton("Talk to the assistant", { demo.talk() }, Modifier.padding(top = 16.dp))
}
