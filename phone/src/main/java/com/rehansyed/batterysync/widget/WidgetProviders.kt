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

/** 1x1: the most important other device as a filled square (the phone when it is the only one, or when set to Always). */
class OneWidgetProvider : BaseWidgetProvider()

/** 2x1: the two most important other devices (icon over percentage). */
class SmallWidgetProvider : BaseWidgetProvider()

/** 2x1: phone and watch as two squares. */
class PairWidgetProvider : BaseWidgetProvider()

/** 4x1: up to five cards, icon over percentage. */
class RowWidgetProvider : BaseWidgetProvider()

/** 2x2: up to six cards in two columns. */
class GridWidgetProvider : BaseWidgetProvider()

/** 4x2: phone hero tile plus three accessory pills. */
class HeroWidgetProvider : BaseWidgetProvider()

/** 4x2: up to six devices in two columns (Round 4); the hero above keeps the big phone tile. */
class WideWidgetProvider : BaseWidgetProvider()

/** 2x3: up to six cards in one column, with names. */
class TallWidgetProvider : BaseWidgetProvider()
