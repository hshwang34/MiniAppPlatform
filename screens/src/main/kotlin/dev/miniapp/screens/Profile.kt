package dev.miniapp.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import kotlin.math.roundToInt

/*
 * You: the person as someone who makes apps, and what others do with those apps.
 *
 * Nobody can share an app yet. So [Social] is null in a build that people get, and nothing then speaks of others.
 * A test build fills it with examples.
 */

/** @param stars and [downloads] are null while the app is only on this phone. */
data class MadeHere(
    val id: String,
    val name: String,
    val stars: Int? = null,
    val downloads: Int? = null,
    /** How it does lately, one for each thing that is counted. */ val measures: List<Measure> = emptyList(),
)

/** Someone else. The same [face] always gives the same drawing. */
data class Person(val name: String, val face: Int)

enum class NewsKind { STAR, REMIX, FOLLOW }

/** @param stars from 1 to 5. */
data class Review(
    val by: Person,
    val app: String,
    val appName: String,
    val stars: Int,
    val words: String,
    val ago: String,
)

/** @param app the ID of the app it is about, or null for one about the person. */
data class News(
    val by: Person,
    val kind: NewsKind,
    val app: String?,
    /** Such as "starred Coffee Count". */ val what: String,
    val ago: String,
)

/** What the person did with one app on a day, such as "Changed Coffee Count". */
data class Work(val app: String, val words: String)

/** @param date as it is said, such as "Mon 14 Dec". */
data class Day(val date: String, val work: List<Work>)

/**
 * @param known a few of the followers, to show their faces.
 * @param days what the person made or changed on each day. The last one is today, and they fill whole weeks.
 */
data class Social(
    val downloads: Int,
    val stars: Int,
    val followers: Int,
    val known: List<Person>,
    val news: List<News>,
    val measures: List<Measure> = emptyList(),
    val days: List<Day> = emptyList(),
    val reviews: List<Review> = emptyList(),
)

/** @param name what the person calls themselves, or empty. It is only on this phone, and so is [face]. */
data class ProfileState(
    val name: String,
    val apps: List<MadeHere>,
    val face: Int = 0,
    val social: Social? = null,
    /** Whom the person follows, by name. */ val following: Set<String> = emptySet(),
)

class ProfileActions(
    val settings: () -> Unit,
    val rename: (String) -> Unit,
    val open: (String) -> Unit,
    val make: () -> Unit,
    /** Gives the person another face. */ val newFace: () -> Unit = {},
    /** Hands the page to Android's share sheet. */ val share: () -> Unit = {},
    val follow: (name: String) -> Unit = {},
    /** Shows how an app does. Only called for one that others can have. */ val momentum: (id: String) -> Unit = {},
    /** Tells whether a panel is up, which the bar must not cover. */ val panel: (Boolean) -> Unit = {},
)

/** The longest name that is kept. */
const val LONGEST_NAME = 40

/** What stands under the name while nothing can be shared. It counts only what is on this phone. */
fun madeInWords(apps: Int): String = when (apps) {
    0 -> "No apps made yet"
    1 -> "1 app, only on this phone"
    else -> "$apps apps, only on this phone"
}

/** Who follows, by the names of those whose faces are shown. */
fun followedInWords(known: List<Person>, followers: Int): String {
    val names = known.take(2).map { it.name }
    val others = followers - names.size
    return when {
        names.isEmpty() -> "No followers yet"
        others <= 0 -> "Followed by " + names.joinToString(" and ")
        else -> "Followed by ${names.joinToString(", ")} and ${"%,d".format(others)} more"
    }
}

/**
 * You: a face and a name, the numbers and what is new while there are others, then the apps on the grid of Home.
 *
 * @param pictureArea told how large each app's picture is, in pixels.
 */
@Composable
fun ProfileScreen(
    state: ProfileState,
    actions: ProfileActions,
    top: @Composable () -> Unit = {},
    pictureArea: (id: String, IntSize) -> Unit = { _, _ -> },
    art: @Composable (id: String) -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(naming) {
        actions.panel(naming)
        onDispose { actions.panel(false) }
    }
    Frame(
        if (isShort()) "" else "You",
        bar = true,
        actions = {
            if (state.apps.isNotEmpty()) IconAction(R.drawable.ic_share, "Share your page", actions.share)
            IconAction(R.drawable.ic_tune, "Settings", actions.settings)
        },
    ) {
        val scroll = rememberScrollState()
        Scrolling(modifier = Modifier.softTop(scroll), state = scroll) {
            top()
            Who(state, actions.newFace) { naming = true }
            state.social?.let { social ->
                Numbers(social)
                Followers(social)
                if (social.days.isNotEmpty()) Days(social.days, Modifier.padding(top = Space.XL.dp), actions.momentum)
                Section("Your apps")
            }
            Grid(state.apps + null) { app, modifier ->
                if (app == null) MakeCard(state.apps.isEmpty(), modifier, actions.make)
                else Column(
                    modifier.tappable(if (app.measures.isEmpty()) "Open" else "See how it does") {
                        if (app.measures.isEmpty()) actions.open(app.id) else actions.momentum(app.id)
                    },
                ) {
                    Picture(Modifier.aspectRatio(SMALL_PICTURE).onSizeChanged { pictureArea(app.id, it) }) {
                        art(app.id)
                    }
                    val colors = LocalPlatformColors.current
                    val shared = app.stars != null && app.downloads != null
                    Words(app.name, if (shared) null else "Only you", colors.ink, colors.inkSoft)
                    if (shared) Row(Modifier.padding(start = 2.dp, top = 2.dp), Arrangement.spacedBy(Space.M.dp)) {
                        Count(R.drawable.ic_star, app.stars, "stars")
                        Count(R.drawable.ic_download, app.downloads, "downloads")
                    }
                }
            }
            state.social?.let { social ->
                if (social.measures.isNotEmpty()) {
                    Section("Momentum")
                    Measures(social.measures)
                }
                if (social.news.isNotEmpty()) {
                    Section("New")
                    for (one in social.news) NewsRow(
                        one,
                        one.by.name in state.following,
                        one.app?.let { { actions.momentum(it) } },
                    ) { actions.follow(one.by.name) }
                }
                Reviews(social.reviews) { actions.momentum(it.app) }
            }
        }
    }
    if (naming) NamePanel(state.name, { naming = false }) {
        actions.rename(it)
        naming = false
    }
}

/**
 * How one app does: its picture as on You, the numbers of the last two weeks, and what people did with it.
 *
 * @param news only what is about this app, as are [reviews].
 */
@Composable
fun MomentumScreen(
    app: MadeHere,
    news: List<News>,
    reviews: List<Review>,
    onBack: () -> Unit,
    onOpen: () -> Unit,
    art: @Composable () -> Unit,
) = Frame(app.name, onBack, bottom = { MainButton("Open", onOpen) }) {
    Scrolling {
        // As large as on You, so the same picture is sharp here.
        Row(Modifier.padding(bottom = Space.XL.dp), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
            Picture(Modifier.weight(1f).aspectRatio(SMALL_PICTURE), art)
            Column(Modifier.weight(1f).padding(start = Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
                app.stars?.let { Count(R.drawable.ic_star, it, "stars", large = true) }
                app.downloads?.let { Count(R.drawable.ic_download, it, "downloads", large = true) }
            }
        }
        if (app.measures.isNotEmpty()) Measures(app.measures)
        if (news.isNotEmpty()) {
            Section("New")
            for (one in news) NewsRow(one, following = false, onOpen = null, onFollow = {})
        }
        Reviews(reviews, onOpen = null)
    }
}

@Composable
private fun Who(state: ProfileState, onFace: () -> Unit, onName: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(bottom = Space.XL.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val haptics = rememberHaptics()
    // A new face pops up, so a tap is seen to have done something.
    val there = remember { Animatable(1f) }
    val still = reducedMotion()
    LaunchedEffect(state.face) {
        if (!still) {
            there.snapTo(0.86f)
            there.animateTo(1f, Motion.lively())
        }
    }
    Face(
        state.face,
        Modifier.size(76.dp).graphicsLayer {
            scaleX = there.value
            scaleY = there.value
        }.clip(CircleShape).tappable("Get another face") {
            haptics.tick()
            onFace()
        }.semantics { contentDescription = "Your face" },
    )
    Column(Modifier.weight(1f).tappable(if (state.name.isEmpty()) "Add your name" else "Change your name", onName)) {
        Text(
            state.name.ifEmpty { "Add your name" },
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Support(
            if (state.social == null) madeInWords(state.apps.size) else if (state.apps.size == 1) "Made 1 app"
            else "Made ${state.apps.size} apps",
        )
    }
}

/** Three numbers with their signs. They count up once, when the page is first seen. */
@Composable
private fun Numbers(social: Social) {
    var seen by rememberSaveable { mutableStateOf(false) }
    val still = reducedMotion()
    val part = remember { Animatable(if (seen || still) 1f else 0f) }
    LaunchedEffect(Unit) {
        seen = true
        part.animateTo(1f, tween(900, easing = Motion.standard))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.M.dp)) {
        for ((icon, number, what) in listOf(
            Triple(R.drawable.ic_download, social.downloads, "downloads"),
            Triple(R.drawable.ic_star, social.stars, "stars"),
            Triple(R.drawable.ic_people, social.followers, "followers"),
        )) Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "%,d %s".format(number, what) }) {
            Text(
                "%,d".format((number * part.value).roundToInt()),
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(15.dp), tint = LocalPlatformColors.current.inkSoft)
                Support(what)
            }
        }
    }
}

/** The faces of a few followers, one over the edge of the next. */
@Composable
private fun Followers(social: Social) = Row(
    Modifier.fillMaxWidth().padding(top = Space.L.dp),
    Arrangement.spacedBy(10.dp),
    Alignment.CenterVertically,
) {
    val ground = MaterialTheme.colorScheme.background
    Row(horizontalArrangement = Arrangement.spacedBy((-9).dp)) {
        for (person in social.known.take(3)) Face(
            person.face,
            Modifier.background(ground, CircleShape).padding(2.dp).size(26.dp),
        )
    }
    Support(followedInWords(social.known, social.followers), Modifier.weight(1f))
}

/** One thing that someone did. What it was is a sign on their face, and one that is about an app leads to it. */
@Composable
private fun NewsRow(news: News, following: Boolean, onOpen: (() -> Unit)?, onFollow: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(
        onOpen?.let {
            Modifier.tappable("See how it does", it)
        } ?: Modifier,
    ).padding(vertical = 9.dp),
    Arrangement.spacedBy(Space.M.dp),
    Alignment.CenterVertically,
) {
    val colors = LocalPlatformColors.current
    val ground = MaterialTheme.colorScheme.background
    Box(Modifier.size(48.dp)) {
        Face(news.by.face, Modifier.size(44.dp))
        Box(
            Modifier.align(Alignment.BottomEnd).size(22.dp).background(ground, CircleShape).padding(2.dp).background(
                colors.ink,
                CircleShape,
            ),
            Alignment.Center,
        ) {
            val sign = when (news.kind) {
                NewsKind.STAR -> R.drawable.ic_star
                NewsKind.REMIX -> R.drawable.ic_remix
                NewsKind.FOLLOW -> R.drawable.ic_plus
            }
            Icon(painterResource(sign), null, Modifier.size(12.dp), tint = ground)
        }
    }
    Column(Modifier.weight(1f)) {
        Text(news.by.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Support("${news.what} · ${news.ago}")
    }
    if (news.kind == NewsKind.FOLLOW) {
        SmallButton(
            if (following) "Following" else "Follow",
            onFollow,
            if (following) "Stop following ${news.by.name}" else "Follow ${news.by.name}",
        )
    }
}

/** What people wrote, in their own words. Under it stands who it was, and about which app where that isn't clear. */
@Composable
private fun Reviews(reviews: List<Review>, onOpen: ((Review) -> Unit)?) {
    if (reviews.isEmpty()) return
    Section("Reviews")
    Column(verticalArrangement = Arrangement.spacedBy(Space.XL.dp)) {
        for (one in reviews) Column(
            Modifier.fillMaxWidth().then(
                if (onOpen != null) Modifier.tappable("See how it does") { onOpen(one) } else Modifier,
            ),
        ) {
            Row(
                Modifier.clearAndSetSemantics { contentDescription = "${one.stars} of 5 stars" },
                Arrangement.spacedBy(3.dp),
            ) {
                val ink = LocalPlatformColors.current.ink
                repeat(5) {
                    Icon(
                        painterResource(R.drawable.ic_star),
                        null,
                        Modifier.size(16.dp),
                        tint = if (it < one.stars) ink else ink.copy(alpha = 0.18f),
                    )
                }
            }
            Text("“${one.words}”", Modifier.padding(vertical = Space.S.dp), style = MaterialTheme.typography.titleLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.S.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Face(one.by.face, Modifier.size(24.dp))
                Support(listOfNotNull(one.by.name, one.appName.takeIf { onOpen != null }, one.ago).joinToString(" · "))
            }
        }
    }
}

@Composable
private fun Count(@DrawableRes icon: Int, number: Int, what: String, large: Boolean = false) = Row(
    Modifier.clearAndSetSemantics { contentDescription = "%,d %s".format(number, what) },
    Arrangement.spacedBy(Space.XS.dp),
    Alignment.CenterVertically,
) {
    val soft = LocalPlatformColors.current.inkSoft
    Icon(painterResource(icon), null, Modifier.size(if (large) 18.dp else 13.dp), tint = soft)
    Text(
        "%,d".format(number),
        color = if (large) LocalPlatformColors.current.ink else soft,
        style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
    )
}

/**
 * A dot for each day, stronger the more was made. A column is a week, and the last dot is today. A tap on a day says
 * under the dots what was made then, and a second tap lets it go. The nearest dot is meant, because they are small.
 */
@Composable
private fun Days(days: List<Day>, modifier: Modifier, onApp: (id: String) -> Unit) {
    var at by rememberSaveable { mutableStateOf<Int?>(null) }
    val ink = LocalPlatformColors.current.ink
    val haptics = rememberHaptics()
    val made = days.count { it.work.isNotEmpty() }
    val weeks = (days.size + 6) / 7
    val chosen = at?.let(days::getOrNull)
    fun pick(day: Int?) {
        haptics.tick()
        at = day
    }
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(weeks / 7f)
                .pointerInput(days.size) {
                    detectTapGestures { tap ->
                        val step = size.width / weeks.toFloat()
                        val day = (tap.x / step).toInt().coerceIn(0, weeks - 1) * 7 + (tap.y / step).toInt().coerceIn(
                            0,
                            6,
                        )
                        if (day < days.size) pick(day.takeIf { it != at })
                    }
                }
                .semantics {
                    contentDescription = "$made days of making in the last $weeks weeks"
                    // A screen reader goes from one day with something in it to the next.
                    customActions = listOf(
                        CustomAccessibilityAction("Earlier day") {
                            days.indices.lastOrNull { it < (at ?: days.size) && days[it].work.isNotEmpty() }?.let {
                                pick(it)
                            } != null
                        },
                        CustomAccessibilityAction("Later day") {
                            days.indices.firstOrNull { it > (at ?: days.size) && days[it].work.isNotEmpty() }?.let {
                                pick(it)
                            } != null
                        },
                    )
                },
        ) {
            val step = size.width / weeks
            days.forEachIndexed { i, day ->
                val center = Offset(step * (i / 7 + 0.5f), step * (i % 7 + 0.5f))
                // The others step back while one is chosen.
                val back = if (at == null || at == i) 1f else 0.45f
                drawCircle(
                    ink.copy(alpha = floatArrayOf(0.1f, 0.4f, 0.7f, 1f)[day.work.size.coerceIn(0, 3)] * back),
                    step * (if (at == i) 0.3f else 0.38f),
                    center,
                )
                if (at == i) drawCircle(ink, step * 0.46f, center, style = Stroke(1.75.dp.toPx()))
            }
        }
        Row(Modifier.padding(top = Space.S.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            if (chosen == null) {
                Support("$made days of making", Modifier.weight(1f))
                Support("Today")
            } else {
                Text(chosen.date, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (chosen.work.isEmpty()) Support("A day off")
            }
        }
        for (one in chosen?.work.orEmpty()) Row(
            Modifier.fillMaxWidth().tappable("See how it does") { onApp(one.app) }.heightIn(min = 48.dp),
            Arrangement.spacedBy(Space.S.dp),
            Alignment.CenterVertically,
        ) { Text(one.words, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Grounds that the dark lines of a face can be seen on, in light and in dark. None is blue, because blue is a draft. */
private val FACES = listOf(0xFFFFC247, 0xFFFF8A5C, 0xFF7ED6A5, 0xFFF49AC1, 0xFFC6B5FF, 0xFFE8E2D4).map(::Color)
private val FACE_INK = Color(0xFF14181B)

/** How many faces there are before they repeat. */
val FACE_COUNT = FACES.size * 4 * 3

/** A small drawn face, always the same for the same number: a color, one of four kinds of eyes and one of three mouths. */
@Composable
fun Face(number: Int, modifier: Modifier = Modifier) = Canvas(modifier) {
    val n = number.mod(FACE_COUNT)
    val eyes = n / FACES.size % 4
    val u = size.minDimension
    val line = Stroke(u * 0.055f, cap = StrokeCap.Round)
    drawCircle(FACES[n % FACES.size])
    for (x in listOf(0.35f, 0.65f)) when (eyes) {
        0 -> drawCircle(FACE_INK, u * 0.055f, Offset(u * x, u * 0.43f))
        1 -> drawArc(
            FACE_INK,
            180f,
            180f,
            false,
            Offset(u * (x - 0.07f), u * 0.38f),
            Size(u * 0.14f, u * 0.13f),
            style = line,
        )
        2 -> {
            drawCircle(Color.White, u * 0.1f, Offset(u * x, u * 0.42f))
            drawCircle(FACE_INK, u * 0.05f, Offset(u * (x + 0.02f), u * 0.44f))
        }
        else -> if (x < 0.5f) drawCircle(FACE_INK, u * 0.055f, Offset(u * x, u * 0.43f)) else drawLine(
            FACE_INK,
            Offset(u * 0.58f, u * 0.43f),
            Offset(u * 0.72f, u * 0.43f),
            line.width,
            StrokeCap.Round,
        )
    }
    when (n / (FACES.size * 4)) {
        0 -> drawArc(FACE_INK, 20f, 140f, false, Offset(u * 0.34f, u * 0.44f), Size(u * 0.32f, u * 0.28f), style = line)
        1 -> drawArc(FACE_INK, 0f, 180f, true, Offset(u * 0.38f, u * 0.5f), Size(u * 0.24f, u * 0.26f))
        else -> drawLine(
            FACE_INK,
            Offset(u * 0.42f, u * 0.67f),
            Offset(u * 0.6f, u * 0.64f),
            line.width,
            StrokeCap.Round,
        )
    }
}

/** The next place on the grid. Blue, because there is no app in it yet. */
@Composable
private fun MakeCard(first: Boolean, modifier: Modifier, onMake: () -> Unit) = Box(
    modifier.tappable(onClick = onMake).aspectRatio(SMALL_PICTURE).draftFrame(overrun = 5.dp),
    Alignment.Center,
) {
    Text(
        if (first) "Make your first app" else "Make another",
        Modifier.padding(Space.M.dp),
        LocalPlatformColors.current.draftText,
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun NamePanel(name: String, onClose: () -> Unit, onSave: (String) -> Unit) = BottomPanel("Your name", onClose) {
    var typed by rememberSaveable { mutableStateOf(name) }
    val field = remember { FocusRequester() }
    val colors = LocalPlatformColors.current
    LaunchedEffect(field) { field.requestFocus() }
    Column(Modifier.imePadding()) {
        Support("Only on this phone.", Modifier.padding(bottom = Space.M.dp))
        BasicTextField(
            typed,
            { typed = it.take(LONGEST_NAME) },
            Modifier.fillMaxWidth().background(colors.sheetInset, MaterialTheme.shapes.medium).padding(Space.L.dp)
                .focusRequester(field).semantics { contentDescription = "Your name" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
            cursorBrush = SolidColor(colors.ink),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onSave(typed) }),
        )
        MainButton("Save", { onSave(typed) }, Modifier.padding(top = Space.L.dp))
    }
}
