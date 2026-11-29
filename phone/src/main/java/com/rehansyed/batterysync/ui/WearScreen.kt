package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.shared.CapacityPoint
import com.rehansyed.batterysync.shared.LinearTrend
import com.rehansyed.batterysync.shared.WearRange
import com.rehansyed.batterysync.shared.WearStats
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private val wearPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
private val dayMonthFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val monthFmt = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
private const val DAY_MS = 86_400_000L

private fun dayMonth(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dayMonthFmt)
private fun cycles(v: Double) = "%.2f".format(Locale.ENGLISH, v)

/** Wear page: how fast the battery is being used up, in cycles a day, with capacity over time. */
@Composable
fun WearScreen() {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf<WearData?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            data = SessionsData.loadWear(ctx, System.currentTimeMillis())
            delay(5 * 60_000)
        }
    }
    var rangeIdx by rememberSaveable { mutableStateOf(0) }
    var selectedMs by rememberSaveable { mutableStateOf<Long?>(null) }
    val d = data
    LazyColumn(contentPadding = wearPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { SessionSegmented(WearRange.entries.map { it.label }, rangeIdx) { rangeIdx = it; selectedMs = null } }
        if (d == null) return@LazyColumn
        if (d.sessions.isEmpty()) {
            item {
                SessionCard {
                    Text("No charges yet", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text("Wear appears after the phone has recorded a charge.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@LazyColumn
        }
        val range = WearRange.entries[rangeIdx]
        val tiles = WearStats.tiles(d.sessions, d.nowMs)
        val inRange = WearStats.inRange(d.sessions, range, d.nowMs)
        val firstUse = d.sessions.minOf { it.startMs }
        val days = WearStats.daysOfData(d.sessions, d.nowMs)
        item("headline") {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${cycles(tiles[0].perDay)} cycles a day", style = BatteryType.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                val usual = if (days >= WearStats.MIN_DAYS_FOR_USUAL) "Your usual is ${cycles(tiles[3].perDay)}."
                    else "Your usual shows after ${WearStats.MIN_DAYS_FOR_USUAL} days of data: ${WearStats.MIN_DAYS_FOR_USUAL - days} more."
                Text("One cycle = 100% charged in total, in any number of charges. $usual",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item("tiles") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    listOf(
                        Triple("Past 7 days", cycles(tiles[0].perDay), "cycles a day"),
                        Triple("Past 30 days", cycles(tiles[1].perDay), "%.1f cycles".format(Locale.ENGLISH, tiles[1].cycles)),
                    ),
                    listOf(
                        Triple("Past year", cycles(tiles[2].perDay), (if (tiles[2].cycles >= 10) "%.0f cycles" else "%.1f cycles").format(Locale.ENGLISH, tiles[2].cycles)),
                        Triple("Since ${dayMonth(firstUse)}", cycles(tiles[3].perDay), "%.1f cycles".format(Locale.ENGLISH, tiles[3].cycles)),
                    ),
                ).forEach { pair ->
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (k, v, sub) -> StatTile(k, v, "", sub, Modifier.weight(1f)) }
                    }
                }
            }
        }
        item("capacity") {
            val points = WearStats.capacityPoints(inRange, d.designMah)
            val sel = points.firstOrNull { it.endMs == selectedMs } ?: points.lastOrNull()
            CapacityCard(points, sel, d, range, d.nowMs, firstUse) { selectedMs = it.endMs }
        }
        item("cumulative") { CumulativeCard(d, inRange, range, firstUse) }
        item("note") {
            Text("Charging above 80% counts for more. Health is in Battery health; this page shows how fast it is being used up.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
    }
}

/** Maps data to the plot rectangle of a chart canvas. */
private class PlotMap(val left: Float, val top: Float, val w: Float, val h: Float, val x0: Long, val x1: Long, val y0: Double, val y1: Double) {
    fun x(ms: Long): Float = left + w * ((ms - x0).toFloat() / (x1 - x0).coerceAtLeast(1))
    fun y(v: Double): Float = top + h * (1f - ((v - y0) / (y1 - y0)).toFloat())
}

private fun plotMap(width: Float, height: Float, density: Float, x0: Long, x1: Long, y0: Double, y1: Double) =
    PlotMap(48 * density, 8 * density, width - 56 * density, height - 32 * density, x0, x1, y0, y1)

private fun DrawScope.axes(map: PlotMap, measurer: TextMeasurer, style: TextStyle, grid: Color, yLabel: (Double) -> String, xFrom: String, xTo: String) {
    for (v in listOf(map.y0, (map.y0 + map.y1) / 2, map.y1)) {
        drawLine(grid, Offset(map.left, map.y(v)), Offset(map.left + map.w, map.y(v)), 1.dp.toPx())
        val t = measurer.measure(yLabel(v), style)
        drawText(t, topLeft = Offset(map.left - 6.dp.toPx() - t.size.width, map.y(v) - t.size.height / 2f))
    }
    val a = measurer.measure(xFrom, style)
    val b = measurer.measure(xTo, style)
    drawText(a, topLeft = Offset(map.left, size.height - a.size.height))
    drawText(b, topLeft = Offset(map.left + map.w - b.size.width, size.height - b.size.height))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapacityCard(
    points: List<CapacityPoint>, selected: CapacityPoint?, d: WearData, range: WearRange, nowMs: Long, firstUse: Long, onSelect: (CapacityPoint) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    SessionCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Capacity over time", style = BatteryType.titleMedium, color = cs.onSurface)
            Text("each long charge", style = BatteryType.bodyMedium, color = cs.onSurfaceVariant)
        }
        if (points.isEmpty()) {
            Text("No long charges in this range yet. A charge of at least 60% with a measured amount shows here.",
                style = BatteryType.bodyMedium, color = cs.onSurfaceVariant)
            return@SessionCard
        }
        val trend: LinearTrend? = WearStats.trend(points)
        val x0 = (range.days?.let { nowMs - it * DAY_MS } ?: minOf(firstUse, points.first().endMs)).let { minOf(it, points.first().endMs) }
        val x1 = maxOf(nowMs, x0 + DAY_MS)
        val values = points.map { it.capacityMah } + listOfNotNull(trend?.valueAt(x0), trend?.valueAt(x1))
        val lo = floor(values.min() * 0.98 / 100) * 100
        val hi = maxOf(ceil(values.max() * 1.02 / 100) * 100, lo + 200)
        val measurer = rememberTextMeasurer()
        val style = TextStyle(fontSize = 11.sp, color = cs.onSurfaceVariant)
        val summary = "Capacity over time: ${points.size} long charges" + (selected?.let { ", selected ${sessionInt(it.capacityMah)} mAh" } ?: "")
        Canvas(
            Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = summary }.pointerInput(points, x0, x1, lo, hi) {
                detectTapGestures { tap ->
                    val map = plotMap(size.width.toFloat(), size.height.toFloat(), density, x0, x1, lo, hi)
                    val near = points.minByOrNull { abs(map.x(it.endMs) - tap.x) + abs(map.y(it.capacityMah) - tap.y) }
                    if (near != null && abs(map.x(near.endMs) - tap.x) + abs(map.y(near.capacityMah) - tap.y) < 48.dp.toPx()) onSelect(near)
                }
            },
        ) {
            val map = plotMap(size.width, size.height, density, x0, x1, lo, hi)
            axes(map, measurer, style, cs.outlineVariant, { sessionInt(it) }, dayMonth(x0), dayMonth(x1))
            trend?.let {
                drawLine(cs.onSurfaceVariant, Offset(map.x(x0), map.y(it.valueAt(x0))), Offset(map.x(x1), map.y(it.valueAt(x1))), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
            }
            for (p in points) if (p != selected) drawCircle(cs.tertiary, 5.dp.toPx(), Offset(map.x(p.endMs), map.y(p.capacityMah)))
            selected?.let {
                val c = Offset(map.x(it.endMs), map.y(it.capacityMah))
                drawCircle(cs.surfaceContainer, 9.dp.toPx(), c)
                drawCircle(cs.primary, 7.dp.toPx(), c)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SessionLegendKey(cs.tertiary, "One charge", dot = true)
            if (trend != null) SessionLegendKey(cs.onSurfaceVariant, "Trend")
        }
        selected?.let {
            Text("Selected: " + sessionWhen(it.endMs, nowMs), style = BatteryType.titleMedium, color = cs.onSurface)
            val of = it.healthPct?.let { pct -> " · %.1f%% of %s mAh".format(Locale.ENGLISH, pct, sessionInt(d.designMah ?: 0.0)) } ?: ""
            Text("${sessionInt(it.capacityMah)} mAh from a ${it.startLevel}% → ${it.endLevel}% charge$of", style = BatteryType.bodyMedium, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun CumulativeCard(d: WearData, inRange: List<com.rehansyed.batterysync.shared.WearSession>, range: WearRange, firstUse: Long) {
    val cs = MaterialTheme.colorScheme
    val x0 = range.days?.let { d.nowMs - it * DAY_MS } ?: firstUse
    val series = WearStats.cumulative(inRange, x0)
    val month = Instant.ofEpochMilli(maxOf(x0, series.firstOrNull()?.ms ?: x0)).atZone(ZoneId.systemDefault()).format(monthFmt)
    SessionCard {
        Text("Wear since $month", style = BatteryType.titleMedium, color = cs.onSurface)
        if (series.size < 2) {
            Text("Not enough charges in this range to draw a total.", style = BatteryType.bodyMedium, color = cs.onSurfaceVariant)
            return@SessionCard
        }
        val total = series.last().cycles
        val points = series + com.rehansyed.batterysync.shared.CumulativePoint(maxOf(d.nowMs, series.last().ms), total)
        val from = minOf(x0, points.first().ms)
        val hi = maxOf(ceil(total * 10) / 10, 0.1)
        val measurer = rememberTextMeasurer()
        val style = TextStyle(fontSize = 11.sp, color = cs.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = "Wear since $month: %.1f cycles in total".format(Locale.ENGLISH, total) }) {
            val map = plotMap(size.width, size.height, density, from, maxOf(d.nowMs, from + DAY_MS), 0.0, hi)
            axes(map, measurer, style, cs.outlineVariant, { "%.1f".format(Locale.ENGLISH, it) }, dayMonth(from), dayMonth(map.x1))
            val line = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(map.x(p.ms), map.y(p.cycles)) else lineTo(map.x(p.ms), map.y(p.cycles)) }
            }
            val area = Path().apply {
                addPath(line)
                lineTo(map.x(points.last().ms), map.y(0.0))
                lineTo(map.x(points.first().ms), map.y(0.0))
                close()
            }
            drawPath(area, cs.primaryContainer)
            drawPath(line, cs.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Text("%.1f cycles in this range".format(Locale.ENGLISH, total), style = BatteryType.bodyMedium, color = cs.onSurfaceVariant)
    }
}
