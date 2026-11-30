package com.rehansyed.batterysync.shared

/** One level reading for [RateEstimator]: when, the level in % and whether the device was charging. */
data class RatePoint(val atMs: Long, val level: Int, val charging: Boolean)

/**
 * An estimated rate. [pctPerHour] is signed (negative draining, positive charging); [atMs] is the newest reading it
 * rests on, [windowMs] the span of readings used and [points] how many of them.
 */
data class RateEstimate(val pctPerHour: Double, val atMs: Long, val windowMs: Long, val points: Int)

/**
 * Estimated %/h from successive level readings, for devices whose current nobody can measure (Bluetooth earbuds,
 * headphones, controllers, keyboards, Home Assistant sensors).
 *
 * Rules, in order:
 * 1. The newest reading must be younger than [STALE_MS] ([isStale]).
 * 2. Only the newest run of readings with the same charging state counts: a charging-state change ends the run, and so
 *    does a gap over [MAX_GAP_MS] between two readings.
 * 3. The run must span at least [minWindowMs] (20 min) and the level must have moved by at least [minSteps] points
 *    (max minus min), so one flicker never makes a rate.
 * 4. The rate is the least-squares slope of level over time, which averages out noise (a level that steps both up and
 *    down while "discharging"). Its sign must match the charging state (negative draining, positive charging), else null.
 * 5. The value is clamped to +-[MAX_ABS_PCT_PER_HOUR].
 */
object RateEstimator {
    const val MIN_WINDOW_MS = 20 * 60_000L
    const val MIN_STEPS = 2
    const val MAX_GAP_MS = 90 * 60_000L
    const val STALE_MS = 2 * 3_600_000L
    const val MAX_ABS_PCT_PER_HOUR = 120.0

    /** How far back callers need to read: older readings never take part. */
    const val LOOKBACK_MS = STALE_MS + 60 * 60_000L

    /** Whether an estimate whose newest reading was at [atMs] is too old to show at [nowMs]. */
    fun isStale(atMs: Long, nowMs: Long): Boolean = nowMs - atMs > STALE_MS

    /** The estimate from [points] (any order) as of [nowMs], or null when the rules above find none. */
    fun estimate(
        points: List<RatePoint>,
        nowMs: Long,
        minWindowMs: Long = MIN_WINDOW_MS,
        minSteps: Int = MIN_STEPS,
    ): RateEstimate? {
        val sorted = points.filter { it.atMs <= nowMs }.sortedBy { it.atMs }
        val newest = sorted.lastOrNull() ?: return null
        if (isStale(newest.atMs, nowMs)) return null
        // The newest run: same charging state, no gap over MAX_GAP_MS.
        var start = sorted.size - 1
        while (start > 0) {
            val prev = sorted[start - 1]
            if (prev.charging != newest.charging || sorted[start].atMs - prev.atMs > MAX_GAP_MS) break
            start--
        }
        val run = sorted.subList(start, sorted.size)
        val window = run.last().atMs - run.first().atMs
        if (run.size < 2 || window < minWindowMs) return null
        if (run.maxOf { it.level } - run.minOf { it.level } < minSteps) return null
        val slope = slopePerHour(run) ?: return null
        // Noise that puts the slope on the wrong side of the charging state is not a rate.
        if (newest.charging && slope <= 0.0) return null
        if (!newest.charging && slope >= 0.0) return null
        return RateEstimate(slope.coerceIn(-MAX_ABS_PCT_PER_HOUR, MAX_ABS_PCT_PER_HOUR), newest.atMs, window, run.size)
    }

    /** Least-squares slope of level against time in % per hour; null when all readings share one time. */
    internal fun slopePerHour(run: List<RatePoint>): Double? {
        val t0 = run.first().atMs
        val xs = run.map { (it.atMs - t0) / 3_600_000.0 }
        val ys = run.map { it.level.toDouble() }
        val mx = xs.average()
        val my = ys.average()
        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        if (den <= 1e-12) return null
        return num / den
    }

    /** A [RatePoint] from a stored reading: charging is CHARGING or FULL. */
    fun pointOf(atMs: Long, level: Int, chargeStateName: String): RatePoint =
        RatePoint(atMs, level, chargeStateName == "CHARGING" || chargeStateName == "FULL")
}
