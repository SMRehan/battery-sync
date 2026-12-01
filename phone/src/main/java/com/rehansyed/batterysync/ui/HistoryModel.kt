package com.rehansyed.batterysync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.BudsPlot
import com.rehansyed.batterysync.shared.BudsSeries
import com.rehansyed.batterysync.shared.ChargePeriod
import com.rehansyed.batterysync.shared.DayTotals
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.HaFill
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.PredictionKind
import com.rehansyed.batterysync.shared.PredictionScoring
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.ResolvedPrediction
import com.rehansyed.batterysync.shared.SessionRow
import com.rehansyed.batterysync.shared.StoredReading
import com.rehansyed.batterysync.shared.Span
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HistoryRange(val label: String, val days: Int) { DAY("Day", 1), WEEK("Week", 7), MONTH("Month", 30) }

/** The dashed forecast from now to the predicted level. */
data class Forecast(val fromMs: Long, val fromLevel: Int, val toMs: Long, val toLevel: Int, val label: String)

/** One line of "How predictions did". */
data class ScoreRow(val title: String, val text: String)

data class HistoryUi(
    val devices: List<BatteryState> = emptyList(),
    val selected: String = BatteryReader.PHONE_ID,
    val range: HistoryRange = HistoryRange.DAY,
    val offset: Int = 0,
    val startMs: Long = 0,
    val endMs: Long = 1,
    val nowMs: Long = 0,
    val dateLabel: String = "",
    val points: List<ReadingPoint> = emptyList(),
    /** Stretches of [points] that Home Assistant filled (the device had no reading of its own): drawn dashed, named in the legend. */
    val filled: List<Span> = emptyList(),
    val charging: List<Span> = emptyList(),
    val screenOn: List<Span> = emptyList(),
    val hasScreenData: Boolean = false,
    val usedPct: Double = 0.0,
    val screenOnMs: Long = 0,
    val sessions: List<SessionRow> = emptyList(),
    val forecast: Forecast? = null,
    val scorecard: List<ScoreRow> = emptyList(),
    val kind: DeviceKind = DeviceKind.PHONE,
    /** Charging periods with the level gained, for the "+N%" chips. */
    val chargePeriods: List<ChargePeriod> = emptyList(),
    /** Charged and used points per day, for the week bars. */
    val days: List<DayTotals> = emptyList(),
    val chargedPct: Double = 0.0,
    val wearCycles: Double = 0.0,
    /** Earbuds: the per-part series of this range (Left, Right, Case); null for other devices. */
    val budsPlot: BudsPlot? = null,
) {
    /** Bluetooth accessories report rarely: their readings are drawn as joined dots. */
    val bluetooth: Boolean get() = HistoryChartMath.isBluetooth(kind)
}

/** Time window for a page of History: a calendar day, or 7 / 30 days ending at the end of today, [offset] pages back. */
fun historyWindow(range: HistoryRange, offset: Int, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val endDay = today.plusDays(1).minusDays(offset.toLong() * range.days)
    val startDay = endDay.minusDays(range.days.toLong())
    return startDay.atStartOfDay(zone).toInstant().toEpochMilli() to endDay.atStartOfDay(zone).toInstant().toEpochMilli()
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val dFmt = DateTimeFormatter.ofPattern("d", Locale.ENGLISH)
private val dMonFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

fun historyDateLabel(range: HistoryRange, offset: Int, startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val first = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
    val last = Instant.ofEpochMilli(endMs - 1).atZone(zone).toLocalDate()
    return when (range) {
        HistoryRange.DAY -> when (offset) {
            0 -> "Today, ${first.format(dayFmt)}"
            1 -> "Yesterday, ${first.format(dayFmt)}"
            else -> first.format(dayFmt)
        }
        else -> if (first.month == last.month) "${first.format(dFmt)}–${last.format(dMonFmt)}" else "${first.format(dMonFmt)}–${last.format(dMonFmt)}"
    }
}

private fun kindTitle(kind: String): String = when (runCatching { PredictionKind.valueOf(kind) }.getOrNull()) {
    PredictionKind.CHARGE_AGAIN -> "Charge again"
    PredictionKind.EMPTY_10 -> "Battery empty"
    PredictionKind.LEVEL_AT_USUAL_CHARGE -> "Level at your usual charging time"
    PredictionKind.TARGET_CHARGE_ALARM -> "Charge alarm"
    PredictionKind.EARBUDS_BEFORE_USE -> "Charged before use"
    PredictionKind.HEALTH_80 -> "Health reaches 80%"
    PredictionKind.DEVICE_LOW -> "Reaches its alert level"
    null -> kind.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** The data behind a [HistoryUi]: shared by the History page and the History chart on each device page. */
internal class HistoryData(app: Application) {
    private val dao = BatteryDatabase.get(app).dao()
    private val repo = Repository.get(app)
    private val settingsStore = SettingsStore(app)

    /** [HistoryUi] for device [id] over [startMs, endMs]; [range] and [offset] only label the page and size the day bars. */
    fun observe(id: String, range: HistoryRange, offset: Int, now: Long, start: Long, end: Long): Flow<HistoryUi> =
        combine(
            // A linked device is one line: the readings of every row of its group.
            repo.observeReadings(id, start),
            dao.observeSessionsSince(id, start),
            dao.observePredictions(1000),
            repo.devices,
            settingsStore.settings,
        ) { readings, stored, predictions, devices, settings ->
            // Home Assistant points are drawn only where the device has no reading of its own within 15 minutes (no doubled lines).
            val fillable = !HomeAssistant.isHaDevice(id)
            val inWindow = readings.filter { it.timestampMs <= end }
            val drawn = if (fillable) HaFill.visible(inWindow, { it.timestampMs }, { it.source == Source.HOME_ASSISTANT.name }) else inWindow
            val filled = if (fillable) HaFill.filledSpans(drawn, { it.timestampMs }, { it.source == Source.HOME_ASSISTANT.name }) else emptyList()
            val points = drawn
                .map { ReadingPoint(it.timestampMs, it.level, it.chargeState == "CHARGING" || it.chargeState == "FULL", it.screenOn) }
            val charging = DrainMath.spans(points) { it.charging }
            val screen = DrainMath.spans(points) { it.screenOn == true }
            val totals = DrainMath.totals(points)
            // The phone stores one row per measuring method; keep one per session, the charge counter first.
            val storedRows = stored.filter { it.startMs < end }.groupBy { it.startMs }.map { (_, rows) ->
                val r = rows.firstOrNull { it.method == "CHARGE_COUNTER" } ?: rows.first()
                SessionRow(r.startMs, r.endMs, r.startLevel, r.endLevel, r.chargedMah.takeIf { it > 0 }, false)
            }
            val sessions = DrainMath.tidySessions(DrainMath.mergeSessions(storedRows, points, now))
            val days = HistoryChartMath.dailyTotals(points, start, range.days)
            val ordered = DisplayRules.order(devices, now)
            val state = devices.firstOrNull { it.deviceId == id }
            val forecast = if (offset == 0 && state != null) forecast(state, now, settings.chargeAgainLevel) else null
            val score = predictions.filter { it.deviceId == id }.groupBy { it.kind }.toSortedMap().map { (kind, rows) ->
                val resolved = rows.filter { it.status == "RESOLVED" && it.errorMin != null && it.actualAtMs != null }
                    .map { ResolvedPrediction(it.actualAtMs!!, it.errorMin!!) }
                ScoreRow(kindTitle(kind), PredictionScoring.text(resolved))
            }
            HistoryUi(
                devices = ordered, selected = id, range = range, offset = offset, startMs = start, endMs = end, nowMs = now,
                dateLabel = historyDateLabel(range, offset, start, end),
                points = points, filled = filled, charging = charging, screenOn = screen, hasScreenData = totals.hasScreenData,
                usedPct = totals.totalPct, screenOnMs = screen.sumOf { it.durationMs },
                sessions = sessions, forecast = forecast, scorecard = score,
                kind = state?.kind ?: DeviceKind.PHONE,
                chargePeriods = HistoryChartMath.chargePeriods(points, charging),
                days = days, chargedPct = days.sumOf { it.chargedPct },
                wearCycles = HistoryChartMath.wearCycles(sessions),
                budsPlot = if (HistoryChartMath.isBluetooth(state?.kind ?: DeviceKind.PHONE)) BudsSeries.build(
                    readings.filter { it.timestampMs <= end }.map { StoredReading(it.timestampMs, it.level, it.leftLevel, it.rightLevel, it.caseLevel, it.leftCharging, it.rightCharging, it.caseCharging) },
                    nowMs = if (offset == 0) now else null,
                ) else null,
            )
        }

    /** Only a live, connected device has a forecast; its label is the device's own next prediction. */
    private fun forecast(s: BatteryState, now: Long, againLevel: Int): Forecast? {
        val minutes = s.minutesToTarget ?: return null
        if (!s.connected || DisplayRules.isStale(s, now)) return null
        val parsed = s.nextPrediction?.let { Regex("^(\\d+)%").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val target = parsed ?: if (s.isCharging) 100 else againLevel
        val label = s.nextPrediction ?: "$target%"
        return Forecast(now, s.level, now + minutes * 60_000L, target.coerceIn(0, 100), label)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val data = HistoryData(app)

    private val selected = MutableStateFlow(BatteryReader.PHONE_ID)
    private val range = MutableStateFlow(HistoryRange.DAY)
    private val offset = MutableStateFlow(0)

    private val clock: Flow<Long> = flow { while (true) { emit(System.currentTimeMillis()); delay(30_000) } }

    fun select(id: String) { selected.value = id; offset.value = 0 }
    fun setRange(r: HistoryRange) { range.value = r; offset.value = 0 }
    fun page(delta: Int) { offset.value = (offset.value + delta).coerceAtLeast(0) }

    private val windowKey = combine(selected, range, offset, clock) { id, r, o, now -> Key(id, r, o, now) }

    private data class Key(val id: String, val range: HistoryRange, val offset: Int, val now: Long)

    private val body: Flow<HistoryUi> = windowKey.flatMapLatest { k ->
        val (start, end) = historyWindow(k.range, k.offset, k.now)
        data.observe(k.id, k.range, k.offset, k.now, start, end)
    }

    val ui: StateFlow<HistoryUi> = body.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUi())
}
