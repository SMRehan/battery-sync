package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.ZoneId

/** A strip rectangle in chart pixels. */
data class StripRect(val x: Float, val width: Float)

/** A charging period with the level at both ends; [gain] is what the chart's "+N%" chip says. */
data class ChargePeriod(val startMs: Long, val endMs: Long, val startLevel: Float, val endLevel: Float, val labelled: Boolean) {
    val durationMs: Long get() = endMs - startMs
    val gain: Int get() = Math.round(endLevel - startLevel)
}

/** Charged and used battery points for one calendar day (the week bars). */
data class DayTotals(val dayStartMs: Long, val chargedPct: Double, val usedPct: Double)

/** One Bluetooth reading drawn as a dot. */
data class ReadingDot(val timestampMs: Long, val level: Int)

/** Pure parts of the History chart: strips, charging periods, daily bars and Bluetooth dots. */
object HistoryChartMath {
    /** Every strip period is at least this wide so a short one never vanishes. */
    const val MIN_STRIP_DP = 4f

    /** A charging period gets a "+N%" chip from this length. */
    const val CHIP_MIN_MS = 60 * 60_000L

    /**
     * Maps [spans] on the time axis [startMs]..[endMs] to rectangles inside [left]..[left]+[width]. Each is at least
     * [minWidth] wide, kept inside the track, and anything outside the window is dropped or clipped.
     */
    fun stripRects(spans: List<Span>, startMs: Long, endMs: Long, left: Float, width: Float, minWidth: Float = MIN_STRIP_DP): List<StripRect> {
        val total = (endMs - startMs).coerceAtLeast(1).toFloat()
        val min = minOf(minWidth, width)
        return spans.filter { it.endMs > startMs && it.startMs < endMs }.map { s ->
            val a = left + width * ((s.startMs - startMs) / total).coerceIn(0f, 1f)
            val b = left + width * ((s.endMs - startMs) / total).coerceIn(0f, 1f)
            val w = maxOf(b - a, min)
            StripRect(minOf(a, left + width - w), w)
        }
    }

    /** Level at [t], interpolated between the readings around it; the nearest reading outside them. */
    fun levelAt(points: List<ReadingPoint>, t: Long): Float {
        if (points.isEmpty()) return 0f
        if (t <= points.first().timestampMs) return points.first().level.toFloat()
        for ((a, b) in points.zipWithNext()) {
            if (t in a.timestampMs..b.timestampMs) {
                if (b.timestampMs == a.timestampMs) return b.level.toFloat()
                return a.level + (b.level - a.level) * ((t - a.timestampMs).toFloat() / (b.timestampMs - a.timestampMs))
            }
        }
        return points.last().level.toFloat()
    }

    /** Charging [spans] with their start and end levels; labelled when at least [chipMinMs] long and the level rose. */
    fun chargePeriods(points: List<ReadingPoint>, spans: List<Span>, chipMinMs: Long = CHIP_MIN_MS): List<ChargePeriod> =
        spans.map { s ->
            val from = levelAt(points, s.startMs); val to = levelAt(points, s.endMs)
            ChargePeriod(s.startMs, s.endMs, from, to, s.durationMs >= chipMinMs && Math.round(to - from) > 0)
        }

    /**
     * Charged and used points per calendar day for [days] days from [startMs]. A pair of readings counts for the
     * day of its later reading: a rise into a charging reading is charged, a fall between two readings that are
     * not charging is used. Pairs further apart than [maxGapMs] are skipped.
     */
    fun dailyTotals(
        points: List<ReadingPoint>, startMs: Long, days: Int, zone: ZoneId = ZoneId.systemDefault(),
        maxGapMs: Long = DrainMath.MAX_GAP_MS,
    ): List<DayTotals> {
        val first = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
        val starts = (0..days).map { first.plusDays(it.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
        val charged = DoubleArray(days); val used = DoubleArray(days)
        for ((a, b) in points.zipWithNext()) {
            val dt = b.timestampMs - a.timestampMs
            if (dt <= 0 || dt > maxGapMs) continue
            val i = (0 until days).firstOrNull { b.timestampMs >= starts[it] && b.timestampMs < starts[it + 1] } ?: continue
            if (b.charging || a.charging) charged[i] += (b.level - a.level).coerceAtLeast(0).toDouble()
            else used[i] += (a.level - b.level).coerceAtLeast(0).toDouble()
        }
        return (0 until days).map { DayTotals(starts[it], charged[it], used[it]) }
    }

    /** Cycles of wear of the charges in [sessions] (the corrected [WearModel]); only rises count. */
    fun wearCycles(sessions: List<SessionRow>): Double = sessions.sumOf { WearModel.wear(it.startLevel, it.endLevel) }

    /** Bluetooth devices report rarely: one dot per reading inside the window, one per instant, oldest first. */
    fun bluetoothDots(points: List<ReadingPoint>, startMs: Long, endMs: Long): List<ReadingDot> =
        points.filter { it.timestampMs in startMs..endMs }.sortedBy { it.timestampMs }
            .associateBy { it.timestampMs }.values.map { ReadingDot(it.timestampMs, it.level) }

    /** Phones and watches report on their own; everything else is a Bluetooth accessory. */
    fun isBluetooth(kind: DeviceKind): Boolean = kind != DeviceKind.PHONE && kind != DeviceKind.WATCH && kind != DeviceKind.LAPTOP

    /** The y-axis maximum for the week bars: the next multiple of 50 above [maxPct], at least 100. */
    fun barAxisMax(maxPct: Double): Int = maxOf(100, (Math.ceil(maxPct / 50.0) * 50).toInt())
}
