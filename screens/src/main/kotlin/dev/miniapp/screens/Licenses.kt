package dev.miniapp.screens

import android.content.res.AssetManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @param file its name among the license files of the app. */
data class License(val file: String, val title: String, val about: String)

/**
 * The license texts that the build packed into an app.
 *
 * @param read gets one whole file. Some have 2 MB, so it is called only for the one that is opened.
 */
class Licenses(files: List<String>, private val read: (String) -> String) {
    val all: List<License> = files.filter { it.endsWith(".txt") }.map(::licenseOf)
        .sortedWith(compareBy({ it.file != LIBRARIES }, { it.file != FONT }, { it.title.lowercase() }))

    /** In parts, so that only what is on the screen has to be drawn. Null if it can't be read. */
    suspend fun open(file: String): List<String>? = withContext(Dispatchers.IO) {
        try {
            partsOf(read(file))
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        private const val FOLDER = "licenses"

        fun of(assets: AssetManager) = Licenses(assets.list(FOLDER).orEmpty().toList()) { file ->
            assets.open("$FOLDER/$file").use { it.readBytes().decodeToString() }
        }
    }
}

private const val LIBRARIES = "third-party.txt"
private const val FONT = "instrument-sans-OFL.txt"

private fun licenseOf(file: String): License = when (file) {
    LIBRARIES -> License(file, "Libraries in this app", "Every library, its version and its license.")
    FONT -> License(file, "Instrument Sans", "The font. SIL Open Font License.")
    // The build names the others after the library's package, such as litertlm-android-0.21.0.txt.
    else -> License(
        file,
        file.removeSuffix(".txt").replace(Regex("-(?=\\d[^-]*$)"), " "),
        "Notices that came with this library.",
    )
}

internal const val LONGEST_PART = 2_000

/** Cuts a text at its empty lines, and a very long part between two lines or words. Every word stays, in its order. */
internal fun partsOf(text: String): List<String> = buildList {
    val part = StringBuilder()
    fun finish() {
        if (part.isNotBlank()) add(part.toString().trimEnd())
        part.clear()
    }
    for (line in text.lineSequence()) {
        if (line.isBlank()) finish()
        else for (piece in piecesOf(line)) {
            if (part.length + piece.length > LONGEST_PART) finish()
            if (part.isNotEmpty()) part.append('\n')
            part.append(piece)
        }
    }
    finish()
}

private fun piecesOf(line: String): List<String> = buildList {
    var left = line
    while (left.length > LONGEST_PART) {
        val space = left.lastIndexOf(' ', LONGEST_PART - 1)
        val end = if (space > 0) space else LONGEST_PART
        add(left.take(end))
        left = left.drop(end)
    }
    add(left)
}

/** The list of license texts, and the one that was tapped. */
@Composable
fun LicensesScreen(licenses: Licenses, onBack: () -> Unit) {
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val license = licenses.all.find { it.file == opened }
    if (license != null) {
        BackHandler { opened = null }
        LicenseText(licenses, license) { opened = null }
    } else Frame("Licenses", onBack) {
        Scrolling(state = scroll) {
            Text(
                "This app is built with work that other people share. These are their terms.",
                Modifier.padding(bottom = Space.L.dp),
            )
            Rows(licenses.all) {
                Column(Modifier.fillMaxWidth().tappable("Read") { opened = it.file }) {
                    Text(it.title, style = MaterialTheme.typography.titleSmall)
                    Support(it.about)
                }
            }
        }
    }
}

private sealed interface Reading {
    data object Opening : Reading
    data object Failed : Reading
    class Done(val parts: List<String>) : Reading
}

@Composable
private fun LicenseText(licenses: Licenses, license: License, onBack: () -> Unit) = Frame(license.title, onBack) {
    val reading by produceState<Reading>(Reading.Opening, licenses, license) {
        value = licenses.open(license.file)?.let(Reading::Done) ?: Reading.Failed
    }
    // Here and not in the list, so that the place is kept when the phone is turned.
    val place = rememberLazyListState()
    val said = Modifier.padding(Space.L.dp).semantics { liveRegion = LiveRegionMode.Polite }
    when (val now = reading) {
        Reading.Opening -> Support("Opening", said)
        Reading.Failed -> Text("This text can't be read. Installing the app again may help.", said)
        is Reading.Done -> LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("license"),
            place,
            contentPadding = PaddingValues(Space.L.dp),
            verticalArrangement = Arrangement.spacedBy(Space.M.dp),
        ) {
            items(now.parts) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
