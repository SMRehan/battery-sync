package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.shared.HealthLine
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthSeries
import com.rehansyed.batterysync.shared.HealthText
import com.rehansyed.batterysync.ui.theme.BatteryType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Health over time" on Battery health: one line per method that has at least two points, so the user can see the
 * own estimates (dashed) settle towards the device figure. Nothing is added while no method has two points yet.
 */
fun LazyListScope.healthHistoryItems(h: HealthSummary?) {
    val lines = h?.lines.orEmpty()
    item {
        Text("Health over time", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 8.dp))
    }
    item {
        if (lines.isEmpty()) {
            Text("A line appears for each method once it has two readings on different days. Device figures are saved once a day while the app runs.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else HealthHistoryChart(lines)
    }
}

@Composable
private fun methodColor(m: HealthMethod): Color = when (m) {
    HealthMethod.PRIVILEGED_LEARNED_CAPACITY -> MaterialTheme.colorScheme.primary
    HealthMethod.SYSTEM_STATE_OF_HEALTH -> MaterialTheme.colorScheme.tertiary
    HealthMethod.CHARGE_COUNTER -> MaterialTheme.colorScheme.secondary
    HealthMethod.CURRENT_INTEGRATION -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Multi-line chart: y in percent of design capacity, x in time; own estimates are dashed, device figures solid. */
@Composable
fun HealthHistoryChart(lines: List<HealthLine>, modifier: Modifier = Modifier, labelOf: (HealthMethod) -> String = HealthText::methodLabel) {
    val measurer = rememberTextMeasurer()
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val colors = lines.associate { it.method to methodColor(it.method) }
    val (lo, hi) = remember(lines) { HealthSeries.yRange(lines) }
    val minT = remember(lines) { lines.minOf { l -> l.points.first().timestampMs } }
    val maxT = remember(lines) { lines.maxOf { l -> l.points.last().timestampMs } }
    val fmt = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    val labelStyle = TextStyle(fontSize = 11.sp, color = axis)
    val summary = lines.joinToString(". ") { l -> "${labelOf(l.method)}, latest ${"%.0f".format(l.points.last().healthPct)} percent" }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = "Health over time. $summary" }) {
            val left = 40.dp.toPx(); val right = 6.dp.toPx(); val top = 6.dp.toPx(); val bottom = 20.dp.toPx()
            val w = size.width - left - right; val hgt = size.height - top - bottom
            fun x(t: Long) = left + if (maxT > minT) w * (t - minT) / (maxT - minT).toFloat() else w / 2
            fun y(p: Double) = top + hgt * (1 - ((p - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f))
            val step = if (hi - lo <= 15) 5.0 else 10.0
            var g = Math.ceil(lo / step) * step
            while (g <= hi) {
                drawLine(grid, Offset(left, y(g)), Offset(left + w, y(g)), 1.dp.toPx())
                val t = measurer.measure("%.0f%%".format(g), labelStyle)
                drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(g) - t.size.height / 2f))
                g += step
            }
            val first = measurer.measure(fmt.format(Date(minT)), labelStyle)
            drawText(first, topLeft = Offset(left, size.height - first.size.height))
            if (maxT > minT) {
                val last = measurer.measure(fmt.format(Date(maxT)), labelStyle)
                drawText(last, topLeft = Offset(left + w - last.size.width, size.height - last.size.height))
            }
            for (line in lines) {
                val color = colors.getValue(line.method)
                val own = HealthSeries.isOwnEstimate(line.method)
                val path = Path()
                line.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.timestampMs), y(p.healthPct)) else path.lineTo(x(p.timestampMs), y(p.healthPct)) }
                drawPath(path, color, style = Stroke(
                    width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = if (own) PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())) else null,
                ))
                line.points.forEach { p -> drawCircle(color, 2.5.dp.toPx(), Offset(x(p.timestampMs), y(p.healthPct))) }
            }
        }
        lines.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val color = colors.getValue(l.method)
                val own = HealthSeries.isOwnEstimate(l.method)
                Canvas(Modifier.size(width = 24.dp, height = 4.dp)) {
                    drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx(), StrokeCap.Round,
                        pathEffect = if (own) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null)
                }
                Text(labelOf(l.method) + (if (own) " (own estimate)" else ""), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
