package com.rehansyed.batterysync.shared

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** What a period of readings added up to. */
data class PeriodTotals(
    val usedPct: Int,
    val charges: Int,
    /** Null when the readings carry no screen data. */
    val screenOnMs: Long?,
    val wearCycles: Double,
)

/** Daily and weekly summary notifications: the text and when each is next due. */
object Summaries {
    const val DAILY_HOUR = 21
    val WEEKLY_DAY: DayOfWeek = DayOfWeek.FRIDAY
    const val WEEKLY_HOUR = 18

    /** A charging run shorter than this many points gained is trickle noise, not a charge. */
    private const val MIN_CHARGE_GAIN = 5

    /** A screen-on reading counts at most this long (the phone writes one at least every few minutes). */
    private const val MAX_SCREEN_GAP_MS = 15 * 60_000L

    /** Totals over readings (oldest first) inside [fromMs, toMs]. */
    fun totals(points: List<ReadingPoint>, fromMs: Long, toMs: Long): PeriodTotals {
        val p = points.filter { it.timestampMs in fromMs..toMs }.sortedBy { it.timestampMs }
        var used = 0
        var screen = 0L
        var anyScreen = false
        for (i in p.indices) {
            val a = p[i]
            val b = p.getOrNull(i + 1)
            if (a.screenOn != null) anyScreen = true
            if (b != null && !a.charging && !b.charging && b.level < a.level) used += a.level - b.level
            if (a.screenOn == true) screen += ((b?.timestampMs ?: toMs) - a.timestampMs).coerceIn(0L, MAX_SCREEN_GAP_MS)
        }
        var charges = 0
        var wear = 0.0
        var i = 0
        while (i < p.size) {
            if (!p[i].charging) { i++; continue }
            var j = i
            while (j + 1 < p.size && p[j + 1].charging) j++
            // Charging from the level the run started at (the point before it, when there is one).
            val from = if (i > 0) minOf(p[i - 1].level, p[i].level) else p[i].level
            val gain = p[j].level - from
            if (gain >= MIN_CHARGE_GAIN) {
                charges++
                wear += WearModel.wear(from, p[j].level)
            }
            i = j + 1
        }
        return PeriodTotals(used, charges, if (anyScreen) screen else null, wear)
    }

    private fun times(n: Int) = if (n == 1) "once" else "$n times"

    /** "Today: used 31 %, charged 2 times, screen on 4 h 12 min, health 87 %". */
    fun dailyText(t: PeriodTotals, healthPct: Float?): String = buildString {
        append("Today: used ${t.usedPct} %, ")
        append(if (t.charges == 0) "not charged" else "charged ${times(t.charges)}")
        t.screenOnMs?.let { append(", screen on ${AppsTabLogic.duration(it)}") }
        healthPct?.let { append(", health ${it.toInt()} %") }
    }

    /** "This week: used 212 %, charged 9 times (last week 8), screen on 26 h 40 min, wear 6.3 cycles". */
    fun weeklyText(t: PeriodTotals, last: PeriodTotals?): String = buildString {
        append("This week: used ${t.usedPct} %, ")
        append(if (t.charges == 0) "not charged" else "charged ${times(t.charges)}")
        if (last != null && last.charges > 0) append(" (last week ${last.charges})")
        t.screenOnMs?.let { append(", screen on ${AppsTabLogic.duration(it)}") }
        if (t.wearCycles > 0) append(", wear ${"%.1f".format(java.util.Locale.ENGLISH, t.wearCycles)} cycles")
    }

    /** Next 21:00 strictly after [nowMs] in [zone]. */
    fun nextDaily(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        var t = now.toLocalDate().atTime(DAILY_HOUR, 0).atZone(zone)
        if (!t.isAfter(now)) t = now.toLocalDate().plusDays(1).atTime(DAILY_HOUR, 0).atZone(zone)
        return t.toInstant().toEpochMilli()
    }

    /** Next Friday 18:00 strictly after [nowMs] in [zone]. */
    fun nextWeekly(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val now: ZonedDateTime = Instant.ofEpochMilli(nowMs).atZone(zone)
        var days = (WEEKLY_DAY.value - now.dayOfWeek.value + 7) % 7
        var t = now.toLocalDate().plusDays(days.toLong()).atTime(WEEKLY_HOUR, 0).atZone(zone)
        if (!t.isAfter(now)) t = now.toLocalDate().plusDays((days + 7).toLong()).atTime(WEEKLY_HOUR, 0).atZone(zone)
        return t.toInstant().toEpochMilli()
    }
}
