package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/** Redraws on the system's update, a resize and the first placement. */
abstract class BaseWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.updateFromSystem(context, goAsync())
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        WidgetUpdater.updateFromSystem(context, goAsync())
    }

    /** A removed widget takes its settings with it. */
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val config = WidgetConfig.of(context)
        appWidgetIds.forEach(config::clear)
    }

    override fun onEnabled(context: Context) {
        WidgetUpdater.updateFromSystem(context, goAsync())
    }
}

/**
 * The one battery-sync widget. Resize it from a 1x1 tile to a full-screen list: [WidgetRenderer.renderFor] picks the tile design and the grid for the
 * size it has ([com.rehansyed.batterysync.shared.WidgetBuckets]).
 */
class BatteryWidgetProvider : BaseWidgetProvider()
