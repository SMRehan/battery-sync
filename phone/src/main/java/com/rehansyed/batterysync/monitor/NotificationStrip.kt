package com.rehansyed.batterysync.monitor

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.HistorySample
import com.rehansyed.batterysync.shared.NotificationText
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.Span
import com.rehansyed.batterysync.ui.ChartFamily
import com.rehansyed.batterysync.ui.Forecast
import com.rehansyed.batterysync.ui.LevelChartColors
import com.rehansyed.batterysync.ui.LevelChartLayout
import com.rehansyed.batterysync.ui.LevelChartSpec
import com.rehansyed.batterysync.ui.LevelSeries
import com.rehansyed.batterysync.ui.drawLevelChart
import com.rehansyed.batterysync.ui.theme.batteryColorScheme
import com.rehansyed.batterysync.ui.theme.batteryColors
import com.rehansyed.batterysync.ui.theme.isNightMode

/**
 * The chart in the expanded notification (HANDOVER §6): the same drawing as the History page's level chart
 * ([drawLevelChart]): the level line, the charging periods filled and hatched under it, the dashed forecast, the
 * now-line and the "Charge" and "Screen" strips, in the History colours (the app's Material scheme, in the
 * system's light or dark mode). The small size drops the value labels, the "+N%" chips and the x ticks (the marks
 * row under the chart says the times). While charging, a dashed marker shows the alarm level's time.
 */
object NotificationStrip {
    const val WIDTH_DP = 340f
    /**
     * 45dp under 1.15 text: a plot of about 18dp (45 - 4 above - 23 for the two strips), the most the expanded view's 256dp budget
     * holds with three rows of two-line device cells (NotifBudget.STRIP_DP).
     */
    const val HEIGHT_DP = 45f

    /** 40dp from 1.15 text on (a plot of about 13dp): the strip must not grow while the text does (NotifBudget.STRIP_COMPACT_DP). */
    const val COMPACT_HEIGHT_DP = 40f
    private const val MIN_HISTORY_MS = 30 * 60_000L
    private const val MIN_FUTURE_MS = 60 * 60_000L
    private const val MAX_FUTURE_MS = 6 * 3_600_000L
    private const val DEFAULT_FUTURE_MS = 90 * 60_000L
    private const val GAP_MS = 45 * 60_000L
    private const val MAX_POINTS = 240

    /** The small layout: no x ticks, value labels or chips; compact fonts, strips and gutter. */
    internal fun layout(screenStrip: Boolean) = LevelChartLayout(
        leftDp = 38f, rightDp = 6f, topDp = 4f,
        // Room under the plot for the strips: offset 4 + 5 + (gap 4 + 5) + 1.
        bottomDp = if (screenStrip) 23f else 14f,
        axisSp = 9f, stripSp = 9f, stripDp = 5f, stripGapDp = 4f, stripOffsetDp = 4f,
        // The plot is ~18 dp tall (45 dp strip; ~13 dp in the 40 dp compact strip): three y labels (100 / 50 / 0) would crowd it, the grid lines carry the scale.
        gridLabels = false, xTicks = false, valueLabels = false,
        // Screen-on is shown only in the "Screen" strip under the plot, never as a band inside the plot.
        plotScreenBand = false,
    )

    /**
     * The chart's data for the last [NotificationText.STRIP_WINDOW_MS] of [samples] (oldest first) plus the
     * forecast, as the same [LevelChartSpec] the History page draws from. Pure, so it can be unit tested.
     *
     * @param level the phone's level now.
     * @param forecastMinutes minutes until [forecastLevel] is reached, or null for no forecast.
     * @param alarmMarker draw the dashed alarm marker at the end of the forecast (charging).
     */
    internal fun spec(
        samples: List<HistorySample>,
        nowMs: Long,
        level: Int,
        forecastMinutes: Int?,
        forecastLevel: Int?,
        alarmMarker: Boolean,
    ): LevelChartSpec {
        val window = NotificationText.inWindow(samples, nowMs)
        val full = window.map { ReadingPoint(it.timestampMs, it.level, it.charging, it.screenOn) }
        val last = window.lastOrNull()
        // The spans come from every reading, the line from the thinned ones (the thinning keeps charging changes only).
        val nowPoint = ReadingPoint(nowMs, level.coerceIn(0, 100), last?.charging ?: alarmMarker, last?.screenOn)
        val withNow = if (last == null || last.timestampMs < nowMs) full + nowPoint else full
        val charging: List<Span> = DrainMath.spans(withNow) { it.charging }
        val screen = DrainMath.spans(withNow) { it.screenOn == true }
        val hasScreen = window.any { it.screenOn != null }
        val line = NotificationText.downsample(window, MAX_POINTS)
            .map { ReadingPoint(it.timestampMs, it.level, it.charging, it.screenOn) }
            .let { if (last == null || last.timestampMs < nowMs) it + nowPoint else it }

        val lo = minOf(line.firstOrNull()?.timestampMs ?: (nowMs - MIN_HISTORY_MS), nowMs - MIN_HISTORY_MS)
        val forecastMs = forecastMinutes?.takeIf { it > 0 }?.let { it * 60_000L }
        val future = (forecastMs ?: DEFAULT_FUTURE_MS).coerceIn(MIN_FUTURE_MS, MAX_FUTURE_MS)
        val forecast = if (forecastMs != null && forecastLevel != null) {
            Forecast(nowMs, level.coerceIn(0, 100), nowMs + forecastMs, forecastLevel.coerceIn(0, 100), label = "")
        } else null
        return LevelChartSpec(
            series = listOf(LevelSeries(line)),
            startMs = lo, endMs = nowMs + future,
            charging = charging, screenOn = screen, showScreenStrip = hasScreen,
            forecast = forecast, nowMs = nowMs, chips = false, holeMs = GAP_MS,
            markerMs = if (alarmMarker && forecastMs != null && forecastMs <= future) nowMs + forecastMs else null,
            layout = layout(hasScreen),
        )
    }

    /** The plot's height in a strip of [heightDp] (what the strip leaves above the "Charge" and "Screen" strips and below the top margin). */
    internal fun plotDp(heightDp: Float, screenStrip: Boolean): Float = heightDp - layout(screenStrip).topDp - layout(screenStrip).bottomDp

    /** [heightDp] is [HEIGHT_DP], or [COMPACT_HEIGHT_DP] from 1.15 text on. */
    fun render(
        context: Context,
        samples: List<HistorySample>,
        nowMs: Long,
        level: Int,
        forecastMinutes: Int?,
        forecastLevel: Int?,
        alarmMarker: Boolean,
        heightDp: Float = HEIGHT_DP,
    ): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (WIDTH_DP * d).toInt().coerceAtLeast(2)
        val h = (heightDp * d).toInt().coerceAtLeast(2)
        val spec = spec(samples, nowMs, level, forecastMinutes, forecastLevel, alarmMarker)
        val colors = LevelChartColors.of(batteryColorScheme(context, isNightMode(context)), ChartFamily.SELF, batteryColors(context, isNightMode(context)))
        // Text sizes are fixed (font scale 1): the bitmap is scaled to the notification's width, not to the user's text size.
        val density = Density(d, 1f)
        val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr)
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat())) {
            drawLevelChart(spec, colors, measurer)
        }
        return image.asAndroidBitmap()
    }
}
