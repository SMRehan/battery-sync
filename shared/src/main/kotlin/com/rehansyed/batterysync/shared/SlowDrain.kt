package com.rehansyed.batterysync.shared

/**
 * When a slowly draining battery (a Home Assistant camera or sensor reporting every few hours) reaches a level,
 * from a least-squares line through its current discharge: the readings since its level last went up (a charge or
 * a battery swap), within the last [WINDOW_MS]. Needs [MIN_POINTS] readings over at least [MIN_SPAN_MS] and a drop
 * of at least [MIN_DROP] points, so a flat or noisy line predicts nothing.
 */
object SlowDrain {
    const val WINDOW_MS = 14 * 24 * 3_600_000L
    const val MIN_SPAN_MS = 24 * 3_600_000L
    const val MIN_POINTS = 3
    const val MIN_DROP = 2
    /** Predictions further out than this are not made. */
    const val MAX_AHEAD_MS = 365 * 24 * 3_600_000L

    /** A rise of more than this many points ends the discharge (noise of a point or two does not). */
    private const val RISE = 2

    /** The readings of the current discharge, oldest first. */
    fun currentRun(points: List<LevelPoint>, nowMs: Long): List<LevelPoint> {
        val recent = points.filter { it.timestampMs in (nowMs - WINDOW_MS)..nowMs }.sortedBy { it.timestampMs }
        var start = 0
        for (i in 1 until recent.size) {
            if (recent[i].charging || recent[i].level > recent[i - 1].level + RISE) start = i
        }
        return recent.drop(start).filter { !it.charging }
    }

    /** Drain in points per hour (positive while draining), or null when the run is too short or not falling. */
    fun ratePerHour(points: List<LevelPoint>, nowMs: Long): Double? {
        val run = currentRun(points, nowMs)
        if (run.size < MIN_POINTS) return null
        if (run.last().timestampMs - run.first().timestampMs < MIN_SPAN_MS) return null
        if (run.first().level - run.last().level < MIN_DROP) return null
        val t0 = run.first().timestampMs
        val xs = run.map { (it.timestampMs - t0) / 3_600_000.0 }
        val ys = run.map { it.level.toDouble() }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx <= 0.0) return null
        val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
        return if (slope < 0) -slope else null
    }

    /** When the level reaches [target], counting from the newest reading ([level] at [atMs]); null without a drain or when already there. */
    fun reachAt(points: List<LevelPoint>, level: Int, atMs: Long, target: Int, nowMs: Long): Long? {
        if (level <= target) return null
        val rate = ratePerHour(points, nowMs) ?: return null
        val at = atMs + ((level - target) / rate * 3_600_000.0).toLong()
        return at.takeIf { it > nowMs && it - nowMs <= MAX_AHEAD_MS }
    }
}
