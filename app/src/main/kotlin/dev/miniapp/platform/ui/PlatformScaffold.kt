package dev.miniapp.platform.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import dev.miniapp.design.Space
import dev.miniapp.screens.Frame

/** A screen with a title and a Back button. */
@Composable
fun PlatformScaffold(
    title: String,
    navigation: NavController,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Frame(title, onBack = navigation::back, actions = actions) {
    Column(Modifier.weight(1f)) { content(PaddingValues(Space.L.dp)) }
}
