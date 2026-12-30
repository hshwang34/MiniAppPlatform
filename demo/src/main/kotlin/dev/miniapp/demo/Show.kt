package dev.miniapp.demo

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.miniapp.design.lastShown
import dev.miniapp.screens.AccessScreen
import dev.miniapp.screens.AppPageActions
import dev.miniapp.screens.AppPageScreen
import dev.miniapp.screens.AppScreen
import dev.miniapp.screens.AskScreen
import dev.miniapp.screens.CareActions
import dev.miniapp.screens.CareScreen
import dev.miniapp.screens.ChatActions
import dev.miniapp.screens.CombineScreen
import dev.miniapp.screens.CombineState
import dev.miniapp.screens.Design
import dev.miniapp.screens.DesignArt
import dev.miniapp.screens.DiscoverActions
import dev.miniapp.screens.DiscoverScreen
import dev.miniapp.screens.DiscoverState
import dev.miniapp.screens.FirstActions
import dev.miniapp.screens.FirstScreen
import dev.miniapp.screens.FixScreen
import dev.miniapp.screens.Form
import dev.miniapp.screens.Glyph
import dev.miniapp.screens.HistoryScreen
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.MakeStartScreen
import dev.miniapp.screens.MakerPageScreen
import dev.miniapp.screens.MeetScreen
import dev.miniapp.screens.PAINTS
import dev.miniapp.screens.PAPER
import dev.miniapp.screens.Place
import dev.miniapp.screens.Pointed
import dev.miniapp.screens.Reach
import dev.miniapp.screens.RemixActions
import dev.miniapp.screens.RemixScreen
import dev.miniapp.screens.RemixState
import dev.miniapp.screens.ShareActions
import dev.miniapp.screens.ShareScreen
import dev.miniapp.screens.ShareState
import dev.miniapp.screens.Unfinished
import dev.miniapp.screens.WorkActions
import dev.miniapp.screens.WorkState
import dev.miniapp.screens.WorkspaceScreen
import dev.miniapp.screens.YouActions
import dev.miniapp.screens.YouScreen
import dev.miniapp.screens.YouState
import dev.miniapp.screens.groundOf
import dev.miniapp.screens.growFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Show(demo: Demo, screen: Screen, grow: @Composable (String) -> Modifier) {
    val art: @Composable (String) -> Unit = { Widget(demo, it, wide = false) }
    // Apps in Discover can be used where they are. Nothing is kept.
    val play: @Composable (String) -> Unit = { id ->
        val design = SHARED.firstOrNull { it.id == id && !it.ownPicture }?.design
        if (design != null) DesignArt(design, play = true) else Widget(demo, id, wide = true)
    }
    val badge: @Composable () -> Unit = {
        val design = demo.made.firstOrNull()?.let { demo.designOf(it.id) }?.copy(form = Form.RING, scale = 1.3f)
        DesignArt(design ?: Design(Glyph.PERSON, Form.ONE), pad = 6.dp)
    }
    val files = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    // The phone's own picker. It hands over only the photo that was picked.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { withContext(Dispatchers.IO) { load(files, uri) }?.let(demo::photo) }
    }
    val chat = ChatActions(
        demo::type,
        demo::dictate,
        demo::stopDictating,
        demo::send,
        addPhoto = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        dropPhoto = { demo.photo(null) },
    )
    when (screen) {
        Screen.Home -> HomeScreen(
            demo.home,
            HomeActions(
                open = demo::open, access = {
                    demo.doneArranging()
                    demo.go(Screen.Access(it))
                },
                make = { demo.make() }, discover = { demo.goTo(Place.DISCOVER) }, history = { demo.go(Screen.History) },
                arrange = demo::arrange, select = demo::select, move = demo::move, resize = demo::resize,
                undoStep = demo::undoStep, done = demo::doneArranging,
            ),
            tileMotion = grow,
        ) { id, wide -> Widget(demo, id, wide) }
        Screen.Discover -> Discover(demo, play, art)
        is Screen.Page -> AppPageScreen(
            demo.store(screen.app),
            demo.remixesOf(screen.app),
            AppPageActions(
                demo::back,
                { demo.get(screen.app) },
                { demo.open(screen.app) },
                { demo.remix(screen.app) },
                { demo.combine(screen.app) },
                { demo.go(Screen.Page(it)) },
            ),
            { play(screen.app) },
            art,
        )
        is Screen.Remix -> demo.remix?.let { Remix(demo, it) }
        Screen.Make -> Make(demo, chat, art)
        Screen.Combine -> Combine(demo, art)
        is Screen.Work -> demo.projects[screen.project]?.let { Work(demo, it, chat, grow) }
        is Screen.Access -> AccessScreen(
            demo.nameOf(screen.app),
            demo.canRead[screen.app] == true,
            demo.canChange[screen.app] == true,
            { demo.canRead[screen.app] = it },
            { demo.canChange[screen.app] = it },
            { demo.open(screen.app) },
            demo::back,
        ) { Widget(demo, screen.app, wide = true) }
        is Screen.Open -> Box(grow(screen.app)) {
            Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                AppScreen(demo.nameOf(screen.app)) { SampleApp(demo, screen.app) }
            }
        }
        Screen.You -> YouScreen(
            YouState(demo.myName, demo.made, demo.measures(), demo.needs, demo.countUse),
            YouActions(
                { demo.go(Screen.Care(it)) },
                demo::need,
                { demo.go(Screen.MakerPage) },
                { demo.countUse = it },
                { demo.make() },
                { demo.goTo(Place.DISCOVER) },
            ),
            badge,
            art,
        )
        Screen.MakerPage -> MakerPageScreen(
            demo.myName,
            demo.made.filter { it.reach == Reach.DISCOVER }.map { demo.store(it.id) },
            demo::back,
            { demo.go(Screen.Page(it)) },
            badge,
            art,
        )
        is Screen.Care -> CareScreen(
            demo.care(screen.app),
            CareActions(
                demo::back,
                { demo.open(screen.app) },
                { demo.change(screen.app) },
                { demo.share(screen.app) },
                demo::need,
                { demo.goBackTo(screen.app, it) },
                { demo.reach(screen.app, Reach.ONLY_YOU) },
            ),
        ) { Widget(demo, screen.app, wide = true) }
        is Screen.Fix -> Fix(demo, screen.app)
        is Screen.Share -> Share(demo, screen.app)
        Screen.History -> HistoryScreen(demo.history, demo::back) { demo.undo() }
        // It is still there while its last screen leaves.
        Screen.First, is Screen.Try, is Screen.Use, is Screen.Ask ->
            lastShown(demo.first)?.let { First(demo, it, screen, grow) }
    }
}

@Composable
private fun Discover(demo: Demo, play: @Composable (String) -> Unit, art: @Composable (String) -> Unit) =
    DiscoverScreen(
        DiscoverState(
            demo.query, demo.store(HERO), "Tap it to spin.", THEME, THEMED.map(demo::store), FILTERS, demo.filter,
            demo.found(), demo.requests,
        ),
        DiscoverActions(
            search = { demo.query = it },
            open = { demo.go(Screen.Page(it)) },
            remix = demo::remix,
            filter = { demo.filter = it },
            make = demo::start,
            ask = demo::ask,
            want = demo::want,
            joinTheme = { demo.make("Something for $THEME") },
        ),
        play,
        art,
    )

@Composable
private fun Remix(demo: Demo, remix: RemixChoice) {
    val abouts = demo.abouts()
    val looks = demo.looks()
    val dark = isSystemInDarkTheme()
    RemixScreen(
        RemixState(
            demo.remixName(),
            "${demo.nameOf(remix.from)} by ${demo.store(remix.from).maker}",
            abouts.map { it.many.replaceFirstChar(Char::uppercase) },
            abouts.indexOf(remix.design.glyph),
            looks.map(::lookOf),
            looks.indexOf(remix.design.form),
            PAINTS.mapIndexed { i, paint -> Triple(paint.name, groundOf(i, dark), paint.main) },
            remix.design.paint,
        ),
        RemixActions(
            demo::back,
            { i -> demo.remixed { it.copy(glyph = abouts[i]) } },
            { i -> demo.remixed { it.copy(form = looks[i]) } },
            { i -> demo.remixed { it.copy(paint = i, ground = i) } },
            { demo.keepRemix(talk = false) },
            { demo.keepRemix(talk = true) },
        ),
        { DesignArt(remix.design) },
    ) { DesignArt(remix.design.copy(form = looks[it]), pad = 6.dp) }
}

@Composable
private fun Make(demo: Demo, chat: ChatActions, art: @Composable (String) -> Unit) = MakeStartScreen(
    demo.idea, chat, demo.theme,
    demo.projects.values.filter { it.done == null && !it.ready && !it.thinking && it.target == null }.map {
        val line = if (it.answers.isNotEmpty()) "Waiting for your answer" else "Version ${it.versions.size}"
        Unfinished(it.id, it.name, line)
    },
    STARTERS.map(demo::store), { demo.go(Screen.Work(it)) }, demo::remix, { demo.combine() },
    { demo.goTo(Place.DISCOVER) }, { DesignArt(demo.mixed()) }, art,
)

@Composable
private fun Combine(demo: Demo, art: @Composable (String) -> Unit) {
    val design = demo.mixed()
    CombineScreen(
        CombineState(
            COMBINABLE.map { it to demo.nameOf(it) },
            demo.mix.first,
            demo.mix.second,
            demo.titleOf(design),
            "Every ${design.glyph.one} you keep, ${design.form.how}.",
        ),
        demo::back,
        { first, id -> demo.mix = if (first) demo.mix.copy(first = id) else demo.mix.copy(second = id) },
        demo::anotherMix,
        demo::keepMix,
        { DesignArt(design) },
        art,
    )
}

@Composable
private fun Fix(demo: Demo, app: String) {
    // Stays as it was while the screen leaves.
    val before = remember { demo.designOf(app)!! }
    val after = remember { demo.fixed(app) }
    FixScreen(
        "The pets are easier to tap",
        "3 people tapped next to a pet several times. This makes them bigger.",
        demo::back,
        { demo.sendFix(app) },
        {
            demo.back()
            demo.change(app, after)
        },
        { DesignArt(before) },
        { DesignArt(after) },
    )
}

@Composable
private fun Share(demo: Demo, app: String) {
    val first = remember { demo.first }
    ShareScreen(
        ShareState(
            demo.nameOf(app),
            demo.made.first { it.id == app }.reach,
            demo.myName,
            demo.shared,
            "Someone else may be looking for this too".takeIf { first != null },
        ),
        if (first != null) ShareActions(demo::back, first::finish, first::finish, first::send)
        else ShareActions(demo::back) { reach, name -> demo.send(app, reach, name) },
    ) { Widget(demo, app, wide = true) }
}

@Composable
private fun Work(demo: Demo, project: Project, chat: ChatActions, grow: @Composable (String) -> Modifier) {
    val id = project.id
    // The pictures of the last question stay until they have left the screen.
    val asked = lastShown(project.answers.ifEmpty { null }).orEmpty()
    val first = remember { demo.first }
    val from = remember { first?.from }
    val many = project.design.glyph.many.replaceFirstChar(Char::uppercase)
    fun nameOf(part: Part) = if (part == Part.THINGS) many else "Background"
    WorkspaceScreen(
        WorkState(
            project.name, demo.idea.copy(lines = project.lines), project.thinking,
            project.answers.map {
                it.first
            },
            project.ideas, project.versions.size, project.at,
            project.part?.let { (part, x, y) ->
                Pointed(
                    nameOf(part),
                    x,
                    y,
                    if (part == Part.THINGS) listOf("Bigger", "Smaller", "Another color", "Another layout") else listOf(
                        "Another color",
                        "Night",
                    ),
                    part in project.kept,
                )
            },
            project.kept.map(::nameOf), canFinish = project.step >= 2 && !project.stuck && !project.thinking,
            check = project.done?.let {
                CHECKS[it]
            },
            checksDone = project.done ?: 0, checks = CHECKS.size, ready = project.ready, does = project.design.does,
            facts = if (first != null && project.target == null) FACTS else emptyList(),
        ),
        WorkActions(
            chat, {
                demo.leave(id)
            }, {
                demo.answer(id, it)
            }, { demo.say(id, it) }, { demo.showVersion(id, it) }, { demo.changePart(id, it) }, { demo.keepPart(id) },
            {
                demo.leavePart(id)
            }, {
                demo.stop(id)
            }, {
                demo.finish(id)
            }, {
                if (first != null) first.use(id) else demo.putHome(id)
            }, if (first != null) null else ({ demo.share(project.target ?: id) }),
        ),
        canvasMotion = grow(project.target ?: id).growFrom(from.takeIf { project.target == null }),
        canvas = {
            DesignArt(
                project.design,
                drawOn = !project.design.inked,
                onTouch = { thing, x, y -> demo.point(id, thing, x, y) },
            )
        },
        version = { DesignArt(project.versions[it], pad = 4.dp) },
    ) { i -> asked.getOrNull(i)?.let { DesignArt(it.second, pad = 6.dp) } }
}

/** The screens that only the first launch has. */
@Composable
private fun First(demo: Demo, first: FirstLaunch, screen: Screen, grow: @Composable (String) -> Modifier) {
    val from = remember { first.from }
    when (screen) {
        is Screen.Try -> MeetScreen(
            first.meet(screen.app),
            { first.keep(screen.app) },
            demo::back,
            { demo.countUse = it },
            Modifier.growFrom(from),
        ) { DesignArt(demo.designOf(screen.app)!!, play = true) }
        is Screen.Use -> MeetScreen(first.meet(screen.app), first::ask, first::change, {}, grow(screen.app)) {
            DesignArt(
                demo.designOf(screen.app)!!,
                marks = demo.marks[screen.app],
                onTouch = { thing, _, _ -> thing?.let(first::touch) },
            )
        }
        is Screen.Ask -> AskScreen(
            first.askState(screen.app),
            first::question,
            first::allow,
            first::share,
            grow(screen.app),
        ) { Widget(demo, screen.app, wide = true) }
        else -> FirstScreen(
            first.state(),
            FirstActions(
                first::look,
                first::open,
                first::search,
                first::idea,
                first::own,
                first::make,
                first::finish,
                first::describe,
            ),
            first.gallery,
        ) { id, inked ->
            // A drawing has no color yet, so it is on plain paper.
            demo.designOf(id)?.let { DesignArt(if (inked) it else it.copy(inked = false).grounded(PAPER), pad = 8.dp) }
        }
    }
}
