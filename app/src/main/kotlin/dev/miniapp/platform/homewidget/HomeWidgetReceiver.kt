package dev.miniapp.platform.homewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Android calls this when a widget is put on the home screen, resized or removed, and about twice an hour. */
@AndroidEntryPoint
class HomeWidgetReceiver : AppWidgetProvider() {
    @Inject lateinit var widgets: HomeWidgets

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != PRESS) return
        val name = intent.getStringExtra(NAME) ?: return
        val pending = goAsync()
        widgets.press(
            intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
            name,
        ) { pending.finish() }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = settle()

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        settle()

    override fun onDeleted(context: Context, ids: IntArray) {
        val pending = goAsync()
        widgets.forget(ids) { pending.finish() }
    }

    private fun settle() {
        // Kept alive until the pictures are handed over, or a few seconds have passed.
        val pending = goAsync()
        widgets.settle { pending.finish() }
    }

    companion object {
        private const val PRESS = "dev.miniapp.platform.homewidget.PRESS"
        private const val NAME = "name"

        /** What the home screen sends when a widget's button is tapped. It can't be changed, and reaches only this receiver. */
        fun press(context: Context, widgetId: Int, name: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(PRESS, Uri.fromParts("widget", widgetId.toString(), name), context, HomeWidgetReceiver::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId).putExtra(NAME, name)
                // The person is waiting.
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
