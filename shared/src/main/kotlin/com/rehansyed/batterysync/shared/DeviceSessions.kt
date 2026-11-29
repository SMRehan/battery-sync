package com.rehansyed.batterysync.shared

import java.util.Locale

/**
 * What a charge list is about: a whole device (the phone, the watch, another Bluetooth device) or one part of
 * earbuds (left bud, right bud, case).
 */
data class SessionSubject(val deviceId: String, val part: BudPart? = null) {
    /** Stable key used in navigation ids: "watch" or "AA:BB:CC#LEFT". */
    val key: String get() = if (part == null) deviceId else "$deviceId#${part.name}"

    /** Short name for a selector chip: the part, or [deviceName] for a whole device. */
    fun label(deviceName: String): String = part?.label ?: deviceName

    companion object {
        fun parse(key: String): SessionSubject {
            val i = key.lastIndexOf('#')
            if (i > 0) {
                val part = BudPart.entries.firstOrNull { it.name == key.substring(i + 1) }
                if (part != null) return SessionSubject(key.substring(0, i), part)
            }
            return SessionSubject(key)
        }
    }
}

/** One stored reading with everything session building needs; part fields are null when not reported. */
data class SessionReading(
    val timestampMs: Long,
    val level: Int,
    /** The device's own charging flag (charging or full). */
    val charging: Boolean,
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
)

/** Charge totals over a set of sessions. */
data class ChargeTotals(val count: Int, val gainedPct: Int, val wearCycles: Double, val avgRatePerHour: Double?)

/**
 * Charge sessions for devices that have no live charge tracker (the watch, Bluetooth accessories, each earbuds part),
 * built from the stored readings only. A reading table sparsely filled by Bluetooth broadcasts or a watch backlog has
 * holes; a charge continues across a hole when the readings on both sides are charging and the level did not fall.
 */
object DeviceSessions {
    /** A charge may span a hole this long between two charging readings. */
    const val HOLE_MS = 3 * 3_600_000L

    /** A finished charge shorter than this must have gained at least [MIN_FAST_GAIN] points to count. */
    const val MIN_CHARGE_MS = 5 * 60_000L
    const val MIN_FAST_GAIN = 2

    /** Smallest gain of a finished charge. */
    const val MIN_GAIN_PCT = 1

    /** A charge whose last reading is this recent, and the latest of all, is still going. */
    const val ONGOING_MS = 30 * 60_000L

    /** The reading that ends a charge extends it if it follows within this time (or shows a higher level). */
    const val END_NEAR_MS = 45 * 60_000L

    /** A rate over less than this is noise and is not shown. */
    const val MIN_RATE_MS = 10 * 60_000L

    /** Readings of one earbuds part (only those where the part has a level), with the part's own charging flag. */
    fun partPoints(readings: List<SessionReading>, part: BudPart): List<ReadingPoint> =
        readings.sortedBy { it.timestampMs }.mapNotNull { r ->
            val v = when (part) { BudPart.LEFT -> r.left; BudPart.RIGHT -> r.right; BudPart.CASE -> r.case }?.takeIf { it in 0..100 }
                ?: return@mapNotNull null
            val flag = when (part) { BudPart.LEFT -> r.leftCharging; BudPart.RIGHT -> r.rightCharging; BudPart.CASE -> r.caseCharging }
            ReadingPoint(r.timestampMs, v, flag == true, null)
        }

    /** The whole device's own level and charging flag. */
    fun devicePoints(readings: List<SessionReading>): List<ReadingPoint> =
        readings.sortedBy { it.timestampMs }.filter { it.level in 0..100 }.map { ReadingPoint(it.timestampMs, it.level, it.charging, null) }

    /**
     * The subjects of a device: for earbuds the parts that have at least one level (left, right, case), and the
     * whole device when none has one; for everything else the whole device.
     */
    fun subjects(deviceId: String, earbuds: Boolean, readings: List<SessionReading>): List<SessionSubject> {
        if (!earbuds) return listOf(SessionSubject(deviceId))
        val parts = BudPart.entries.filter { part -> partPoints(readings, part).isNotEmpty() }
        return if (parts.isEmpty()) listOf(SessionSubject(deviceId)) else parts.map { SessionSubject(deviceId, it) }
    }

    /** The reading series of [subject]. */
    fun points(subject: SessionSubject, readings: List<SessionReading>): List<ReadingPoint> =
        subject.part?.let { partPoints(readings, it) } ?: devicePoints(readings)

    /** Charge sessions of [subject] from [readings], newest first. */
    fun charges(subject: SessionSubject, readings: List<SessionReading>, nowMs: Long): List<SessionItem> =
        charges(points(subject, readings), nowMs)

    /**
     * Charges in [points] (any order): runs of charging readings. A run is cut by a hole over [holeMs] or by a fall of
     * more than [DrainMath.SESSION_MERGE_MAX_FALL] points (a charge was missed between them). Runs close together are
     * joined and tiny ones dropped as in [DrainMath.tidySessions]. Newest first.
     */
    fun charges(points: List<ReadingPoint>, nowMs: Long, holeMs: Long = HOLE_MS): List<SessionItem> {
        val pts = points.filter { it.level in 0..100 }.sortedBy { it.timestampMs }
        val rows = mutableListOf<SessionRow>()
        var i = 0
        while (i < pts.size) {
            if (!pts[i].charging) { i++; continue }
            val first = pts[i]
            var last = first
            var j = i + 1
            while (j < pts.size && pts[j].charging) {
                val p = pts[j]
                if (p.timestampMs - last.timestampMs > holeMs || last.level - p.level > DrainMath.SESSION_MERGE_MAX_FALL) break
                last = p
                j++
            }
            var endMs = last.timestampMs
            var endLevel = last.level
            val next = pts.getOrNull(j)
            if (next != null && !next.charging) {
                val gap = next.timestampMs - last.timestampMs
                if (gap <= holeMs && (next.level > last.level || (next.level == last.level && gap <= END_NEAR_MS))) {
                    endMs = next.timestampMs
                    endLevel = next.level
                }
            }
            val ongoing = next == null && nowMs - last.timestampMs < ONGOING_MS
            rows += SessionRow(first.timestampMs, endMs, first.level, endLevel, null, ongoing)
            i = j
        }
        return DrainMath.tidySessions(rows, minGainPct = MIN_GAIN_PCT)
            .filter { it.ongoing || it.endMs - it.startMs >= MIN_CHARGE_MS || it.endLevel - it.startLevel >= MIN_FAST_GAIN }
            .map { SessionItem(SessionKind.CHARGE, it.startMs, it.endMs, it.startLevel, it.endLevel, null, it.ongoing) }
            .sortedByDescending { it.startMs }
    }

    /** Points gained per hour; null for an unfinished or very short charge. */
    fun ratePerHour(item: SessionItem): Double? =
        if (item.ongoing || item.durationMs < MIN_RATE_MS) null else SessionsLogic.ratePerHour(item.pct.toDouble(), item.durationMs)

    fun rateText(rate: Double): String = "%.0f%% per hour".format(Locale.ENGLISH, rate)

    /** Second line of a charge row: "+50% · 37% per hour · wear 0.21 cycles". */
    fun subLine(item: SessionItem): String {
        val parts = mutableListOf("+${item.pct}%")
        ratePerHour(item)?.let { parts += rateText(it) }
        parts += "wear %.2f cycles".format(Locale.ENGLISH, item.wear)
        return parts.joinToString(" · ")
    }

    /** Totals of the finished or ongoing charges that started at or after [sinceMs]. */
    fun totals(items: List<SessionItem>, sinceMs: Long = Long.MIN_VALUE): ChargeTotals {
        val list = items.filter { it.kind == SessionKind.CHARGE && it.startMs >= sinceMs }
        val timed = list.filter { !it.ongoing && it.durationMs >= MIN_RATE_MS }
        val ms = timed.sumOf { it.durationMs }
        return ChargeTotals(
            count = list.size,
            gainedPct = list.sumOf { it.pct },
            wearCycles = list.sumOf { it.wear },
            avgRatePerHour = SessionsLogic.ratePerHour(timed.sumOf { it.pct }.toDouble(), ms),
        )
    }

    /** "5 charges · 210% gained · 1.20 cycles of wear". */
    fun totalsText(t: ChargeTotals): String = listOf(
        if (t.count == 1) "1 charge" else "${t.count} charges",
        "${t.gainedPct}% gained",
        "%.2f cycles of wear".format(Locale.ENGLISH, t.wearCycles),
    ).joinToString(" · ")
}
