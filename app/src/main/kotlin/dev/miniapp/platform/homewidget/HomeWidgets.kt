package dev.miniapp.platform.homewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.annotation.MainThread
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Pressed
import dev.miniapp.core.WidgetButton
import dev.miniapp.core.WidgetFacts
import dev.miniapp.core.visibleText
import dev.miniapp.platform.MainActivity
import dev.miniapp.platform.R
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.logQuietly
import dev.miniapp.platform.web.WidgetPainter
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The size of a widget on the home screen as Android reports it, in dp. */
data class HomeWidgetSize(val widthDp: Int, val heightDp: Int) {
    /** What the app's widget page is told. The same border as between a small and a wide tile on Home. */
    val wide get() = widthDp >= WIDE_FROM_DP

    /** The picture's size in pixels. Never more than a phone's screen is wide, whatever the home screen says. */
    fun pixels(density: Float): Pair<Int, Int> =
        (widthDp * density).roundToInt().coerceIn(1, MOST_PIXELS) to (heightDp * density).roundToInt().coerceIn(
            1,
            MOST_PIXELS,
        )

    companion object {
        const val WIDE_FROM_DP = 250
        const val MOST_PIXELS = 2000
        /** Two cells by two, for a home screen that says nothing. */
        val USUAL = HomeWidgetSize(170, 136)

        /**
         * Android gives the smallest and the largest a widget can be. Upright it is as narrow and as high as it
         * gets, and on its side the other way round.
         */
        fun of(options: Bundle, upright: Boolean): HomeWidgetSize {
            val width =
                options.getInt(
                    if (upright) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
                    else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,
                )
            val height =
                options.getInt(
                    if (upright) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                    else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
                )
            return if (width > 0 && height > 0) HomeWidgetSize(width, height) else USUAL
        }
    }
}

/**
 * The widgets of mini-apps that the person put on the phone's home screen. Each shows the picture that its app's
 * `widget.html` drew, the same way a tile on Home does, and a tap opens the app. Nothing of the app runs on the home
 * screen: Android shows a picture that this process handed over.
 *
 * Where the picture shows a button, a tap on it comes here instead, and the app's own code for it runs in a page that
 * nobody sees. Only Android can send that tap: it holds a message that this process made, to a receiver nobody else
 * can reach.
 *
 * A picture is drawn again when the app's saved items change, and when Android asks, which it does about twice an
 * hour. So a new day, or light and dark, can take that long to show while MiniApps is closed.
 */
@Singleton
@MainThread
class HomeWidgets @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    private val pictures: WidgetPictures,
    private val painter: WidgetPainter,
) {
    private val chosen = context.getSharedPreferences("home_widgets", Context.MODE_PRIVATE)
    private val manager get() = AppWidgetManager.getInstance(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val oneAtATime = Mutex()
    private var watching = false
    /** The button of each widget that was tapped and isn't saved yet. */
    private val pressed = HashMap<Int, String>()

    /** The app that the person chose for a widget. Null until they did. */
    fun appOf(widgetId: Int): String? = chosen.getString(widgetId.toString(), null)

    fun choose(widgetId: Int, appId: String) {
        chosen.edit().putString(widgetId.toString(), appId).apply()
        settle {}
    }

    /** The person took these off the home screen. Their pictures show what someone saved, so they go as well. */
    fun forget(widgetIds: IntArray, done: () -> Unit) {
        chosen.edit().apply { widgetIds.forEach { remove(it.toString()) } }.apply()
        val left =
            manager.getAppWidgetIds(ComponentName(context, HomeWidgetReceiver::class.java)).toSet() - widgetIds.toSet()
        scope.launch {
            try {
                pictures.keepOnlyHomeWidgets(left)
            } catch (e: Exception) {
                logQuietly("HomeWidgets", e)
                // The next widget that is taken off tries again.
            } finally {
                done()
            }
        }
    }

    /** From then on every change in an app reaches its widgets. Does nothing while the home screen has none. */
    fun watch() {
        if (watching || chosen.all.isEmpty()) return
        watching = true
        merge(gateway.version, pictures.version, painter.stopped).conflate().onEach {
            try {
                update()
            } catch (e: Exception) {
                logQuietly("HomeWidgets", e)
                // The next change tries again.
            }
        }.launchIn(scope)
    }

    /**
     * Brings every widget up to date and waits a few seconds for pictures that have to be drawn first, because
     * Android may end this process right after [done].
     */
    fun settle(done: () -> Unit) {
        scope.launch {
            try {
                watch()
                withTimeoutOrNull(SETTLE_MILLIS) {
                    while (!update()) delay(AGAIN_MILLIS)
                }
            } catch (e: Exception) {
                logQuietly("HomeWidgets", e)
                // A widget keeps what it showed.
            } finally {
                done()
            }
        }
    }

    /**
     * The person tapped a button on a widget. It is marked at once and saved as soon as the app's code has run. More
     * taps until then count for nothing, so that a double tap doesn't log twice.
     */
    fun press(widgetId: Int, name: String, done: () -> Unit) {
        val appId = appOf(widgetId)
        if (appId == null || widgetId in pressed) return done()
        pressed[widgetId] = name
        // Android gives a receiver about ten seconds. What takes longer goes on without its protection.
        var told = false
        fun finish() {
            if (!told) done()
            told = true
        }
        scope.launch {
            delay(RECEIVER_MILLIS)
            finish()
        }
        scope.launch {
            val came = try {
                watch()
                update()
                painter.press(keyFor(widgetId, gateway.app(appId)), name)
            } catch (e: Exception) {
                logQuietly("HomeWidgets", e)
                Pressed.FAILED
            }
            pressed -= widgetId
            if (came != Pressed.SAVED) Toast.makeText(context, R.string.home_widget_not_saved, Toast.LENGTH_SHORT)
                .show()
            settle(::finish)
        }
    }

    /** @return true if every widget now shows its app as it is, or can't. */
    private suspend fun update(): Boolean = oneAtATime.withLock {
        val ids = manager.getAppWidgetIds(ComponentName(context, HomeWidgetReceiver::class.java))
        if (ids.none { appOf(it) != null }) return@withLock true
        val apps = gateway.board().associate { it.app.appId to it.app }
        var settled = true
        for (id in ids) {
            val appId = appOf(id) ?: continue
            val app = apps[appId]
            if (app == null) {
                show(id, null, null, null, context.getString(R.string.home_widget_removed))
                continue
            }
            val name = visibleText(app.name)
            if (!withContext(Dispatchers.IO) { painter.hasWidget(app) }) {
                show(id, app, null, null, name)
                continue
            }
            val key = keyFor(id, app)
            val kept = pictures.find(key)
            val picture = kept?.let {
                withContext(Dispatchers.IO) {
                    try {
                        it.open().use(BitmapFactory::decodeStream)
                    } catch (_: IOException) {
                        null
                    }
                }
            }
            if (kept?.current != true && !painter.isStopped(key)) {
                painter.request(key)
                settled = false
            }
            // An older picture stays until the new one is there. Without any, the app's name stands in.
            show(
                id,
                app,
                picture,
                kept?.facts,
                kept?.label?.takeIf { it.isNotBlank() && picture != null }?.let { "$name: $it" } ?: name,
            )
        }
        settled
    }

    private suspend fun keyFor(widgetId: Int, app: InstalledApp): WidgetKey {
        val now = context.resources.configuration
        val size =
            HomeWidgetSize.of(
                manager.getAppWidgetOptions(widgetId),
                now.orientation != Configuration.ORIENTATION_LANDSCAPE,
            )
        val (width, height) = size.pixels(context.resources.displayMetrics.density)
        return WidgetKey(
            app.appId, app.revision, gateway.tileStamp(app.appId), LocalDate.now().toString(),
            dark = now.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
            textSize = (now.fontScale * NORMAL_TEXT).roundToInt(),
            wide = size.wide, width = width, height = height, where = WidgetKey.onHomeScreen(widgetId),
        )
    }

    private fun show(widgetId: Int, app: InstalledApp?, picture: Bitmap?, facts: WidgetFacts?, words: String) {
        val views = RemoteViews(context.packageName, R.layout.home_widget)
        views.setTextViewText(R.id.words, words)
        views.setViewVisibility(R.id.picture, if (picture != null) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.words, if (picture != null) View.GONE else View.VISIBLE)
        if (picture != null) views.setImageViewBitmap(R.id.picture, picture)
        // One in pieces has the wallpaper between them.
        val whole = picture == null || facts?.pieces.isNullOrEmpty()
        views.setInt(android.R.id.background, "setBackgroundResource", if (whole) R.drawable.home_widget_ground else 0)
        views.setBoolean(android.R.id.background, "setClipToOutline", whole)
        val buttons = facts?.buttons.orEmpty().takeIf { picture != null && app != null }.orEmpty()
        PLACES.forEachIndexed { i, (place, view) ->
            val button = buttons.getOrNull(i)
            views.setViewVisibility(place, if (button != null) View.VISIBLE else View.GONE)
            if (button != null) show(views, widgetId, place, view, button, picture!!)
        }
        // What the app says its picture shows, as on Home.
        views.setContentDescription(android.R.id.background, words)
        val open = if (app != null) Shortcuts.intent(context, app.appId) else Intent(context, MainActivity::class.java)
        views.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(
                context,
                widgetId,
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        manager.updateAppWidget(widgetId, views)
    }

    private fun show(views: RemoteViews, widgetId: Int, place: Int, view: Int, button: WidgetButton, picture: Bitmap) {
        val wide = picture.width * button.width
        val high = picture.height * button.height
        views.setViewPadding(
            place,
            (picture.width * button.left).roundToInt(),
            (picture.height * button.top).roundToInt(),
            (picture.width * (1 - button.left) - wide).roundToInt(),
            (picture.height * (1 - button.top) - high).roundToInt(),
        )
        views.setViewOutlinePreferredRadius(view, button.round * minOf(wide, high) / 2, TypedValue.COMPLEX_UNIT_PX)
        views.setInt(
            view,
            "setBackgroundResource",
            if (pressed[widgetId] == button.name) R.drawable.home_widget_pressed else 0,
        )
        views.setContentDescription(view, button.label)
        views.setOnClickPendingIntent(view, HomeWidgetReceiver.press(context, widgetId, button.name))
    }

    private companion object {
        val PLACES = listOf(
            R.id.place_0 to R.id.button_0,
            R.id.place_1 to R.id.button_1,
            R.id.place_2 to R.id.button_2,
            R.id.place_3 to R.id.button_3,
        )
        const val RECEIVER_MILLIS = 9_000L
        /** A receiver gets about ten seconds. A widget draws in about one. */
        const val SETTLE_MILLIS = 8_000L
        const val AGAIN_MILLIS = 400L
    }
}
