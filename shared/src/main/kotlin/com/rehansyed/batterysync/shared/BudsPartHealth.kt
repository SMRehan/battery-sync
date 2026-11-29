package com.rehansyed.batterysync.shared

import kotlin.math.roundToInt

/**
 * Health of one earbuds part.
 *
 * @property measuredHours hours of listening per full charge of this part, the median of [stretches] discharge stretches
 *   (for the case: listening hours it delivered per 100 % of its own level).
 * @property healthPct measured / rated, 0..[BudsPartHealth.MAX_HEALTH_PCT]; null while learning or without a rated life.
 */
data class PartHealth(
    val part: BudPart,
    val ratedHours: Double?,
    val measuredHours: Double?,
    val healthPct: Double?,
    val stretches: Int,
) {
    /** Qualifying stretches still missing before the first number; 0 once there are enough. */
    val moreNeeded: Int get() = (BudsPartHealth.MIN_STRETCHES - stretches).coerceAtLeast(0)
}

/**
 * Left, right and case health from each part's own discharge stretches (DESIGN.md "Health for every device": use time per
 * full charge divided by the rated life; no number until there are enough cycles).
 *
 * Earbud parts: a stretch is a run of consecutive readings of that part where the level never rises, the part is not
 * charging and no two readings are more than [maxGapMs] apart. Idle time at the start and end of a run (the same level
 * repeated) is trimmed, and a run whose rate implies more than [IDLE_FACTOR] times the rated life is dropped as "not in
 * use". A stretch needs a drop of at least [minDrop] points. Hours per 100 % = elapsed hours x 100 / drop; the part's
 * figure is the median of the newest [MAX_STRETCHES].
 *
 * Case: the case does not play audio, so its own wall-clock drain says nothing about listening time. Instead, in a
 * discharge stretch of the case (same rules), the earbuds' average rise while it drained is the listening charge the
 * case handed over: hours = rise / drop x the earbuds' rated hours (the spec's figure, so it matches the spec's
 * case-only rating; see [RatedLifeSpec.caseOnlyHours]).
 */
object BudsPartHealth {
    const val MIN_STRETCHES = 3
    const val MAX_STRETCHES = 15
    const val MIN_DROP = 10
    const val MAX_HEALTH_PCT = 110.0
    const val IDLE_FACTOR = 2.5

    private data class Sample(val t: Long, val level: Int, val charging: Boolean)
    private data class Run(val first: Int, val last: Int)

    private fun levelOf(r: StoredReading, part: BudPart): Int? =
        (when (part) { BudPart.LEFT -> r.left; BudPart.RIGHT -> r.right; BudPart.CASE -> r.case })?.takeIf { it in 0..100 }

    private fun chargingOf(r: StoredReading, part: BudPart): Boolean =
        when (part) { BudPart.LEFT -> r.leftCharging; BudPart.RIGHT -> r.rightCharging; BudPart.CASE -> r.caseCharging } == true

    /** Splits [s] (oldest first) into non-charging, non-rising, hole-free runs of indices, trimmed of idle ends. */
    private fun runs(s: List<Sample>, maxGapMs: Long): List<Run> {
        val out = ArrayList<Run>()
        var start = -1
        var last = -1
        fun close() {
            if (start >= 0 && last > start) {
                // Trailing idle: end at the first reading of the final level.
                var end = last
                while (end > start && s[end - 1].level == s[end].level) end--
                if (end > start) out += Run(start, end)
            }
            start = -1; last = -1
        }
        for (i in s.indices) {
            val p = s[i]
            if (p.charging) { close(); continue }
            if (start < 0) { start = i; last = i; continue }
            val prev = s[last]
            when {
                p.t - prev.t > maxGapMs || p.level > prev.level -> { close(); start = i; last = i }
                // Leading idle: still at the first level, so the stretch starts here instead.
                p.level == s[start].level && prev.level == s[start].level -> { start = i; last = i }
                else -> last = i
            }
        }
        close()
        return out
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Hours per 100 % for each qualifying stretch of an earbud, oldest first, as (endMs, hours). */
    internal fun budStretches(readings: List<StoredReading>, part: BudPart, ratedHours: Double?, maxGapMs: Long, minDrop: Int): List<Pair<Long, Double>> {
        val s = readings.mapNotNull { r -> levelOf(r, part)?.let { Sample(r.timestampMs, it, chargingOf(r, part)) } }
        return runs(s, maxGapMs).mapNotNull { run ->
            val drop = s[run.first].level - s[run.last].level
            val ms = s[run.last].t - s[run.first].t
            if (drop < minDrop || ms <= 0) return@mapNotNull null
            val hours = ms / 3_600_000.0 * 100.0 / drop
            if (ratedHours != null && hours > ratedHours * IDLE_FACTOR) null else s[run.last].t to hours
        }
    }

    /** Hours of listening handed to the earbuds per 100 % of case, for each qualifying case stretch, as (endMs, hours). */
    internal fun caseStretches(readings: List<StoredReading>, budRatedHours: Double, maxGapMs: Long, minDrop: Int): List<Pair<Long, Double>> {
        val rows = readings.filter { levelOf(it, BudPart.CASE) != null }
        val s = rows.map { Sample(it.timestampMs, levelOf(it, BudPart.CASE)!!, chargingOf(it, BudPart.CASE)) }
        return runs(s, maxGapMs).mapNotNull { run ->
            val drop = s[run.first].level - s[run.last].level
            if (drop < minDrop) return@mapNotNull null
            // Average rise of the earbuds that report, over the rows of this stretch.
            val rises = listOf(BudPart.LEFT, BudPart.RIGHT).mapNotNull { bud ->
                var rise = 0
                var seen = false
                var prev: Int? = null
                for (i in run.first..run.last) {
                    val v = levelOf(rows[i], bud) ?: continue
                    seen = true
                    prev?.let { if (v > it) rise += v - it }
                    prev = v
                }
                if (seen) rise else null
            }
            if (rises.isEmpty()) return@mapNotNull null
            val rise = rises.average()
            if (rise < minDrop) return@mapNotNull null
            s[run.last].t to rise / drop * budRatedHours
        }
    }

    /**
     * Health of the left, right and case from [readings] (any order, one window). Only parts that reported a level are
     * returned, in left, right, case order.
     */
    fun estimate(
        readings: List<StoredReading>,
        rated: EffectiveRated,
        maxGapMs: Long = MAX_GAP_MS,
        minDrop: Int = MIN_DROP,
    ): List<PartHealth> {
        val sorted = readings.sortedBy { it.timestampMs }
        return BudPart.entries.mapNotNull { part ->
            if (sorted.none { levelOf(it, part) != null }) return@mapNotNull null
            val (ratedHours, stretches) = when (part) {
                BudPart.CASE -> rated.caseOnlyHours to (rated.specEarbudHours?.let { caseStretches(sorted, it, maxGapMs, minDrop) } ?: emptyList())
                else -> rated.earbudHours to budStretches(sorted, part, rated.earbudHours, maxGapMs, minDrop)
            }
            val recent = stretches.sortedByDescending { it.first }.take(MAX_STRETCHES).map { it.second }
            val measured = if (recent.size >= MIN_STRETCHES) median(recent) else null
            val pct = if (measured != null && ratedHours != null && ratedHours > 0) (measured / ratedHours * 100).coerceIn(0.0, MAX_HEALTH_PCT) else null
            PartHealth(part, ratedHours, measured, pct, recent.size)
        }
    }

    /** Earbuds report in coarse steps, 40 to 60 minutes apart in normal use, so a hole is longer than the chart's 45 minutes. */
    const val MAX_GAP_MS = 90 * 60_000L

    /** The right-hand text of one part's row: the percentage, or why there is none. Never a number without cycles behind it. */
    fun valueText(h: PartHealth): String = when {
        h.healthPct != null -> "${h.healthPct.roundToInt()}%"
        h.ratedHours == null -> "No rated life"
        else -> "Learning: ${h.moreNeeded} more ${if (h.moreNeeded == 1) "cycle" else "cycles"}"
    }

    /** The second line of one part's row: the track record behind the number, or what is needed. */
    fun detailText(h: PartHealth): String = when {
        h.healthPct != null && h.measuredHours != null && h.ratedHours != null ->
            "${RatedLifeTable.hoursText(((h.measuredHours * 10).roundToInt() / 10.0))} h measured of a rated ${RatedLifeTable.hoursText(h.ratedHours)} h, " +
                "${h.stretches} ${if (h.stretches == 1) "cycle" else "cycles"}"
        h.ratedHours == null && h.part == BudPart.CASE -> "The case needs the model's spec; this model is not in the built-in list"
        h.ratedHours == null -> "Add a rated battery life to start"
        else -> "${h.stretches} of $MIN_STRETCHES cycles so far (a drop of $MIN_DROP points or more)"
    }

    /** The data source line under the section. */
    fun sourceText(r: EffectiveRated): String = when (r.source) {
        RatedSource.USER -> "Rated life: your value, ${RatedLifeTable.hoursText(r.earbudHours!!)} h per earbud" +
            (if (r.caseOnlyHours != null) "; case from the model's spec" else "")
        RatedSource.SPEC -> "Rated life: from the model's spec (${r.model}, ${RatedLifeTable.hoursText(r.earbudHours!!)} h per earbud with noise cancelling on)"
        RatedSource.NONE -> "Rated life: none yet. This model is not in the built-in list, so add one."
    }
}
