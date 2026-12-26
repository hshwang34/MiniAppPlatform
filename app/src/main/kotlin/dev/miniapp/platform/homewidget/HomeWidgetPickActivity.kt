package dev.miniapp.platform.homewidget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.visibleText
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.MainLook
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks which app a new widget on the home screen shows. Android opens it when the widget is put down, and takes the
 * widget away again if the person leaves without choosing.
 */
@AndroidEntryPoint
class HomeWidgetPickActivity : ComponentActivity() {
    @Inject lateinit var gateway: Gateway
    @Inject lateinit var painter: WidgetPainter
    @Inject lateinit var widgets: HomeWidgets

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val answer = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, answer)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        setContent {
            PlatformTheme { MainLook {
                var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
                LaunchedEffect(Unit) {
                    apps = try {
                        val all = gateway.board().map { it.app }
                        withContext(Dispatchers.IO) { all.filter(painter::hasWidget) }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
                    Text("Choose an app", Modifier.padding(top = 32.dp, bottom = 16.dp), style = MaterialTheme.typography.headlineMedium)
                    val found = apps
                    when {
                        found == null -> Unit
                        found.isEmpty() -> Text(
                            "None of your apps has a widget yet. Every app you make from now on gets one.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> LazyColumn {
                            items(found, key = { it.appId }) { app ->
                                Text(
                                    visibleText(app.name),
                                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                        .clickable(role = Role.Button) {
                                            widgets.choose(id, app.appId)
                                            setResult(RESULT_OK, answer)
                                            finish()
                                        }
                                        .wrapContentHeight(Alignment.CenterVertically),
                                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            } }
        }
    }
}
