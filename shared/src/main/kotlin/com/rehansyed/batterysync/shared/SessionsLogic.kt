package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

enum class SessionKind { CHARGE, DISCHARGE }

/** One stored reading with the extra fields the Session page needs (current, temperature). */
data class SessionPoint(
    val timestampMs: Long,
    val level: Int,
    val charging: Boolean,
    val screenOn: Boolean?,
    val temperatureC: Float? = null,
    val currentMa: Int? = null,
) {
    fun toReading() = ReadingPoint(timestampMs, level, charging, screenOn, temperatureC)
}

/** A charge or a discharge, as listed on the Sessions page. */
data class SessionItem(
    val kind: SessionKind,
    val startMs: Long,
    val endMs: Long,
    val startLevel: Int,
    val endLevel: Int,
    val mah: Double?,
    val ongoing: Boolean = false,
) {
    val durationMs: Long get() = endMs - startMs

    /** Points gained (charge) or used (discharge), never negative. */
    val pct: Int get() = if (kind == SessionKind.CHARGE) (endLevel - startLevel).coerceAtLeast(0) else (startLevel - endLevel).coerceAtLeast(0)

    /** Navigation key: "c<start>" for a charge, "d<start>" for a discharge. */
    val id: String get() = (if (kind == SessionKind.CHARGE) "c" else "d") + startMs

    /** Wear in full-cycle equivalents; only charges wear the battery. */
    val wear: Double get() = if (kind == SessionKind.CHARGE) WearModel.wear(startLevel, endLevel) else 0.0
}

/** Screen on / off split of a session. */
data class ScreenSplit(val onMs: Long, val offMs: Long, val onPct: Double, val offPct: Double, val known: Boolean) {
    val totalMs: Long get() = onMs + offMs
    val onShare: Double get() = if (totalMs <= 0) 0.0 else onMs.toDouble() / totalMs
}

data class SessionStats(
    val avgCurrentMa: Int?,
    /** Largest current in the direction of the session: highest for a charge, lowest for a discharge. */
    val peakCurrentMa: Int?,
    val screenOnAvgCurrentMa: Int?,
    val peakTempC: Float?,
)

data class DayBar(val dayStartMs: Long, val chargedPct: Int, val usedPct: Int)

data class WeekSummary(val bars: List<DayBar>, val chargedPct: Int, val usedPct: Int, val wearCycles: Double)

data class DayGroup(val day: LocalDate, val items: List<SessionItem>)

object SessionsLogic {
    /** Readings further apart than this end a discharge run (the phone was off or nothing was recorded). */
    const val DISCHARGE_GAP_MS = 60 * 60_000L
    const val MIN_DISCHARGE_MS = 20 * 60_000L
    const val MIN_DISCHARGE_DROP = 1

    /**
     * Discharges found in the readings: runs of consecutive non-charging readings lasting at least [minMs] with a level
     * drop of at least [minDrop]. A gap over [maxGapMs] ends a run. [capacityMah] turns the drop into an estimated mAh.
     */
    fun discharges(
        points: List<ReadingPoint>,
        nowMs: Long,
        capacityMah: Double? = null,
        minMs: Long = MIN_DISCHARGE_MS,
        minDrop: Int = MIN_DISCHARGE_DROP,
        maxGapMs: Long = DISCHARGE_GAP_MS,
    ): List<SessionItem> {
        val out = mutableListOf<SessionItem>()
        var run = mutableListOf<ReadingPoint>()
        fun flush() {
            if (run.size >= 2) {
                val a = run.first(); val b = run.last()
                val drop = a.level - b.level
                if (b.timestampMs - a.timestampMs >= minMs && drop >= minDrop) {
                    val ongoing = nowMs - b.timestampMs < 20 * 60_000L
                    out += SessionItem(SessionKind.DISCHARGE, a.timestampMs, b.timestampMs, a.level, b.level,
                        capacityMah?.let { drop / 100.0 * it }, ongoing)
                }
            }
            run = mutableListOf()
        }
        for (p in points.sortedBy { it.timestampMs }) {
            if (p.charging) { flush(); continue }
            if (run.isNotEmpty() && p.timestampMs - run.last().timestampMs > maxGapMs) flush()
            run += p
        }
        flush()
        return out.sortedByDescending { it.startMs }
    }

    /** Charges (stored sessions merged with ones found in the readings) and discharges together, newest first. */
    fun items(stored: List<SessionRow>, points: List<ReadingPoint>, nowMs: Long, capacityMah: Double?): List<SessionItem> {
        val charges = DrainMath.tidySessions(DrainMath.mergeSessions(stored, points, nowMs)).map {
            SessionItem(SessionKind.CHARGE, it.startMs, it.endMs, it.startLevel, it.endLevel, it.mah, it.ongoing)
        }
        return (charges + discharges(points, nowMs, capacityMah)).sortedByDescending { it.startMs }
    }

    fun filter(items: List<SessionItem>, kind: SessionKind?): List<SessionItem> =
        if (kind == null) items else items.filter { it.kind == kind }

    /** Items grouped by the local day they started, newest day first. */
    fun groupByDay(items: List<SessionItem>, zone: ZoneId = ZoneId.systemDefault()): List<DayGroup> =
        items.sortedByDescending { it.startMs }
            .groupBy { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() }
            .map { (d, list) -> DayGroup(d, list) }
            .sortedByDescending { it.day }

    /** The last 7 calendar days (today last): charged and used points per day, and the totals for the whole week. */
    fun week(items: List<SessionItem>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): WeekSummary {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
        val bars = days.map { day ->
            val of = items.filter { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() == day }
            DayBar(
                day.atStartOfDay(zone).toInstant().toEpochMilli(),
                of.filter { it.kind == SessionKind.CHARGE }.sumOf { it.pct },
                of.filter { it.kind == SessionKind.DISCHARGE }.sumOf { it.pct },
            )
        }
        val inWeek = items.filter { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() in days }
        return WeekSummary(bars, bars.sumOf { it.chargedPct }, bars.sumOf { it.usedPct }, inWeek.sumOf { it.wear })
    }

    /**
     * Time and points with the screen on and off between [startMs] and [endMs]. Holes over [maxGapMs] are skipped.
     * [known] is false when no reading in the window says whether the screen was on.
     */
    fun split(points: List<ReadingPoint>, startMs: Long, endMs: Long, charge: Boolean, maxGapMs: Long = DISCHARGE_GAP_MS): ScreenSplit {
        val w = points.filter { it.timestampMs in startMs..endMs }.sortedBy { it.timestampMs }
        var onMs = 0L; var offMs = 0L; var onPct = 0.0; var offPct = 0.0
        for ((a, b) in w.zipWithNext()) {
            val dt = b.timestampMs - a.timestampMs
            if (dt <= 0 || dt > maxGapMs) continue
            val d = (if (charge) b.level - a.level else a.level - b.level).coerceAtLeast(0).toDouble()
            if (a.screenOn == true) { onMs += dt; onPct += d } else { offMs += dt; offPct += d }
        }
        return ScreenSplit(onMs, offMs, onPct, offPct, w.any { it.screenOn != null })
    }

    /** Points per hour; null when there is no time. */
    fun ratePerHour(pct: Double, ms: Long): Double? = if (ms <= 0) null else pct * 3_600_000.0 / ms

    fun stats(points: List<SessionPoint>, startMs: Long, endMs: Long, charge: Boolean): SessionStats {
        val w = points.filter { it.timestampMs in startMs..endMs }
        val cur = w.mapNotNull { it.currentMa }
        val on = w.filter { it.screenOn == true }.mapNotNull { it.currentMa }
        return SessionStats(
            avgCurrentMa = cur.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            peakCurrentMa = if (charge) cur.maxOrNull() else cur.minOrNull(),
            screenOnAvgCurrentMa = on.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            peakTempC = w.mapNotNull { it.temperatureC }.maxOrNull(),
        )
    }

    /** Highest temperature among [points] in the window, or null. */
    fun peakTemp(points: List<ReadingPoint>, startMs: Long, endMs: Long): Float? =
        points.filter { it.timestampMs in startMs..endMs }.mapNotNull { it.temperatureC }.maxOrNull()

    // ---- text ----

    private fun mah(v: Double) = "%,.0f mAh".format(Locale.ENGLISH, v)

    fun signed(v: Int): String = (if (v < 0) "−" else "+") + abs(v)

    fun deltaText(item: SessionItem): String = (if (item.kind == SessionKind.CHARGE) "+" else "−") + item.pct + "%"

    fun range(item: SessionItem): String = "${item.startLevel}% → ${item.endLevel}%"

    fun title(item: SessionItem): String {
        val verb = if (item.kind == SessionKind.CHARGE) "Charged" else "Used"
        return if (item.ongoing) "$verb so far · ${range(item)}" else "$verb for ${AppsTabLogic.duration(item.durationMs)} · ${range(item)}"
    }

    /** Second line of a row: charge "+69 mAh · wear 0.11 cycles · up to 31.0 °C", discharge "Screen on 21 min (54%) · −250 mAh". */
    fun subLine(item: SessionItem, split: ScreenSplit?, peakTempC: Float?, tempUnit: TempUnit = TempUnit.CELSIUS): String {
        val parts = mutableListOf<String>()
        if (item.kind == SessionKind.CHARGE) {
            item.mah?.takeIf { it > 0 }?.let { parts += "+" + mah(it) }
            parts += "wear %.2f cycles".format(Locale.ENGLISH, item.wear)
            peakTempC?.let { parts += "up to ${UnitFormat.formatTemp(it, tempUnit).replace(' ', '\u00A0')}" }
        } else {
            if (split != null && split.known && split.totalMs > 0) {
                parts += "Screen on ${AppsTabLogic.duration(split.onMs)} (${(split.onShare * 100).toInt()}%)"
            }
            item.mah?.let { parts += "−" + mah(it) }
        }
        return parts.joinToString(" · ")
    }
}

/** A finished charge, as the Wear page needs it. */
data class WearSession(val startMs: Long, val endMs: Long, val startLevel: Int, val endLevel: Int, val chargedMah: Double?) {
    val wear: Double get() = WearModel.wear(startLevel, endLevel)
}

data class WearTile(val label: String, val perDay: Double, val cycles: Double)

/** One long charge on the capacity-over-time scatter. */
data class CapacityPoint(
    val endMs: Long,
    val capacityMah: Double,
    val chargedMah: Double,
    val startLevel: Int,
    val endLevel: Int,
    /** Capacity as a share of the design capacity, or null when that is unknown. */
    val healthPct: Double?,
)

data class LinearTrend(val slopeMahPerDay: Double, val interceptMah: Double, val originMs: Long) {
    fun valueAt(ms: Long): Double = interceptMah + slopeMahPerDay * (ms - originMs) / DAY_MS
}

data class CumulativePoint(val ms: Long, val cycles: Double)

enum class WearRange(val label: String, val days: Int?) { QUARTER("Quarter", 91), YEAR("Year", 365), ALL("All", null) }

private const val DAY_MS = 86_400_000.0

object WearStats {
    /** Wear of the charges that ended in [fromMs, toMs]. */
    fun cycles(sessions: List<WearSession>, fromMs: Long, toMs: Long): Double =
        sessions.filter { it.endMs in fromMs..toMs }.sumOf { it.wear }

    /** Days of data behind a window: the window itself, or the time since first use when that is shorter (at least 1). */
    fun daysCovered(windowDays: Int, firstUseMs: Long?, nowMs: Long): Double {
        val since = if (firstUseMs == null) 1.0 else ((nowMs - firstUseMs) / DAY_MS).coerceAtLeast(1.0)
        return minOf(windowDays.toDouble(), since)
    }

    fun perDay(sessions: List<WearSession>, windowDays: Int, nowMs: Long): Double {
        val first = sessions.minOfOrNull { it.startMs }
        val from = nowMs - (windowDays * DAY_MS).toLong()
        return cycles(sessions, from, nowMs) / daysCovered(windowDays, first, nowMs)
    }

    /** Tiles for the past 7 days, 30 days, year and since first use (the last one has no label date here: see [firstUseMs]). */
    fun tiles(sessions: List<WearSession>, nowMs: Long): List<WearTile> {
        val first = sessions.minOfOrNull { it.startMs }
        fun tile(label: String, days: Int): WearTile {
            val from = nowMs - (days * DAY_MS).toLong()
            return WearTile(label, perDay(sessions, days, nowMs), cycles(sessions, from, nowMs))
        }
        val sinceDays = if (first == null) 1 else ((nowMs - first) / DAY_MS).toInt().coerceAtLeast(1) + 1
        return listOf(tile("Past 7 days", 7), tile("Past 30 days", 30), tile("Past year", 365), tile("Since first use", sinceDays))
    }

    /** Whole days of data; the "usual" figure is only shown once there are [MIN_DAYS_FOR_USUAL]. */
    const val MIN_DAYS_FOR_USUAL = 7

    fun daysOfData(sessions: List<WearSession>, nowMs: Long): Int {
        val first = sessions.minOfOrNull { it.startMs } ?: return 0
        return ((nowMs - first) / DAY_MS).toInt()
    }

    /** One point per charge that gained at least [minGainPct] points with a charge amount; implausible capacities are left out when the design capacity is known. */
    fun capacityPoints(sessions: List<WearSession>, designMah: Double?, minGainPct: Int = 60): List<CapacityPoint> =
        sessions.mapNotNull { s ->
            val gain = s.endLevel - s.startLevel
            val charged = s.chargedMah ?: return@mapNotNull null
            if (gain < minGainPct || charged <= 0.0) return@mapNotNull null
            val cap = charged / (gain / 100.0)
            if (designMah != null && designMah > 0 && (cap / designMah < 0.6 || cap / designMah > 1.25)) return@mapNotNull null
            CapacityPoint(s.endMs, cap, charged, s.startLevel, s.endLevel, designMah?.takeIf { it > 0 }?.let { cap / it * 100 })
        }.sortedBy { it.endMs }

    /** Least-squares line through the points; null with fewer than [minPoints] or all on the same day. */
    fun trend(points: List<CapacityPoint>, minPoints: Int = 3): LinearTrend? {
        if (points.size < minPoints) return null
        val origin = points.first().endMs
        val xs = points.map { (it.endMs - origin) / DAY_MS }
        val ys = points.map { it.capacityMah }
        val mx = xs.average(); val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx < 1e-9) return null
        val sxy = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) }
        val slope = sxy / sxx
        return LinearTrend(slope, my - slope * mx, origin)
    }

    /** Running total of wear from [fromMs], one point per charge, starting at zero. */
    fun cumulative(sessions: List<WearSession>, fromMs: Long): List<CumulativePoint> {
        var sum = 0.0
        val out = mutableListOf<CumulativePoint>()
        for (s in sessions.filter { it.endMs >= fromMs }.sortedBy { it.endMs }) {
            if (out.isEmpty()) out += CumulativePoint(s.startMs.coerceAtLeast(fromMs), 0.0)
            sum += s.wear
            out += CumulativePoint(s.endMs, sum)
        }
        return out
    }

    /** Sessions inside the chosen range, ending at [nowMs]. */
    fun inRange(sessions: List<WearSession>, range: WearRange, nowMs: Long): List<WearSession> {
        val days = range.days ?: return sessions
        val from = nowMs - (days * DAY_MS).toLong()
        return sessions.filter { it.endMs >= from }
    }
}
