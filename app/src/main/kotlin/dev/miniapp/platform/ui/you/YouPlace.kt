package dev.miniapp.platform.ui.you

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.miniapp.core.BoardApp
import dev.miniapp.core.visibleText
import dev.miniapp.design.ProblemCard
import dev.miniapp.platform.BuildConfig
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.MomentumRoute
import dev.miniapp.platform.ui.SettingsRoute
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.back
import dev.miniapp.platform.ui.home.today
import dev.miniapp.platform.ui.open
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.Frame
import dev.miniapp.screens.MadeHere
import dev.miniapp.screens.MomentumScreen
import dev.miniapp.screens.ProfileActions
import dev.miniapp.screens.ProfileScreen
import dev.miniapp.screens.ProfileState
import dev.miniapp.screens.SavedFace
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.WidgetPicture
import dev.miniapp.screens.isShort
import kotlin.math.roundToInt

@Composable
fun YouPlace(
    navigation: NavController,
    onMake: () -> Unit,
    onPanel: (Boolean) -> Unit = {},
    model: YouViewModel = hiltViewModel(),
) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val name by model.name.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val made = apps ?: return Frame(if (isShort()) "" else "You", bar = true) {
        problem?.let {
            Scrolling {
                Failed(it) {
                    model.dismissProblem()
                    model.load()
                }
            }
        }
    }
    val sizes = remember { mutableStateMapOf<String, IntSize>() }
    val day = today()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    for (one in made) key(one.app.appId) {
        val look = sizes[one.app.appId]?.let { ProfileLook(day, dark, textSize, it) }
        LaunchedEffect(look) { if (look != null) model.look(one.app.appId, look) }
    }
    val face by model.face.collectAsStateWithLifecycle()
    val following by model.following.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val own = profile(name, made, face, following)
    ProfileScreen(
        own.asShown(),
        ProfileActions(
            settings = {
                navigation.open(SettingsRoute)
            }, rename = model::rename, open = { navigation.open(AppRoute(it)) }, make = onMake,
            newFace = model::newFace, share = { context.sharePage(pageInWords(own)) }, follow = model::follow,
            momentum = { navigation.open(MomentumRoute(it)) }, panel = onPanel,
        ),
        top = { ProblemCard(problem, model::dismissProblem) },
        pictureArea = { id, size -> if (size.width > 0 && size.height > 0) sizes[id] = size },
    ) { id ->
        ProfileArt(model.faces[id])
    }
}

@Composable
private fun ProfileArt(face: ProfileFace?) {
    when (face) {
        // An old picture never looks current.
        is ProfileFace.Widget -> Box(Modifier.fillMaxSize().alpha(if (face.current) 1f else 0.3f)) {
            WidgetPicture(face.image)
        }
        is ProfileFace.Screen -> AppPicture(face.image)
        is ProfileFace.Words -> SavedFace(face.line)
        null -> Unit
    }
}

private fun profile(name: String, made: List<BoardApp>, face: Int, following: Set<String>) =
    ProfileState(name, made.map { MadeHere(it.app.appId, visibleText(it.app.name)) }, face, following = following)

/** Nobody can share an app yet, so a build that people get never shows the examples. */
private fun ProfileState.asShown() = if (BuildConfig.DEBUG) withExamples() else this

/** @param model the one of You, so the picture is the one that was just tapped. */
@Composable
fun MomentumPlace(appId: String, navigation: NavController, model: YouViewModel) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val state = profile("", apps ?: return, 0, emptySet()).asShown()
    val app = state.apps.find { it.id == appId } ?: return
    MomentumScreen(
        app,
        state.social?.news.orEmpty().filter { it.app == appId },
        state.social?.reviews.orEmpty().filter { it.app == appId },
        navigation::back,
        { navigation.open(AppRoute(appId)) },
    ) { ProfileArt(model.faces[appId]) }
}

/** What is shared of the page: only what is true, so never an example. */
internal fun pageInWords(state: ProfileState): String =
    (if (state.name.isEmpty()) "I make" else "${state.name} makes") + " small apps with MiniApps: " + state.apps.joinToString(
        ", ",
    ) { it.name }

/** The person picks who gets it, or nobody. */
private fun Context.sharePage(words: String) = startActivity(
    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words), null),
)
