package com.rehansyed.batterysync.shared

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Learns the user's usual charging time and the earbuds' usual first use, from their own history. */
object UsualTimes {
    /** Fewest distinct days before a usual time is trusted. */
    const val MIN_DAYS = 3

    /** Sessions needed before weekdays and weekends are learned separately. */
    const val SPLIT_MIN_SESSIONS = 8

    private const val DAY_MIN = 24 * 60
    private val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun minuteOfDay(ms: Long, zone: ZoneId): Int {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        return t.hour * 60 + t.minute
    }

    fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun isWeekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY

    /** Median of minute-of-day values on a circle cut at [cutMinute], so 23:30 and 00:30 average near midnight. */
    fun medianMinute(minutes: List<Int>, cutMinute: Int): Int? {
        if (minutes.isEmpty()) return null
        val shifted = minutes.map { Math.floorMod(it - cutMinute, DAY_MIN) }.sorted()
        val n = shifted.size
        val med = if (n % 2 == 1) shifted[n / 2] else (shifted[n / 2 - 1] + shifted[n / 2]) / 2
        return Math.floorMod(med + cutMinute, DAY_MIN)
    }

    fun distinctDays(timesMs: List<Long>, zone: ZoneId): Int = timesMs.map { localDate(it, zone) }.toSet().size

    /** Days of charging history still needed before a usual charging time exists. */
    fun learningDays(plugInMs: List<Long>, zone: ZoneId = ZoneId.systemDefault()): Int =
        (MIN_DAYS - distinctDays(plugInMs, zone)).coerceAtLeast(0)

    /**
     * Usual plug-in minute of day from past charge starts. With at least [SPLIT_MIN_SESSIONS]
     * sessions, weekday and weekend are learned apart (when the matching group has 3 or more).
     *
     * @param weekend which group the answer is for, or null for all days.
     * @return null before [MIN_DAYS] distinct days.
     */
    fun usualChargeMinute(plugInMs: List<Long>, weekend: Boolean?, zone: ZoneId = ZoneId.systemDefault()): Int? {
        if (distinctDays(plugInMs, zone) < MIN_DAYS) return null
        val group = if (weekend != null && plugInMs.size >= SPLIT_MIN_SESSIONS) {
            plugInMs.filter { isWeekend(localDate(it, zone)) == weekend }.takeIf { it.size >= MIN_DAYS }
        } else null
        // Charging is mostly overnight: cut the circle at noon.
        return medianMinute((group ?: plugInMs).map { minuteOfDay(it, zone) }, 12 * 60)
    }

    /** The next usual plug-in after [nowMs] (today or tomorrow), or null while still learning. */
    fun nextUsualCharge(plugInMs: List<Long>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val today = localDate(nowMs, zone)
        for (offset in 0L..1L) {
            val date = today.plusDays(offset)
            val minute = usualChargeMinute(plugInMs, isWeekend(date), zone) ?: return null
            val t = date.atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
            if (t > nowMs) return t
        }
        return null
    }

    /**
     * Battery left at [usualAtMs] if nothing changes, from the drain profile and recent rate.
     * @return null without a usable rate.
     */
    fun batteryAtUsualCharge(
        predictor: Predictor,
        level: Int,
        nowMs: Long,
        usualAtMs: Long,
        nowHourOfWeek: Int,
        recentRate: Double?,
        profile: Map<Int, Double>,
    ): Int? {
        val minutes = ((usualAtMs - nowMs) / 60_000L).toInt()
        if (minutes <= 0) return null
        return predictor.levelAfter(level, minutes, nowHourOfWeek, recentRate, profile)
    }

    /** First connection of each local day, from connection or reading times. */
    fun firstUsePerDay(timesMs: List<Long>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Long> =
        timesMs.sorted().groupBy { localDate(it, zone) }.mapValues { it.value.first() }

    /**
     * Usual first-use minute of day on [day]'s weekday: the median of past first connections on
     * that weekday when there are [MIN_DAYS] of them, else of all days; null before [MIN_DAYS] days.
     */
    fun usualFirstUseMinute(timesMs: List<Long>, day: DayOfWeek, zone: ZoneId = ZoneId.systemDefault()): Int? {
        val firsts = firstUsePerDay(timesMs, zone)
        if (firsts.size < MIN_DAYS) return null
        val sameDay = firsts.filterKeys { it.dayOfWeek == day }.values.map { minuteOfDay(it, zone) }
        // Cut at 03:00: first use is a daytime event.
        return medianMinute(if (sameDay.size >= MIN_DAYS) sameDay else firsts.values.map { minuteOfDay(it, zone) }, 3 * 60)
    }

    /** The next usual first use after [nowMs] (today or tomorrow), or null while learning. */
    fun nextUsualUse(timesMs: List<Long>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val today = localDate(nowMs, zone)
        for (offset in 0L..1L) {
            val date = today.plusDays(offset)
            val minute = usualFirstUseMinute(timesMs, date.dayOfWeek, zone) ?: return null
            val t = date.atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
            if (t > nowMs) return t
        }
        return null
    }

    fun clock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).format(hhmm)

    private val dayName: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm")

    /** "23:40" when [ms] is on the same local day as [nowMs], else "Sun 13:08", so a time a day away is never read as today. */
    fun clockOnDay(ms: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val n = Instant.ofEpochMilli(nowMs).atZone(zone)
        return if (t.toLocalDate() == n.toLocalDate()) t.format(hhmm) else t.format(dayName)
    }
}

/** The decision "charge before your usual 08:10 use". */
data class EarbudsAdvice(val text: String, val projectedLevel: Int)

object EarbudsAdvisor {
    /** Level the earbuds should have at the usual use for it not to be cut short. */
    const val MIN_LEVEL_AT_USE = 25

    /**
     * @param drainPctPerHour the earbuds' own idle drain, or null to assume none.
     * @return advice when the projected level at [useAtMs] is below [minLevel], else null.
     */
    fun decide(
        level: Int,
        charging: Boolean,
        nowMs: Long,
        useAtMs: Long,
        drainPctPerHour: Double?,
        zone: ZoneId = ZoneId.systemDefault(),
        minLevel: Int = MIN_LEVEL_AT_USE,
    ): EarbudsAdvice? {
        if (charging || useAtMs <= nowMs) return null
        val hours = (useAtMs - nowMs) / 3_600_000.0
        val projected = (level - (drainPctPerHour ?: 0.0).coerceAtLeast(0.0) * hours).toInt().coerceAtLeast(0)
        if (projected >= minLevel) return null
        return EarbudsAdvice("Charge before your usual ${UsualTimes.clock(useAtMs, zone)} use", projected)
    }
}
