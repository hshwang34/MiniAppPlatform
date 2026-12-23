package dev.miniapp.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/**
 * @param asks what a person could say to the assistant. The first is shown under the picture.
 * @param yours true if the person already has it.
 */
data class GalleryApp(val id: String, val name: String, val about: String, val asks: List<String>, val keeps: String, val yours: Boolean = false)

/** Pictures first. Every card is an app that works. */
@Composable
internal fun ColumnScope.Gallery(apps: List<GalleryApp>, onPick: (String) -> Unit, art: @Composable (String) -> Unit) = LazyVerticalGrid(
    GridCells.Fixed(if (LocalDensity.current.fontScale >= LARGE_TEXT) 1 else 2),
    Modifier.weight(1f),
    contentPadding = PaddingValues(Space.L.dp),
    horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
    verticalArrangement = Arrangement.spacedBy(Space.XL.dp),
) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        Column(Modifier.padding(bottom = Space.XS.dp)) { Heading("Or start from one that already works", style = MaterialTheme.typography.titleMedium) }
    }
    items(apps, { it.id }) { app ->
        Column(Modifier.clip(MaterialTheme.shapes.large).clickable(role = Role.Button) { onPick(app.id) }) {
            Surface(
                Modifier.fillMaxWidth().height(150.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) { art(app.id) }
            Column(Modifier.padding(horizontal = Space.XS.dp, vertical = Space.S.dp)) {
                Text(app.name, style = MaterialTheme.typography.titleMedium)
                Support(if (app.yours) "You have this one" else "“${app.asks.first()}”")
            }
        }
    }
}

@Composable
fun GalleryAppScreen(app: GalleryApp, onBack: () -> Unit, onTry: () -> Unit, onCopy: () -> Unit, onOpen: () -> Unit, art: @Composable () -> Unit) = Frame(
    "", onBack,
    bottom = {
        if (app.yours) MainButton("Open yours", onOpen) else MainButton("Make it yours", onCopy)
        QuietButton(if (app.yours) "Make another" else "Try it first", if (app.yours) onCopy else onTry, Modifier.padding(top = Space.S.dp))
    },
) {
    Scrolling {
        Surface(Modifier.fillMaxWidth().height(230.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            art()
        }
        Heading(app.name, Modifier.padding(top = Space.XL.dp, bottom = Space.XS.dp), MaterialTheme.typography.headlineLarge)
        Text(app.about)
        Heading("Things to ask", Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp), MaterialTheme.typography.titleMedium)
        for (ask in app.asks) Text("“$ask”", Modifier.padding(vertical = Space.XS.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Heading("What it keeps", Modifier.padding(top = Space.XL.dp, bottom = Space.S.dp), MaterialTheme.typography.titleMedium)
        Text(app.keeps, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
