package com.rehansyed.batterysync.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.FullBattery
import com.rehansyed.batterysync.shared.FullBatteryMath
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.SessionRow
import com.rehansyed.batterysync.shared.SessionsLogic
import com.rehansyed.batterysync.shared.HaFill
import com.rehansyed.batterysync.shared.Span
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId

/** What the Phone page adds under the phone card: the last 24 h and "A full battery lasts". */
data class PhoneExtras(
    val startMs: Long = 0,
    val endMs: Long = 1,
    val points: List<ReadingPoint> = emptyList(),
    /** Stretches of [points] Home Assistant filled while the phone reported nothing (see [HaFill]). */
    val filled: List<Span> = emptyList(),
    val charging: List<Span> = emptyList(),
    val screenOn: List<Span> = emptyList(),
    val hasScreenData: Boolean = false,
    val lasts: FullBattery? = null,
)

private const val DAY_MS = 24 * 3_600_000L

/** Ticks every 6 h on the local clock (00 06 12 18) inside the window. */
fun last24Ticks(startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<ChartTick> {
    val out = mutableListOf<ChartTick>()
    var t = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate().atStartOfDay(zone)
    while (t.toInstant().toEpochMilli() <= endMs) {
        val ms = t.toInstant().toEpochMilli()
        if (ms >= startMs) out += ChartTick(ms, "%02d".format(t.hour))
        t = t.plusHours(6)
    }
    return out
}

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneExtrasViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = BatteryDatabase.get(app).dao()
    private val clock: Flow<Long> = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000) } }

    val ui: StateFlow<PhoneExtras> = clock.flatMapLatest { now ->
        val weekStart = now - 7 * DAY_MS
        combine(
            dao.observeReadingsSince(BatteryReader.PHONE_ID, weekStart),
            dao.observeSessionsSince(BatteryReader.PHONE_ID, weekStart),
        ) { readings, stored ->
            val isHa = { r: com.rehansyed.batterysync.data.ReadingEntity -> r.source == com.rehansyed.batterysync.data.Source.HOME_ASSISTANT.name }
            val drawn = HaFill.visible(readings, { it.timestampMs }, isHa)
            val week = SessionsData.readingPoints(drawn)
            val start = now - DAY_MS
            val filled = HaFill.filledSpans(drawn.filter { it.timestampMs >= start }, { it.timestampMs }, isHa)
            val day = week.filter { it.timestampMs >= start }
            val storedRows = stored.groupBy { it.startMs }.map { (_, rows) ->
                val r = rows.firstOrNull { it.method == "CHARGE_COUNTER" } ?: rows.first()
                SessionRow(r.startMs, r.endMs, r.startLevel, r.endLevel, r.chargedMah.takeIf { it > 0 }, false)
            }
            val sessions = SessionsLogic.items(storedRows, week, now, null).count { it.startMs >= weekStart }
            val history = if (week.isEmpty()) 0L else now - week.first().timestampMs
            PhoneExtras(
                startMs = start, endMs = now, points = day, filled = filled,
                charging = DrainMath.spans(day) { it.charging }, screenOn = DrainMath.spans(day) { it.screenOn == true },
                hasScreenData = day.any { it.screenOn != null },
                lasts = FullBatteryMath.of(DrainMath.totals(week), history, sessions),
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhoneExtras())
}

@Composable
fun rememberPhoneExtras(): State<PhoneExtras> = viewModel<PhoneExtrasViewModel>().ui.collectAsState()

/** "Today" card (HANDOVER §4): the level chart for the last 24 h and a "Full history ›" text button. */
@Composable
fun PhoneTodayCard(extras: PhoneExtras, onHistory: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Today", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 4.dp))
        if (extras.points.isEmpty()) {
            Text("No readings in the last 24 hours yet.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp))
        } else {
            val pts = extras.points
            val low = pts.minBy { it.level }
            LevelChart(
                points = pts, startMs = extras.startMs, endMs = extras.endMs, nowMs = extras.endMs, family = ChartFamily.PHONE,
                charging = extras.charging, screenOn = extras.screenOn, showScreenStrip = extras.hasScreenData, filled = extras.filled,
                ticks = last24Ticks(extras.startMs, extras.endMs),
                description = "Battery level for this phone, last 24 hours: from ${pts.first().level}% to ${pts.last().level}%, lowest ${low.level}%",
            )
            HistoryLegend(
                showForecast = false, showScreen = extras.hasScreenData, family = ChartFamily.PHONE, week = false, bluetoothText = null,
                showFilled = extras.filled.isNotEmpty(),
            )
        }
        TextButton(onClick = onHistory, modifier = Modifier.align(Alignment.End)) { Text("Full history ›") }
    }
}

/** "A full battery lasts": Screen on, Screen off, Your mix, and the basis next to the heading. */
@Composable
fun FullBatterySection(lasts: FullBattery) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("A full battery lasts", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            lasts.basis?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LastsTile("Screen on", lasts.screenOn?.durationText, lasts.screenOnSub, Modifier.weight(1f))
            LastsTile("Screen off", lasts.screenOff?.durationText, lasts.screenOffSub, Modifier.weight(1f))
            LastsTile("Your mix", lasts.mix?.durationText, lasts.mixSub, Modifier.weight(1f))
        }
    }
}

@Composable
private fun LastsTile(label: String, value: String?, sub: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "—", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
