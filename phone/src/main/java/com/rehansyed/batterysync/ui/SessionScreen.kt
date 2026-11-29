package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.shared.AppsTabLogic
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.SessionKind
import com.rehansyed.batterysync.shared.SessionsLogic
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private val sessionPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

private sealed interface SessionLoad {
    data object Loading : SessionLoad
    data object Missing : SessionLoad
    data class Ready(val detail: SessionDetail, val nowMs: Long) : SessionLoad
}

/** Top-bar title for a session id ("c<start>" or "d<start>"). */
fun sessionTitle(id: String): String = if (id.startsWith("c")) "Charge" else "Discharge"

/** One charge or discharge: range, level chart, screen split, four tiles, apps (discharges) or a capacity note (charges). */
@Composable
fun SessionScreen(id: String) {
    val ctx = LocalContext.current
    var load by remember(id) { mutableStateOf<SessionLoad>(SessionLoad.Loading) }
    LaunchedEffect(id) {
        while (true) {
            val now = System.currentTimeMillis()
            val d = SessionsData.loadDetail(ctx, id, now)
            load = if (d == null) SessionLoad.Missing else SessionLoad.Ready(d, now)
            if (d?.item?.ongoing != true) break
            delay(60_000)
        }
    }
    when (val l = load) {
        SessionLoad.Loading -> Unit
        SessionLoad.Missing -> Box(Modifier.padding(16.dp)) {
            Text("This session is no longer in the history.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is SessionLoad.Ready -> SessionBody(l.detail, l.nowMs)
    }
}

@Composable
private fun SessionBody(d: SessionDetail, nowMs: Long) {
    val item = d.item
    val charge = item.kind == SessionKind.CHARGE
    val roles = LocalBatteryColors.current.let { if (d.subjectName != null) it.accessory else it.phone }
    val end = if (item.ongoing) "now" else SessionsData.clock(item.endMs)
    val span = (sessionWhen(item.startMs, nowMs).replaceFirstChar { it.uppercase() } + "–" + end) +
        (item.mah?.takeIf { it > 0 }?.let { " · " + (if (charge) "+" else "−") + sessionInt(it) + " mAh" } ?: "")
    LazyColumn(contentPadding = sessionPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        d.subjectName?.let { name ->
            item("subject") { Text(name, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        item("hero") {
            FillBox(item.endLevel, roles, RoundedCornerShape(28.dp), Modifier.fillMaxWidth().semantics {
                contentDescription = "${SessionsLogic.title(item)}, $span"
            }, stripes = false) {
                Column(Modifier.padding(20.dp)) {
                    Text(if (item.ongoing) (if (charge) "Charging so far" else "Used so far")
                        else (if (charge) "Charged" else "Used") + " for " + AppsTabLogic.duration(item.durationMs),
                        style = BatteryType.bodyLarge, color = roles.content)
                    Text(SessionsLogic.range(item), style = BatteryType.numeralLarge, color = roles.content)
                    Text(span, style = BatteryType.bodyMedium, color = roles.content)
                }
            }
        }
        item("chart") {
            SessionCard {
                Text("Level", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                if (d.points.size < 2) {
                    Text("Not enough readings to draw this session.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    SessionLevelChart(d.points, item.startMs, item.endMs, charge, "Level from ${SessionsLogic.range(item)} over ${AppsTabLogic.duration(item.durationMs)}")
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        SessionLegendKey(MaterialTheme.colorScheme.primary, "Level")
                        if (charge) SessionLegendKey(MaterialTheme.colorScheme.primaryContainer, "Charging")
                        if (d.split.known) SessionLegendKey(MaterialTheme.colorScheme.tertiary, "Screen on")
                    }
                }
            }
        }
        if (d.split.known && d.split.totalMs > 0) item("split") { SessionSplitCard(d) }
        item("tiles") { SessionTiles(d) }
        if (!charge) item("apps") { SessionAppsCard(d) }
        d.capNote?.let { note ->
            item("cap") {
                Text(note, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun SessionSplitCard(d: SessionDetail) {
    val s = d.split
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.tertiary
    fun line(label: String, ms: Long, pct: Double): String {
        val rate = SessionsLogic.ratePerHour(pct, ms)
        return listOfNotNull(label + " " + AppsTabLogic.duration(ms), "${pct.roundToInt()}%", rate?.let { "%.1f%% per hour".format(Locale.ENGLISH, it) }).joinToString(" · ")
    }
    val onLine = line("Screen on", s.onMs, s.onPct)
    val offLine = line("Screen off", s.offMs, s.offPct)
    SessionCard(Modifier.semantics { contentDescription = "Screen on and off. $onLine. $offLine" }) {
        Text("Screen on and off", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(10.dp).clip(RoundedCornerShape(5.dp))) {
            val onW = s.onShare.toFloat()
            if (s.onMs > 0) Box(Modifier.weight(onW.coerceAtLeast(0.02f)).height(10.dp).background(on))
            if (s.offMs > 0) Box(Modifier.weight((1f - onW).coerceAtLeast(0.02f)).height(10.dp).background(off))
        }
        SessionLegendKey(on, onLine)
        SessionLegendKey(off, offLine)
    }
}

@Composable
private fun SessionTiles(d: SessionDetail) {
    val item = d.item
    val charge = item.kind == SessionKind.CHARGE
    if (d.subjectName != null) {
        // A watch, earbuds part or other device: only what its readings say (no current, temperature or screen split).
        val rate = com.rehansyed.batterysync.shared.DeviceSessions.ratePerHour(item)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Gained", "+${item.pct}", "%", "${item.startLevel}% to ${item.endLevel}%", Modifier.weight(1f))
                StatTile("Duration", AppsTabLogic.duration(item.durationMs), "", if (item.ongoing) "so far" else null, Modifier.weight(1f))
            }
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Rate", rate?.let { "%.0f".format(Locale.ENGLISH, it) } ?: "—", "% per hour", if (rate == null) "needs a finished charge of 10 min" else null, Modifier.weight(1f))
                StatTile("Wear", "%.2f".format(Locale.ENGLISH, item.wear), "cycles", if (item.endLevel > 80) "includes charging above 80%" else null, Modifier.weight(1f))
            }
        }
        return
    }
    val units = com.rehansyed.batterysync.data.rememberDisplayUnits().let { u -> if (u.capacityMah == null) u.copy(capacityMah = d.capacityMah) else u }
    val avg = d.stats.avgCurrentMa
    val current = avg?.let { units.currentParts(it).value } ?: "—"
    val currentUnit = units.currentLabel
    val currentSub = if (charge) d.stats.peakCurrentMa?.let { "peak ${units.current(it)}" }
        else d.stats.screenOnAvgCurrentMa?.let { "screen on ${units.current(it)}" }
    val temp = d.stats.peakTempC
    val tempSub = temp?.let { if (it >= d.heatC) "peak, hot" else "peak, normal" }
    val tempValue = temp?.let { units.tempValue(it) } ?: "—"
    val tempUnit = units.tempLabel
    val tiles: List<@Composable (Modifier) -> Unit> = if (charge) listOf(
        { m -> StatTile("Charged", item.mah?.takeIf { it > 0 }?.let { "+" + sessionInt(it) } ?: "—", "mAh",
            d.capacityMah?.let { "${item.pct}% of ${sessionInt(it)} mAh" } ?: "${item.pct}% gained", m) },
        { m -> StatTile("Average current", current, currentUnit, currentSub, m) },
        { m -> StatTile("Wear", "%.2f".format(Locale.ENGLISH, item.wear), "cycles", if (item.endLevel > 80) "includes charging above 80%" else null, m) },
        { m -> StatTile("Temperature", tempValue, tempUnit, tempSub, m) },
    ) else listOf(
        { m -> StatTile("Used", "${item.pct}", "%", item.mah?.let { "−" + sessionInt(it) + " mAh" }, m) },
        { m -> StatTile("Average current", current, currentUnit, currentSub, m) },
        { m -> StatTile("Deep sleep", "—", "%", "Not recorded", m) },
        { m -> StatTile("Temperature", tempValue, tempUnit, tempSub, m) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { it(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SessionAppsCard(d: SessionDetail) {
    SessionCard {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Apps in this session", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("Estimate", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val apps = d.apps
        when {
            d.appsNeedAccess -> Text("Turn on usage access in the Apps tab to see which apps used the battery.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            apps.isNullOrEmpty() -> Text("No app was on screen long enough to count.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> apps.forEach { a ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        Text(a.line, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(a.pct, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** Own simple level chart for one session window: line, charging area (charges), screen-on band, time and level labels. */
@Composable
private fun SessionLevelChart(points: List<ReadingPoint>, startMs: Long, endMs: Long, charge: Boolean, summary: String) {
    val cs = MaterialTheme.colorScheme
    val pts = remember(points) { DrainMath.downsample(points, 240) }
    val spans = remember(points) { DrainMath.spans(points, SessionsLogic.DISCHARGE_GAP_MS) { it.screenOn == true } }
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 11.sp, color = cs.onSurfaceVariant)
    Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = summary }) {
        val left = 40.dp.toPx(); val right = 8.dp.toPx(); val top = 8.dp.toPx(); val bottom = 24.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        val lo = (floor((pts.minOf { it.level } - 3) / 10.0) * 10).toInt().coerceIn(0, 90)
        val hi = (ceil((pts.maxOf { it.level } + 3) / 10.0) * 10).toInt().coerceIn(lo + 10, 100)
        val span = (endMs - startMs).coerceAtLeast(1).toFloat()
        fun x(ms: Long) = left + w * ((ms - startMs).coerceIn(0, (endMs - startMs).coerceAtLeast(1)) / span)
        fun y(level: Int) = top + h * (1f - (level - lo).toFloat() / (hi - lo))
        for (g in listOf(lo, (lo + hi) / 2, hi)) {
            drawLine(cs.outlineVariant, Offset(left, y(g)), Offset(size.width - right, y(g)), 1.dp.toPx())
            val t = measurer.measure("$g%", style)
            drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(g) - t.size.height / 2f))
        }
        val line = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.timestampMs), y(p.level)) else lineTo(x(p.timestampMs), y(p.level)) } }
        if (charge) {
            val area = Path().apply {
                addPath(line)
                lineTo(x(pts.last().timestampMs), top + h)
                lineTo(x(pts.first().timestampMs), top + h)
                close()
            }
            drawPath(area, cs.primaryContainer)
        }
        for (sp in spans) {
            val a = x(sp.startMs); val b = maxOf(x(sp.endMs), a + 4.dp.toPx())
            drawRect(cs.tertiary, Offset(a, top + h - 8.dp.toPx()), Size(b - a, 8.dp.toPx()))
        }
        drawPath(line, cs.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val first = measurer.measure(SessionsData.clock(startMs), style)
        val last = measurer.measure(SessionsData.clock(endMs), style)
        drawText(first, topLeft = Offset(left, size.height - first.size.height))
        drawText(last, topLeft = Offset(size.width - right - last.size.width, size.height - last.size.height))
    }
}
