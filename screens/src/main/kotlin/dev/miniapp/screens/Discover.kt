package dev.miniapp.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/**
 * @param asks what a person could say to the assistant.
 * @param tagline what kind of app it is, in two or three words.
 * @param from the app this one was made from.
 * @param onHome true if the person already has it.
 */
data class StoreApp(
    val id: String,
    val name: String,
    val tagline: String,
    val maker: String,
    val about: String,
    val asks: List<String>,
    val keeps: String,
    val downloads: Int,
    val remixes: Int,
    val from: StoreApp? = null,
    val onHome: Boolean = false,
    val yours: Boolean = false,
)

/** An idea that someone would like to have. */
data class Request(val id: Int, val text: String, val who: String, val wanted: Int, val byYou: Boolean = false)

data class DiscoverState(
    val query: String,
    val hero: StoreApp,
    val heroHint: String,
    val theme: String,
    val themed: List<StoreApp>,
    val filters: List<String>,
    val filter: Int,
    val apps: List<StoreApp>,
    val requests: List<Request>,
)

class DiscoverActions(
    val search: (String) -> Unit,
    val open: (String) -> Unit,
    val remix: (String) -> Unit,
    val filter: (Int) -> Unit,
    /** Starts making an app from these words. */
    val make: (String) -> Unit,
    /** Asks others to make an app from these words. */
    val ask: (String) -> Unit,
    val want: (Int) -> Unit,
    val joinTheme: () -> Unit,
)

@Composable
fun DiscoverScreen(
    state: DiscoverState,
    actions: DiscoverActions,
    play: @Composable (String) -> Unit,
    art: @Composable (String) -> Unit,
) = Frame("Playground", bar = true) {
    SearchBox(state.query, actions.search, Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp))
    if (state.query.isNotBlank()) return@Frame Found(state, actions, art)
    Scrolling {
        Picture(Modifier.height(320.dp)) { play(state.hero.id) }
        Row(Modifier.padding(top = Space.M.dp), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).tappable("Open") { actions.open(state.hero.id) }) {
                Heading(state.hero.name)
                Support("${state.heroHint} By ${state.hero.maker}")
            }
            SmallButton("Remix", { actions.remix(state.hero.id) }, "Remix ${state.hero.name}")
        }

        Section("This week: ${state.theme}")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.M.dp)) {
            for (app in state.themed) PictureCard(
                app.name,
                "By ${app.maker}",
                { actions.open(app.id) },
                Modifier.width(150.dp),
                112.dp,
            ) { art(app.id) }
        }
        QuietButton("Make something for this week", actions.joinTheme, Modifier.padding(top = Space.S.dp))

        Section("Made by people")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            state.filters.forEachIndexed { i, name -> ChoiceChip(name, i == state.filter) { actions.filter(i) } }
        }
        Cards(state.apps, actions.open, art)

        Section("People are asking for")
        Rows(state.requests) { request ->
            Text(request.text)
            Support(
                if (request.byYou) "You asked for this" else "${request.who} and ${request.wanted} others want this",
            )
            FlowRow(
                Modifier.padding(top = Space.M.dp),
                Arrangement.spacedBy(Space.S.dp),
                Arrangement.spacedBy(Space.S.dp),
            ) {
                SmallButton("Make it", { actions.make(request.text) }, "Make it. ${request.text}")
                if (!request.byYou) SmallButton(
                    "I want it too",
                    { actions.want(request.id) },
                    "I want it too. ${request.text}",
                )
            }
        }
    }
}

/** @param first true for the one that starts what scrolls, which needs no room above it. */
@Composable
fun Section(title: String, first: Boolean = false) = Heading(
    title,
    Modifier.padding(top = if (first) 0.dp else 44.dp, bottom = Space.M.dp),
    MaterialTheme.typography.titleSmall,
)

/** Two columns whose pictures differ in height, so the page reads as things people made and not as a table. */
@Composable
private fun Cards(apps: List<StoreApp>, onOpen: (String) -> Unit, art: @Composable (String) -> Unit) {
    val columns = if (LocalDensity.current.fontScale >= LARGE_TEXT) 1 else 2
    Row(Modifier.padding(top = Space.L.dp), Arrangement.spacedBy(Space.M.dp)) {
        repeat(columns) { column ->
            Column(Modifier.weight(1f), Arrangement.spacedBy(Space.M.dp)) {
                apps.filterIndexed { i, _ -> i % columns == column }.forEachIndexed { row, app ->
                    PictureCard(
                        app.name,
                        line(app),
                        { onOpen(app.id) },
                        height = if ((row + column) % 2 == 0) 196.dp else 140.dp,
                    ) { art(app.id) }
                }
            }
        }
    }
}

private fun line(app: StoreApp) = if (app.yours) "By you" else app.tagline

/** An answer in every case: apps that fit, and always the choice to make it or ask for it. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Found(
    state: DiscoverState,
    actions: DiscoverActions,
    art: @Composable (String) -> Unit,
) = Scrolling {
    var asked by rememberSaveable(state.query) { mutableStateOf(false) }
    Lead(
        if (state.apps.isEmpty()) "Nobody has made that yet" else if (state.apps.size == 1) "*This one* fits"
        else "*${state.apps.size} apps* fit",
    )
    if (state.apps.isNotEmpty()) Cards(state.apps, actions.open, art)
    Text(
        if (state.apps.isEmpty()) "You could be the first." else "Not quite it?",
        Modifier.padding(top = Space.S.dp, bottom = Space.M.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    MainButton("Make it", { actions.make(state.query) })
    if (!asked) QuietButton(
        "Ask someone to make it",
        {
            asked = true
            actions.ask(state.query)
        },
        Modifier.padding(top = Space.S.dp),
    )
    AnimatedVisibility(asked) {
        Text(
            "Your idea is in the Playground now. You'll hear when someone makes it.",
            Modifier.padding(top = Space.M.dp),
        )
    }
}

/**
 * @param onGo where what was typed is sent on. The box then shows one sign at its end: the magnifier while it is empty,
 * and the arrow once there is something to send. The words never move when one takes the other's place.
 */
@Composable
fun SearchBox(
    text: String,
    onType: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "Find or describe an app",
    color: Color = LocalPlatformColors.current.sheet,
    onGo: (() -> Unit)? = null,
) {
    val colors = LocalPlatformColors.current
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.ink)
    val keyboard = LocalSoftwareKeyboardController.current
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = color) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(start = Space.L.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onGo == null) Icon(
                painterResource(R.drawable.ic_search),
                null,
                Modifier.size(22.dp),
                tint = colors.inkSoft,
            )
            Box(
                Modifier.weight(1f).padding(start = if (onGo == null) Space.M.dp else 0.dp, end = Space.M.dp).padding(
                    vertical = Space.S.dp,
                ),
            ) {
                if (text.isEmpty()) Text(hint, style = style, color = colors.inkSoft)
                BasicTextField(
                    text,
                    onType,
                    Modifier.fillMaxWidth().semantics { contentDescription = hint },
                    textStyle = style,
                    cursorBrush = SolidColor(colors.ink),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = if (onGo == null) ImeAction.Search else ImeAction.Go),
                    // What was found is there already, so the search key only gets the keyboard out of its way.
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }, onGo = { onGo?.invoke() }),
                )
            }
            when {
                onGo == null -> if (text.isNotEmpty()) IconAction(R.drawable.ic_close, "Clear") { onType("") }
                text.isNotEmpty() -> IconAction(R.drawable.ic_send, "Go on", onGo)
                else -> Box(Modifier.size(Size.TOUCH.dp), Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp), tint = colors.inkSoft)
                }
            }
        }
    }
}

class AppPageActions(
    val back: () -> Unit,
    val get: () -> Unit,
    val open: () -> Unit,
    val remix: () -> Unit,
    val combine: () -> Unit,
    val show: (String) -> Unit,
)

/** Everything about an app that someone shared. The picture at the top is the app itself, ready to try. */
@Composable
fun AppPageScreen(
    app: StoreApp,
    remixes: List<StoreApp>,
    actions: AppPageActions,
    play: @Composable () -> Unit,
    art: @Composable (String) -> Unit,
) = Frame(
    "",
    actions.back,
    bottom = {
        SideBySide(
            first = { size -> QuietButton("Remix", actions.remix, size) },
            second = { size ->
                if (app.onHome) MainButton("Open", actions.open, size) else MainButton("Get", actions.get, size)
            },
        )
    },
) {
    var reported by rememberSaveable(app.id) { mutableStateOf(false) }
    Scrolling {
        Picture(Modifier.height(340.dp)) { play() }
        Support("Try it here. Nothing you do is kept.", Modifier.padding(top = Space.S.dp))
        Heading(app.name, Modifier.padding(top = Space.L.dp), MaterialTheme.typography.headlineLarge)
        Text("By ${if (app.yours) "you" else app.maker}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(app.about, Modifier.padding(top = Space.M.dp))
        Row(Modifier.padding(top = Space.L.dp), Arrangement.spacedBy(Space.XXL.dp)) {
            Number(app.downloads, "downloads")
            Number(app.remixes, "remixes")
        }

        if (app.from != null || remixes.isNotEmpty()) Section("Family")
        app.from?.let { FamilyRow("Made from ${it.name}", "By ${it.maker}", { actions.show(it.id) }) { art(it.id) } }
        for (child in remixes) FamilyRow(
            child.name,
            "${if (child.yours) "You" else child.maker} made this from it",
            { actions.show(child.id) },
        ) { art(child.id) }

        Section("Things to ask")
        Rows(app.asks) { Text("“$it”") }
        Section("What it keeps")
        Text("${app.keeps} It stays on your phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.padding(top = Space.XL.dp), Arrangement.spacedBy(Space.S.dp)) {
            SmallButton("Combine with another app", actions.combine)
            if (!app.yours) SmallButton(
                if (reported) "Reported. Thank you" else "Report",
                { reported = true },
                enabled = !reported,
            )
        }
    }
}

@Composable
private fun FamilyRow(name: String, line: String, onClick: () -> Unit, art: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().tappable("Open", onClick).padding(vertical = Space.XS.dp),
    Arrangement.spacedBy(Space.M.dp),
    Alignment.CenterVertically,
) {
    Picture(Modifier.size(84.dp, 64.dp), art)
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Support(line)
    }
}
