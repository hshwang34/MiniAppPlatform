package dev.miniapp.platform.homewidget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.visibleText
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.logQuietly
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.MainLook
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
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
    @Inject lateinit var pictures: WidgetPictures

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val answer = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, answer)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        setContent {
            PlatformTheme {
                MainLook {
                    var apps by remember { mutableStateOf<List<Choice>?>(null) }
                    val dark = isSystemInDarkTheme()
                    LaunchedEffect(dark) {
                        apps = try {
                            val all = gateway.board().map { it.app }
                            withContext(Dispatchers.IO) { all.filter(painter::hasWidget).map { choice(it, dark) } }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logQuietly("HomeWidgetPick", e)
                            emptyList()
                        }
                    }
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
                        Text(
                            "Choose an app",
                            Modifier.padding(top = 32.dp, bottom = 16.dp),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        val found = apps
                        when {
                            found == null -> Unit
                            found.isEmpty() -> Text(
                                "None of your apps has a widget yet. Every app you make from now on gets one.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> LazyVerticalGrid(
                                GridCells.Adaptive(150.dp),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(20.dp),
                            ) {
                                items(found, key = { it.app.appId }) { choice ->
                                    Choice(choice) {
                                        widgets.choose(id, choice.app.appId)
                                        setResult(RESULT_OK, answer)
                                        finish()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** With what the app's tile on Home shows, if it was ever drawn in this light or dark. */
    private suspend fun choice(app: InstalledApp, dark: Boolean): Choice {
        val kept = pictures.latest(app.appId, dark)
        val picture = try {
            kept?.open()?.use(BitmapFactory::decodeStream)?.asImageBitmap()
        } catch (_: IOException) {
            null
        }
        return Choice(app, picture, shaped = kept?.facts?.pieces?.isNotEmpty() == true)
    }
}

/** @property shaped whether the widget has a shape of its own, which is shown whole and with nothing behind it. */
private class Choice(val app: InstalledApp, val picture: ImageBitmap?, val shaped: Boolean)

/** The widget as it is now, with the app's name under it. */
@Composable
private fun Choice(choice: Choice, onChoose: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Column(
        Modifier.then(if (choice.shaped) Modifier else Modifier.clip(shape)).clickable(
            role = Role.Button,
            onClick = onChoose,
        ),
    ) {
        val ground = if (choice.shaped) Modifier else Modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
        Box(Modifier.fillMaxWidth().aspectRatio(SMALL_TILE).then(ground)) {
            if (choice.picture != null) Image(
                choice.picture,
                null,
                Modifier.fillMaxSize(),
                contentScale = if (choice.shaped) ContentScale.Fit else ContentScale.Crop,
            )
        }
        Text(
            visibleText(choice.app.name),
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** As wide and high as a small widget is drawn. */
private const val SMALL_TILE = 170f / 136f
