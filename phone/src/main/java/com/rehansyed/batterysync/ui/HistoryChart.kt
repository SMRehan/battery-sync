package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.shared.BudPart
import com.rehansyed.batterysync.shared.ConnectionLevel
import com.rehansyed.batterysync.shared.BudsSeries
import com.rehansyed.batterysync.shared.ChartLabels
import com.rehansyed.batterysync.shared.ChargePeriod
import com.rehansyed.batterysync.shared.DayTotals
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.shared.LabelArea
import com.rehansyed.batterysync.shared.LabelBox
import com.rehansyed.batterysync.shared.LabelRequest
import com.rehansyed.batterysync.shared.Pt
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.Span
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val weekdayFmt = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val monthTickFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** The connection level a chart is drawn in (DESIGN.md "Battery families"): the device itself, a direct Bluetooth device, a relayed one. */
typealias ChartFamily = ConnectionLevel

/** The level the selected device is drawn in: its own connection level, the phone when it is not in [HistoryUi.devices]. */
val HistoryUi.chartFamily: ChartFamily
    get() = devices.firstOrNull { it.deviceId == selected }?.let { ConnectionLevel.of(it) }
        ?: if (kind == DeviceKind.PHONE) ConnectionLevel.SELF else ConnectionLevel.DIRECT

/** An x-axis label: where it sits and what it says. */
data class ChartTick(val ms: Long, val text: String)

/** Ticks for a day (00 06 12 18 24), a week (weekday names centred in each day) or a month (every sixth day). */
fun historyTicks(range: HistoryRange, startMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<ChartTick> {
    val startDate = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
    return when (range) {
        HistoryRange.DAY -> listOf(0, 6, 12, 18, 24).map { h ->
            ChartTick(startDate.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli(), "%02d".format(h))
        }
        HistoryRange.WEEK -> (0 until 7).map { i ->
            val d = startDate.plusDays(i.toLong())
            ChartTick(d.atStartOfDay(zone).toInstant().toEpochMilli() + 12 * 3_600_000L, d.format(weekdayFmt))
        }
        HistoryRange.MONTH -> (0 until 30 step 6).map { i ->
            val d = startDate.plusDays(i.toLong())
            ChartTick(d.atStartOfDay(zone).toInstant().toEpochMilli(), d.format(monthTickFmt))
        }
    }
}

/** Text alternative summary for the chart (the sessions list under it carries the detail). */
fun historyChartDescription(name: String, ui: HistoryUi): String {
    if (ui.range == HistoryRange.WEEK && ui.points.isNotEmpty()) {
        return "Charged and used per day for $name, ${ui.dateLabel}: charged ${Math.round(ui.chargedPct)}%, used ${Math.round(ui.usedPct)}%"
    }
    val pts = ui.points
    if (pts.isEmpty()) return "Battery level for $name, ${ui.dateLabel}: no readings"
    val low = pts.minBy { it.level }
    val partsCharging = if (ui.bluetooth) ui.budsPlot?.chargingParts.orEmpty() else emptyList()
    return "Battery level for $name, ${ui.dateLabel}: from ${pts.first().level}% to ${pts.last().level}%, lowest ${low.level}%, " +
        "${ui.sessions.size} charges" + (ui.forecast?.let { ", forecast ${it.label}" } ?: "") +
        (if (partsCharging.isEmpty()) "" else ", charging shown for ${partsCharging.joinToString(" and ") { it.label.lowercase() }}")
}

/**
 * The History page's chart: the daily bars for a week, the level chart otherwise. A device page draws the same chart over
 * a rolling window (3 hours, 24 hours, 3 days) by passing its own [ticks] and, for a window over a day, a wider [holeMs].
 */
@Composable
fun HistoryChart(
    ui: HistoryUi, name: String, modifier: Modifier = Modifier,
    ticks: List<ChartTick> = historyTicks(ui.range, ui.startMs), holeMs: Long? = null,
) {
    val family = ui.chartFamily
    if (ui.range == HistoryRange.WEEK) {
        DailyBars(ui.days, family, historyTicks(ui.range, ui.startMs).map { it.text }, historyChartDescription(name, ui), modifier)
        return
    }
    val bluetooth = ui.bluetooth
    // Earbuds with per-part readings: one chart, a line for each part that has data (Left, Right, Case).
    val plot = ui.budsPlot
    val partsSeries = if (bluetooth && plot != null && plot.hasParts) plot.series.map { sr ->
        val style = budPartStyle(sr.part)
        LevelSeries(sr.points.map { ReadingPoint(it.timestampMs, it.level, false, null) }, style.color, style.dashed, sr.charging, sr.part.label)
    } else null
    LevelChart(
        seriesOverride = partsSeries,
        points = if (bluetooth) HistoryChartMath.bluetoothDots(ui.points, ui.startMs, ui.endMs).map { ReadingPoint(it.timestampMs, it.level, false, null) } else ui.points,
        startMs = ui.startMs, endMs = ui.endMs, nowMs = ui.nowMs, family = family, charging = ui.charging,
        screenOn = if (ui.kind == DeviceKind.PHONE) ui.screenOn else emptyList(),
        showScreenStrip = ui.kind == DeviceKind.PHONE && ui.hasScreenData,
        forecast = ui.forecast, ticks = ticks, dots = bluetooth, filled = ui.filled,
        chips = ui.range == HistoryRange.DAY,
        holeMs = holeMs ?: if (partsSeries != null) BudsSeries.DEFAULT_HOLE_MS else if (bluetooth) Long.MAX_VALUE else if (ui.range == HistoryRange.DAY) 30 * 60_000L else 3 * 3_600_000L,
        description = historyChartDescription(name, ui), modifier = modifier,
    )
}

/** Tone of one earbuds part: Left is the accessory colour, Right its neighbour, Case a dashed neutral. */
internal data class PartStyle(val color: Color, val dashed: Boolean)

@Composable
internal fun budPartStyle(part: BudPart): PartStyle {
    val s = MaterialTheme.colorScheme
    return when (part) {
        BudPart.LEFT -> PartStyle(s.tertiary, false)
        BudPart.RIGHT -> PartStyle(s.secondary, false)
        BudPart.CASE -> PartStyle(s.onSurfaceVariant, true)
    }
}

private data class FamilyColors(val line: Color, val container: Color, val onLine: Color)

@Composable
private fun familyColors(family: ChartFamily): FamilyColors {
    val r = LocalBatteryColors.current.roles(family)
    return FamilyColors(r.line, r.track, r.statusGlyph)
}

/**
 * The level chart (356x214 dp at 412 dp width; gutter 46, top 18, bottom 52). Reusable for any window: History
 * passes a day, a session page passes the session's own window. Charging periods are filled and hatched under the
 * line, and the "Charge" / "Screen" strips under the axis show charging and screen-on periods (screen-on is never drawn on the plot).
 *
 * @param nowMs draws the now-line when inside the window; null hides it.
 * @param showScreenStrip draw the "Screen" strip (phone only).
 * @param dots Bluetooth reading mode: a 3.5 dp dot per reading joined by a 2 dp line.
 * @param chips "+N%" chip above every charging period of at least an hour.
 * @param holeMs readings further apart than this are a gap (flat and solid when level and charge state match, else dashed with a "no data" mark).
 */
@Composable
fun LevelChart(
    points: List<ReadingPoint>,
    startMs: Long,
    endMs: Long,
    family: ChartFamily,
    charging: List<Span>,
    ticks: List<ChartTick>,
    description: String,
    modifier: Modifier = Modifier,
    nowMs: Long? = null,
    screenOn: List<Span> = emptyList(),
    showScreenStrip: Boolean = false,
    forecast: Forecast? = null,
    dots: Boolean = false,
    chips: Boolean = true,
    holeMs: Long = 30 * 60_000L,
    seriesOverride: List<LevelSeries>? = null,
    filled: List<Span> = emptyList(),
) {
    val measurer = rememberTextMeasurer()
    val colors = LevelChartColors.of(MaterialTheme.colorScheme, family, LocalBatteryColors.current)
    val spec = LevelChartSpec(
        series = seriesOverride ?: listOf(LevelSeries(points)), startMs = startMs, endMs = endMs, charging = charging, ticks = ticks, nowMs = nowMs,
        screenOn = screenOn, showScreenStrip = showScreenStrip, forecast = forecast, dots = dots, chips = chips, holeMs = holeMs, filled = filled,
    )
    Canvas(modifier.fillMaxWidth().height(214.dp).semantics { contentDescription = description }) {
        drawLevelChart(spec, colors, measurer)
    }
}

/** Daily bars for the week: charged (the family's charge fill) next to used (the family colour). */
@Composable
fun DailyBars(days: List<DayTotals>, family: ChartFamily, labels: List<String>, description: String, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val roles = LocalBatteryColors.current.roles(family)
    val used = familyColors(family).line
    val grid = MaterialTheme.colorScheme.outlineVariant
    val axis = BatteryType.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    val vmax = HistoryChartMath.barAxisMax(days.maxOfOrNull { maxOf(it.chargedPct, it.usedPct) } ?: 0.0).toFloat()
    Canvas(modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = description }) {
        val left = 38.dp.toPx(); val right = 6.dp.toPx(); val top = 10.dp.toPx(); val bottom = 22.dp.toPx()
        val pw = size.width - left - right; val ph = size.height - top - bottom
        listOf(0f, vmax / 2, vmax).forEach { v ->
            val yy = top + ph * (1 - v / vmax)
            drawLine(grid, Offset(left, yy), Offset(size.width - right, yy), 1.dp.toPx(),
                pathEffect = if (v == 0f) null else PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())))
            val t = measurer.measure("${v.toInt()}%", axis)
            drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, yy - t.size.height / 2f))
        }
        val n = days.size.coerceAtLeast(1)
        val slot = pw / n
        days.forEachIndexed { i, d ->
            val x0 = left + i * slot
            listOf(d.chargedPct to roles.chargeFill, d.usedPct to used).forEachIndexed { j, (v, color) ->
                val bh = (ph * (v / vmax).toFloat()).coerceAtLeast(if (v > 0) 2.dp.toPx() else 0f)
                if (bh > 0f) drawRoundRect(color, Offset(x0 + slot * (0.16f + 0.36f * j), top + ph - bh), Size(slot * 0.32f, bh), CornerRadius(3.dp.toPx()))
            }
            labels.getOrNull(i)?.let { text ->
                val t = measurer.measure(text, axis)
                drawText(t, topLeft = Offset(x0 + slot / 2f - t.size.width / 2f, size.height - t.size.height))
            }
        }
    }
}

/** Key for the chart: a mark and a word per series, in full-strength colours. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryLegend(
    showForecast: Boolean, showScreen: Boolean, modifier: Modifier = Modifier,
    family: ChartFamily = ChartFamily.SELF, week: Boolean = false, bluetoothText: String? = null,
    parts: List<BudPart> = emptyList(), chargingParts: List<BudPart> = emptyList(), showFilled: Boolean = false,
) {
    val fc = familyColors(family)
    val tertiary = MaterialTheme.colorScheme.tertiary
    val gapColor = MaterialTheme.colorScheme.surfaceContainer
    val charge = LocalBatteryColors.current.roles(family).chargeFill
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            week -> {
                Key("Charged") { Canvas(Modifier.width(18.dp).height(8.dp)) { drawRoundRect(charge, size = size, cornerRadius = CornerRadius(2.dp.toPx())) } }
                Key("Used") { Canvas(Modifier.width(18.dp).height(8.dp)) { drawRoundRect(fc.line, size = size, cornerRadius = CornerRadius(2.dp.toPx())) } }
            }
            parts.isNotEmpty() && !week -> {
                parts.forEach { part ->
                    val style = budPartStyle(part)
                    Key(part.label) {
                        Canvas(Modifier.width(22.dp).height(10.dp)) {
                            val cy = size.height / 2
                            drawLine(style.color, Offset(0f, cy), Offset(size.width, cy), 2.dp.toPx(), cap = StrokeCap.Round,
                                pathEffect = if (style.dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())) else null)
                            drawCircle(style.color, 3.dp.toPx(), Offset(size.width / 2f, cy))
                        }
                    }
                }
                if (chargingParts.isNotEmpty()) {
                    val ink = MaterialTheme.colorScheme.onSurfaceVariant
                    Key("Charging") { HatchSwatch(FamilyColors(line = ink, container = ink.copy(alpha = 0.18f), onLine = MaterialTheme.colorScheme.surface)) }
                    Text(
                        "Hatched: charging. Left and right charge in the case; the case charges on its charger.",
                        style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            bluetoothText != null -> {
                Key("Bluetooth reading") { Canvas(Modifier.width(18.dp).height(10.dp)) { drawCircle(fc.line, 4.dp.toPx(), Offset(size.width / 2f, size.height / 2f)) } }
                Text(bluetoothText, style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            else -> {
                Key("Level") { Canvas(Modifier.width(18.dp).height(8.dp)) { drawLine(fc.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx()) } }
                if (showForecast) Key("Forecast") {
                    Canvas(Modifier.width(18.dp).height(8.dp)) {
                        drawLine(fc.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
                    }
                }
                Key("Charging") { HatchSwatch(fc) }
                if (showFilled) Key("Filled by Home Assistant") {
                    Canvas(Modifier.width(18.dp).height(8.dp)) {
                        drawLine(fc.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx())
                        var gx = 4.dp.toPx()
                        while (gx < size.width) { drawLine(gapColor, Offset(gx, size.height / 2), Offset(gx + 3.dp.toPx(), size.height / 2), 3.5.dp.toPx()); gx += 7.dp.toPx() }
                    }
                }
                if (showScreen) Key("Screen on") { Canvas(Modifier.width(18.dp).height(8.dp)) { drawRoundRect(tertiary, size = size, cornerRadius = CornerRadius(2.dp.toPx())) } }
            }
        }
    }
}

/** 18 x 12 dp swatch: the charging area's fill and hatching inside a family-colour border. */
@Composable
private fun HatchSwatch(fc: FamilyColors) {
    Canvas(Modifier.width(18.dp).height(12.dp)) {
        val r = CornerRadius(3.dp.toPx())
        drawRoundRect(fc.container, size = size, cornerRadius = r)
        val box = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(Offset.Zero, size), r)) }
        clipPath(box) {
            var sx = -size.height
            while (sx < size.width) {
                drawLine(fc.line, Offset(sx, size.height), Offset(sx + size.height, 0f), 1.5.dp.toPx())
                sx += 5.dp.toPx() * 1.4142135f
            }
        }
        drawRoundRect(fc.line, size = size, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun Key(text: String, mark: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        mark()
        Text(text, style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
