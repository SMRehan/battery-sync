package com.rehansyed.batterysync.shared

/** One health estimate in time (for example one charging session's capacity ratio). */
data class HealthPoint(val timestampMs: Long, val healthPct: Double)

/** Projects when battery health reaches a floor, from the user's own history. */
object HealthTrend {
    const val MIN_POINTS = 3
    const val MIN_SPAN_DAYS = 30
    private const val DAY_MS = 86_400_000.0
    private const val MONTH_DAYS = 30.4375

    /** Beyond this the answer is not worth showing. */
    const val MAX_MONTHS = 120.0

    /**
     * Months from [nowMs] until the linear trend of [points] crosses [target] %.
     * Needs [MIN_POINTS] points over [MIN_SPAN_DAYS] days and a falling trend.
     *
     * @return 0.0 if the trend is already at or below [target], null if there is not enough data,
     *   health is not falling, or it is more than [MAX_MONTHS] away.
     */
    fun monthsUntil(points: List<HealthPoint>, nowMs: Long, target: Double = 80.0): Double? {
        if (points.size < MIN_POINTS) return null
        val sorted = points.sortedBy { it.timestampMs }
        if ((sorted.last().timestampMs - sorted.first().timestampMs) / DAY_MS < MIN_SPAN_DAYS) return null
        val t0 = sorted.first().timestampMs
        val xs = sorted.map { (it.timestampMs - t0) / DAY_MS }
        val ys = sorted.map { it.healthPct }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx == 0.0) return null
        val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx // % per day
        if (slope >= 0) return null
        val fitNow = my + slope * ((nowMs - t0) / DAY_MS - mx)
        if (fitNow <= target) return 0.0
        val months = (fitNow - target) / -slope / MONTH_DAYS
        return months.takeIf { it <= MAX_MONTHS }
    }

    /** "About 14 months to 80% health". */
    fun text(months: Double, target: Int = 80): String = when {
        months < 1 -> "Under a month to $target% health"
        else -> "About ${Math.round(months)} months to $target% health"
    }
}
