package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.AppsTabLogic
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.shared.SessionRow
import com.rehansyed.batterysync.shared.WearModel
import com.rehansyed.batterysync.ui.theme.BatteryType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clockFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val dayClockFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)

/**
 * History (DESIGN.md): device picker, Day / Week / Month, level chart with charging and screen-on strips and a
 * forecast, the charge sessions as the chart's text alternative, and the prediction scorecard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryContent(appVm: AppViewModel, vm: HistoryViewModel = viewModel()) {
    val ui by vm.ui.collectAsState()
    // Data, units and charts: the screen-on band and strip can be switched off.
    val showScreenBand = appVm.settings.collectAsState().value.showScreenBand
    val name = ui.devices.firstOrNull { it.deviceId == ui.selected }?.name ?: "Phone"
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.devices.forEach { d ->
                    val on = d.deviceId == ui.selected
                    val scheme = MaterialTheme.colorScheme
                    val tint = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant
                    key(d.deviceId) {
                        FilterChip(
                            selected = on, onClick = { vm.select(d.deviceId) }, modifier = Modifier.widthIn(max = 176.dp),
                            leadingIcon = { StateIcon(d, ui.nowMs, tint, if (on) scheme.secondaryContainer else scheme.surface, 18) },
                            label = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 134.dp)) },
                        )
                    }
                }
            }
        }
        item {
            val ranges = HistoryRange.entries
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ranges.forEachIndexed { i, r ->
                    SegmentedButton(
                        selected = ui.range == r, onClick = { vm.setRange(r) },
                        shape = SegmentedButtonDefaults.itemShape(i, ranges.size),
                    ) { Text(r.label) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.page(1) }) { Icon(painterResource(R.drawable.ic_bs_back), contentDescription = "Previous ${ui.range.label.lowercase()}") }
                Text(ui.dateLabel, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.page(-1) }, enabled = ui.offset > 0) {
                    Icon(painterResource(R.drawable.ic_bs_chevron), contentDescription = "Next ${ui.range.label.lowercase()}")
                }
            }
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ui.points.isEmpty()) {
                    Text("No readings in this range yet.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp))
                } else {
                    HistoryChart(if (showScreenBand) ui else ui.copy(screenOn = emptyList(), hasScreenData = false), name)
                }
                val phone = ui.kind == DeviceKind.PHONE
                HistoryLegend(
                    showForecast = ui.forecast != null && ui.range != HistoryRange.WEEK, showScreen = phone && ui.hasScreenData && showScreenBand,
                    family = if (phone) ChartFamily.PHONE else ChartFamily.ACCESSORY, week = ui.range == HistoryRange.WEEK,
                    bluetoothText = if (ui.bluetooth && ui.range != HistoryRange.WEEK && ui.budsPlot?.hasParts != true) bluetoothLegend(ui) else null,
                    parts = if (ui.bluetooth) ui.budsPlot?.series?.map { it.part }.orEmpty() else emptyList(),
                    chargingParts = if (ui.bluetooth) ui.budsPlot?.chargingParts.orEmpty() else emptyList(),
                    showFilled = ui.filled.isNotEmpty() && ui.range != HistoryRange.WEEK && !ui.bluetooth,
                )
            }
        }
        item { StatTiles(historyTiles(ui)) }
        item { Section("Charges", if (ui.sessions.isEmpty()) null else "${ui.sessions.size}") }
        if (ui.sessions.isEmpty()) item {
            Text("No charges in this range.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(ui.sessions, key = { it.startMs }) { SessionLine(it, ui.selected == BatteryReader.PHONE_ID) }
        item { Section("How predictions did", null) }
        if (ui.scorecard.isEmpty()) item {
            ScoreLine("Nothing to score yet", "Predictions are checked once there is a full day of data.")
        }
        items(ui.scorecard, key = { it.title }) { ScoreLine(it.title, it.text) }
    }
}

/** Legend text for a Bluetooth accessory: the readings drawn as dots, how many, and that the line joins them. */
private fun bluetoothLegend(ui: HistoryUi): String {
    val n = HistoryChartMath.bluetoothDots(ui.points, ui.startMs, ui.endMs).size
    val whenText = if (ui.range == HistoryRange.DAY && ui.offset == 0) "today" else "in this range"
    return "$n $whenText · the line joins them"
}

/** The three tiles under the chart: week totals, or Used / on-screen-or-wrist-or-readings / Charges. */
internal fun historyTiles(ui: HistoryUi): List<Pair<String, String>> {
    val used = "${Math.round(ui.usedPct)}%"
    if (ui.range == HistoryRange.WEEK) {
        return listOf(
            "Charged" to "${Math.round(ui.chargedPct)}%", "Used" to used,
            if (ui.kind == DeviceKind.PHONE) "Wear" to "%.2f cycles".format(Locale.ENGLISH, ui.wearCycles) else "Charges" to "${ui.sessions.size}",
        )
    }
    val screen = AppsTabLogic.duration(ui.screenOnMs).replace("under 1 min", "0 min")
    val middle = when {
        ui.bluetooth -> "Readings" to "${HistoryChartMath.bluetoothDots(ui.points, ui.startMs, ui.endMs).size}"
        !ui.hasScreenData -> null
        ui.kind == DeviceKind.WATCH -> "On wrist" to screen
        else -> "Screen on" to screen
    }
    return listOfNotNull("Used" to used, middle, "Charges" to "${ui.sessions.size}")
}

/** Stat tiles in three columns, one column from font scale 1.7 so values never wrap or clip. */
@Composable
private fun StatTiles(tiles: List<Pair<String, String>>) {
    if (LocalDensity.current.fontScale >= 1.7f) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (l, v) -> Summary(l, v, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (l, v) -> Summary(l, v, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Section(title: String, count: String?) {
    Row(Modifier.padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        count?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Summary(label: String, value: String, modifier: Modifier) {
    val big = androidx.compose.ui.unit.TextUnit(24f, androidx.compose.ui.unit.TextUnitType.Sp)
    val small = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)
    // Digits stay large; units ("h", "min") are smaller so "2 h 28 min" fits a third of the width.
    val text = buildAnnotatedString {
        value.forEach { c ->
            if (c.isLetter()) withStyle(SpanStyle(fontSize = small)) { append(c) } else append(c)
        }
    }
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(label, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(text, style = BatteryType.numeralMedium.copy(fontSize = big), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

@Composable
private fun SessionLine(s: SessionRow, phone: Boolean) {
    val title = if (s.ongoing) "${s.startLevel}% → ${s.endLevel}% so far" else "${s.startLevel}% → ${s.endLevel}%"
    val sub = listOfNotNull(
        s.mah?.let { "%,.0f mAh".format(Locale.ENGLISH, it) },
        if (s.ongoing) null else AppsTabLogic.duration(s.endMs - s.startMs),
        if (phone && s.endLevel > s.startLevel) "%.2f cycles of wear".format(Locale.ENGLISH, WearModel.wear(s.startLevel, s.endLevel)) else null,
    ).joinToString(" · ")
    val whenText = timeRange(s)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp).clearAndSetSemantics { contentDescription = "Charge $title, $sub, $whenText" },
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top,
    ) {
        Icon(painterResource(R.drawable.ic_bs_bolt), null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (sub.isNotEmpty()) Text(sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(whenText, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ScoreLine(title: String, text: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_bs_trend), null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun timeRange(s: SessionRow): String {
    val zone = ZoneId.systemDefault()
    val a = Instant.ofEpochMilli(s.startMs).atZone(zone)
    val b = Instant.ofEpochMilli(s.endMs).atZone(zone)
    val today = LocalDate.now(zone)
    val start = a.format(if (a.toLocalDate() == today) clockFmt else dayClockFmt)
    val end = if (s.ongoing) "now" else b.format(clockFmt)
    return "$start–$end"
}
