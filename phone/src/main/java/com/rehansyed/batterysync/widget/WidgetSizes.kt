package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF

/**
 * The sizes (dp) one placed widget can be shown at, read from the options the launcher reports.
 *
 * Android 12+ lists them all in `OPTION_APPWIDGET_SIZES` (portrait and landscape), which is what a responsive `RemoteViews` is keyed by.
 * Android 8-11 reports the minimum and maximum: the widget is its minimum width by its maximum height in portrait, and the maximum width
 * by the minimum height in landscape.
 */
internal object WidgetSizes {
    /** A responsive RemoteViews takes at most this many views. */
    const val MAX_SIZES = 16

    /** A 4x2 on a typical phone: used before the launcher has reported a size (the picker, the first update). */
    const val DEFAULT_WIDTH_DP = 336
    const val DEFAULT_HEIGHT_DP = 184

    fun of(options: Bundle?, orientation: Int): List<SizeF> {
        if (options == null) return emptyList()
        if (Build.VERSION.SDK_INT >= 31) {
            val listed = options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
                ?.filter { it.width > 0f && it.height > 0f }?.distinct()
            if (!listed.isNullOrEmpty()) return listed.take(MAX_SIZES)
        }
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        val portrait = minW to maxH
        val landscape = maxW to minH
        val pick = if (orientation == Configuration.ORIENTATION_LANDSCAPE) landscape else portrait
        val other = if (pick === portrait) landscape else portrait
        return listOf(pick, other).filter { (w, h) -> w > 0 && h > 0 }.map { (w, h) -> SizeF(w.toFloat(), h.toFloat()) }.distinct()
    }
}
