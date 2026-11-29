package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.PredictionEntity
import com.rehansyed.batterysync.predictions.PredictionTracker
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.HealthTrend
import com.rehansyed.batterysync.shared.PredictionKind
import com.rehansyed.batterysync.shared.PredictionRules
import com.rehansyed.batterysync.shared.PredictionScoring
import com.rehansyed.batterysync.shared.PredictionStatus
import com.rehansyed.batterysync.shared.UsualTimes

/** Every stored prediction (open and resolved), newest first. */
@Composable
fun rememberPredictions(): State<List<PredictionEntity>> {
    val context = LocalContext.current
    val flow = remember { PredictionTracker.get(context).records() }
    return flow.collectAsState(initial = emptyList())
}

private const val DAY_MS = 86_400_000.0
private const val MONTH_DAYS = 30.4375

private class Shown(@DrawableRes val icon: Int, val outcome: String, val lead: String?)

private fun kindOf(p: PredictionEntity): PredictionKind? = PredictionKind.entries.firstOrNull { it.name == p.kind }

/** "Tue 14:00" within a week, else "12 Dec": slow drains are days to weeks away. */
internal fun aroundDay(ms: Long, now: Long): String =
    if (ms - now < 6 * 86_400_000L) UsualTimes.clockOnDay(ms, now)
    else java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))

/** "in 5 days" for the slow drains of Home Assistant devices; hours below two days; null when already past. */
internal fun daysIn(ms: Long): String? {
    if (ms < 0) return null
    val days = ms / 86_400_000L
    return if (days < 2) leadIn(ms) else "in $days days"
}

/** "in 3 h 20 m"; null when the moment is already past, so a stale time is never shown as a lead. */
internal fun leadIn(ms: Long): String? {
    if (ms < 0) return null
    val minutes = (ms / 60_000L).toInt()
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "in $minutes min"
        else -> "in ${minutes / 60} h ${minutes % 60} min"
    }
}

private fun describe(p: PredictionEntity, kind: PredictionKind, now: Long): Shown = when (kind) {
    PredictionKind.CHARGE_AGAIN, PredictionKind.EMPTY_10 ->
        Shown(R.drawable.ic_bs_clock, "${p.targetLevel}% at ${UsualTimes.clockOnDay(p.predictedAtMs, now)}", leadIn(p.predictedAtMs - now))
    PredictionKind.TARGET_CHARGE_ALARM ->
        Shown(R.drawable.ic_bs_alarm, "${p.targetLevel}% at ${UsualTimes.clockOnDay(p.predictedAtMs, now)}", leadIn(p.predictedAtMs - now))
    PredictionKind.LEVEL_AT_USUAL_CHARGE ->
        Shown(R.drawable.ic_bs_bolt, "${p.targetLevel}% left when you usually charge", "Around ${UsualTimes.clock(p.predictedAtMs)}")
    PredictionKind.EARBUDS_BEFORE_USE ->
        Shown(R.drawable.ic_bs_buds, "Charge before your usual ${UsualTimes.clock(p.predictedAtMs)} use", null)
    PredictionKind.DEVICE_LOW ->
        Shown(R.drawable.ic_bs_clock, "${p.targetLevel}% around ${aroundDay(p.predictedAtMs, now)}", daysIn(p.predictedAtMs - now))
    PredictionKind.HEALTH_80 -> {
        val months = ((p.predictedAtMs - now) / DAY_MS / MONTH_DAYS).coerceAtLeast(0.0)
        Shown(R.drawable.ic_bs_trend, HealthTrend.text(months), "If the trend continues")
    }
}

/** The open predictions worth showing now: past moments that have not happened yet are hidden. */
private fun visibleOpen(all: List<PredictionEntity>, deviceId: String, now: Long): List<Pair<PredictionEntity, PredictionKind>> =
    all.filter { it.deviceId == deviceId && it.status == PredictionStatus.OPEN.name }
        .mapNotNull { p -> kindOf(p)?.let { p to it } }
        .filter { (p, k) -> (k.levelCrossing || k == PredictionKind.HEALTH_80 || p.predictedAtMs >= now - 60 * 60_000L) && PredictionRules.showable(k, p.predictedAtMs, now) }
        .sortedBy { (p, k) -> if (k == PredictionKind.HEALTH_80) Long.MAX_VALUE else p.predictedAtMs }

/** The line under a prediction: its track record, or "Learning: N more days". */
fun trackRecordLine(all: List<PredictionEntity>, deviceId: String, kind: PredictionKind): String =
    if (kind == PredictionKind.HEALTH_80) "Learning: scored when health reaches 80%"
    else PredictionScoring.text(PredictionTracker.resolved(all, deviceId, kind))

@Composable
private fun Item(p: PredictionEntity, kind: PredictionKind, all: List<PredictionEntity>, now: Long) {
    val s = describe(p, kind, now)
    PredictionRow(s.icon, s.outcome, s.lead, trackRecordLine(all, p.deviceId, kind))
}

/** One line for the phone card: the next open prediction and its track record, or null. */
fun cardPredictionLine(all: List<PredictionEntity>, deviceId: String, now: Long, skipFull: Boolean = false): String? {
    val (p, k) = visibleOpen(all, deviceId, now)
        .firstOrNull { (p, k) -> !(skipFull && k == PredictionKind.TARGET_CHARGE_ALARM && p.targetLevel == 100) } ?: return null
    val s = describe(p, k, now)
    return "${s.outcome} · ${trackRecordLine(all, deviceId, k)}"
}

/** Predictions section of the Phone screen: every open prediction with its track record. */
@Composable
fun PhonePredictions(deviceId: String, now: Long, nothingYet: @Composable () -> Unit) {
    val all by rememberPredictions()
    val open = visibleOpen(all, deviceId, now)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open.isEmpty()) nothingYet() else open.forEach { (p, k) -> Item(p, k, all, now) }
    }
}

/** "Coming up" on the Devices screen: open predictions of connected accessories. */
fun LazyListScope.comingUp(others: List<BatteryState>, all: List<PredictionEntity>, now: Long, title: @Composable (String) -> Unit) {
    // Accessories in their case are stale but their predictions (earbuds before use) still count.
    val rows = others
        .flatMap { s -> visibleOpen(all, s.deviceId, now).map { (p, k) -> Triple(s, p, k) } }
        .take(3)
    if (rows.isEmpty()) return
    item { title("Coming up") }
    items(rows.size, key = { "c" + rows[it].second.id }) { i ->
        val (s, p, k) = rows[i]
        val shown = describe(p, k, now)
        PredictionRow(shown.icon, "${s.name}: ${shown.outcome}", shown.lead, trackRecordLine(all, s.deviceId, k))
    }
}
