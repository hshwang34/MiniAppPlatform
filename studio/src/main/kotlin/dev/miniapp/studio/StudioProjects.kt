package dev.miniapp.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The Library's list of apps that were started in Studio, each with what it is waiting for. */
@Composable
fun StudioProjects(studio: Studio, onOpen: (projectKey: String) -> Unit) {
    val projects by studio.store.all.collectAsStateWithLifecycle(emptyList())
    if (projects.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading("Made in Studio", MaterialTheme.typography.titleSmall)
        for (project in projects) Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(project.key) }
                .heightIn(min = 48.dp).padding(vertical = 8.dp),
        ) {
            Text(project.title, style = MaterialTheme.typography.bodyLarge)
            Support(project.status)
        }
    }
}
