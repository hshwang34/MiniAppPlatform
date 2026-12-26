package dev.miniapp.platform.homewidget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Android calls this when a widget is put on the home screen, resized or removed, and about twice an hour. */
@AndroidEntryPoint
class HomeWidgetReceiver : AppWidgetProvider() {
    @Inject lateinit var widgets: HomeWidgets

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = settle()

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = settle()

    override fun onDeleted(context: Context, ids: IntArray) = widgets.forget(ids)

    private fun settle() {
        // Kept alive until the pictures are handed over, or a few seconds have passed.
        val pending = goAsync()
        widgets.settle { pending.finish() }
    }
}
