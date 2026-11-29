package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/** One provider per size so each shows up in the launcher's widget picker (HANDOVER.md §7). */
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

/** 1x1: the phone as a filled square. */
class OneWidgetProvider : BaseWidgetProvider()

/** 2x1: the phone as a pill. */
class SmallWidgetProvider : BaseWidgetProvider()

/** 2x1: phone and watch as two squares. */
class PairWidgetProvider : BaseWidgetProvider()

/** 4x1: one pill per 110dp. */
class RowWidgetProvider : BaseWidgetProvider()

/** 2x2: phone plus the three lowest as squares. */
class GridWidgetProvider : BaseWidgetProvider()

/** 4x2: phone hero tile plus three accessory pills. */
class HeroWidgetProvider : BaseWidgetProvider()

/** 2x3: up to four pills with names and status lines. */
class TallWidgetProvider : BaseWidgetProvider()
