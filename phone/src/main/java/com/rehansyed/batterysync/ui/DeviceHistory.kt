package com.rehansyed.batterysync.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How far back the chart on a device page looks: it always ends now. */
enum class DeviceHistoryWindow(val label: String, val hours: Int, val longLabel: String) {
    HOURS_3("3 h", 3, "3 hours"), DAY("24 h", 24, "24 hours"), DAYS_3("3 days", 72, "3 days");

    val ms: Long get() = hours * 3_600_000L
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val weekdayFmt = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/**
 * X-axis labels for a rolling window ending now: each full hour for 3 h, every 6 h on the clock for 24 h, each midnight
 * (weekday name) for 3 days. Only ticks inside the window are returned.
 */
fun deviceHistoryTicks(window: DeviceHistoryWindow, startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<ChartTick> = when (window) {
    DeviceHistoryWindow.HOURS_3 -> {
        var t = Instant.ofEpochMilli(startMs).atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS)
        val out = mutableListOf<ChartTick>()
        while (t.toInstant().toEpochMilli() <= endMs) {
            val ms = t.toInstant().toEpochMilli()
            if (ms >= startMs) out += ChartTick(ms, t.format(hourFmt))
            t = t.plusHours(1)
        }
        out
    }
    DeviceHistoryWindow.DAY -> last24Ticks(startMs, endMs, zone)
    DeviceHistoryWindow.DAYS_3 -> {
        var t = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate().atStartOfDay(zone)
        val out = mutableListOf<ChartTick>()
        while (t.toInstant().toEpochMilli() <= endMs) {
            val ms = t.toInstant().toEpochMilli()
            if (ms >= startMs) out += ChartTick(ms, t.format(weekdayFmt))
            t = t.plusDays(1)
        }
        out
    }
}

private val deviceClock: Flow<Long> = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000) } }

/**
 * The History data of one device over a rolling window ending now: the same [HistoryUi] the History page builds
 * ([HistoryData]), so the page and the device pages cannot drift apart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun deviceHistoryFlow(app: Application, deviceId: String, window: DeviceHistoryWindow): Flow<HistoryUi> {
    val data = HistoryData(app)
    return deviceClock.flatMapLatest { now ->
        data.observe(deviceId, HistoryRange.DAY, 0, now, now - window.ms, now)
    }
}

/**
 * The History chart on a device page: the History page's chart, legend and gap rules over the last 3 hours, 24 hours or
 * 3 days, with a "Full history" link that opens the History tab on this device.
 */
@Composable
fun DeviceHistoryCard(deviceId: String, name: String, onFullHistory: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    var index by rememberSaveable { mutableStateOf(DeviceHistoryWindow.DAY.ordinal) }
    val window = DeviceHistoryWindow.entries[index]
    val ui by remember(deviceId, window) { deviceHistoryFlow(app, deviceId, window) }.collectAsState(null)
    val data = ui
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("History", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 4.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            DeviceHistoryWindow.entries.forEachIndexed { i, w ->
                SegmentedButton(
                    selected = i == index, onClick = { index = i },
                    shape = SegmentedButtonDefaults.itemShape(i, DeviceHistoryWindow.entries.size),
                ) { Text(w.label) }
            }
        }
        if (data == null) {
            // Loading: keep the card's height steady rather than flash the empty message.
            Text(" ", style = BatteryType.bodyLarge, modifier = Modifier.padding(vertical = 24.dp))
        } else if (data.points.isEmpty()) {
            Text("No readings in the last ${window.longLabel} yet.", style = BatteryType.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp))
        } else {
            val shown = data.copy(forecast = null, dateLabel = "last ${window.longLabel}")
            HistoryChart(
                shown, name,
                ticks = deviceHistoryTicks(window, data.startMs, data.endMs),
                holeMs = if (!shown.bluetooth && window == DeviceHistoryWindow.DAYS_3) 3 * 3_600_000L else null,
            )
            val phone = shown.kind == DeviceKind.PHONE
            HistoryLegend(
                showForecast = false, showScreen = false,
                family = if (phone) ChartFamily.PHONE else ChartFamily.ACCESSORY, week = false,
                bluetoothText = if (shown.bluetooth && shown.budsPlot?.hasParts != true) {
                    "${HistoryChartMath.bluetoothDots(shown.points, shown.startMs, shown.endMs).size} readings · the line joins them"
                } else null,
                parts = if (shown.bluetooth) shown.budsPlot?.series?.map { it.part }.orEmpty() else emptyList(),
                chargingParts = if (shown.bluetooth) shown.budsPlot?.chargingParts.orEmpty() else emptyList(),
                showFilled = shown.filled.isNotEmpty() && !shown.bluetooth,
            )
        }
        TextButton(onClick = onFullHistory, modifier = Modifier.align(Alignment.End)) { Text("Full history ›") }
    }
}
