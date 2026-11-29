package com.rehansyed.batterysync.shared

/** One line of the health-over-time chart: every point of one method. */
data class HealthLine(val method: HealthMethod, val points: List<HealthPoint>)

/**
 * Builds the lines of the health-over-time chart, one per method, and keeps the small stored
 * history for the methods that only exist as a latest value (the kernel's learned capacity and
 * Android's health). The app's own estimates are derived from the stored charging sessions.
 */
object HealthSeries {
    /** A line needs at least this many points to be drawn. */
    const val MIN_POINTS = 2

    /** Stored points kept per method (one per day, so about three years). */
    const val MAX_STORED = 1100

    private const val DAY_MS = 86_400_000L

    /** Methods in legend and drawing order: device data first. */
    val ORDER = listOf(
        HealthMethod.PRIVILEGED_LEARNED_CAPACITY,
        HealthMethod.SYSTEM_STATE_OF_HEALTH,
        HealthMethod.CHARGE_COUNTER,
        HealthMethod.CURRENT_INTEGRATION,
    )

    /** True for methods the app derives from its own charging sessions (drawn dashed). */
    fun isOwnEstimate(method: HealthMethod) =
        method == HealthMethod.CHARGE_COUNTER || method == HealthMethod.CURRENT_INTEGRATION

    private fun day(ms: Long, tzOffsetMs: Long) = Math.floorDiv(ms + tzOffsetMs, DAY_MS)

    /**
     * [points] plus ([timestampMs], [pct]), one point per day: a later reading the same day replaces
     * the earlier one. Sorted by time and capped at [MAX_STORED] (oldest dropped). Non-finite values are ignored.
     */
    fun addPoint(points: List<HealthPoint>, timestampMs: Long, pct: Double, tzOffsetMs: Long = 0): List<HealthPoint> {
        if (!pct.isFinite()) return points
        val d = day(timestampMs, tzOffsetMs)
        val sameDay = points.filter { day(it.timestampMs, tzOffsetMs) == d }
        // An older reading never replaces a newer one of the same day.
        if (sameDay.any { it.timestampMs > timestampMs }) return points
        val next = (points - sameDay.toSet() + HealthPoint(timestampMs, pct)).sortedBy { it.timestampMs }
        return if (next.size > MAX_STORED) next.takeLast(MAX_STORED) else next
    }

    /** "ts:pct,ts:pct" text for a small SharedPreferences value. */
    fun encode(points: List<HealthPoint>): String =
        points.joinToString(",") { "${it.timestampMs}:${"%.2f".format(java.util.Locale.ENGLISH, it.healthPct)}" }

    /** Inverse of [encode]; malformed entries are skipped. */
    fun decode(text: String?): List<HealthPoint> =
        text.orEmpty().split(',').mapNotNull { part ->
            val bits = part.split(':')
            val ts = bits.getOrNull(0)?.trim()?.toLongOrNull()
            val pct = bits.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (bits.size == 2 && ts != null && pct != null && pct.isFinite()) HealthPoint(ts, pct) else null
        }.sortedBy { it.timestampMs }

    /**
     * The own estimate of [method] after each qualifying session (the mean of the last few valid
     * sessions up to then, as [HealthEstimator.estimate] computes it), one point per day.
     */
    fun ownPoints(
        method: HealthMethod,
        sessions: List<ChargeSessionMeasurement>,
        designMah: Double,
        estimator: HealthEstimator = HealthEstimator(),
        tzOffsetMs: Long = 0,
    ): List<HealthPoint> {
        if (designMah <= 0) return emptyList()
        val own = sessions.filter { it.method == method }.sortedBy { it.endedAtMs }
        var points = emptyList<HealthPoint>()
        for (s in own) {
            if (estimator.sessionCapacity(s, designMah) == null) continue
            val e = estimator.estimate(method, own.filter { it.endedAtMs <= s.endedAtMs }, designMah) ?: continue
            points = addPoint(points, s.endedAtMs, e.healthPct, tzOffsetMs)
        }
        return points
    }

    /**
     * The y range (low, high) in percent for [lines]: the data padded by 2 points, rounded out to multiples of 5,
     * at least 10 points tall, so the lines never sit on the frame. Empty [lines] give 80..100.
     */
    fun yRange(lines: List<HealthLine>): Pair<Double, Double> {
        val all = lines.flatMap { l -> l.points.map { it.healthPct } }
        if (all.isEmpty()) return 80.0 to 100.0
        var lo = Math.floor((all.min() - 2) / 5) * 5
        var hi = Math.ceil((all.max() + 2) / 5) * 5
        if (hi - lo < 10) { val mid = (lo + hi) / 2; lo = Math.floor((mid - 5) / 5) * 5; hi = lo + 10 }
        return lo to hi
    }

    /**
     * Lines to draw: the app's own estimates from [sessions] (when [designMah] is known) and the
     * [stored] history of the device methods, in [ORDER], only those with at least [MIN_POINTS] points.
     */
    fun build(
        sessions: List<ChargeSessionMeasurement>,
        designMah: Double?,
        stored: Map<HealthMethod, List<HealthPoint>>,
        estimator: HealthEstimator = HealthEstimator(),
        tzOffsetMs: Long = 0,
    ): List<HealthLine> = ORDER.mapNotNull { m ->
        val points = if (isOwnEstimate(m)) {
            designMah?.let { ownPoints(m, sessions, it, estimator, tzOffsetMs) }.orEmpty()
        } else {
            stored[m].orEmpty().fold(emptyList<HealthPoint>()) { acc, p -> addPoint(acc, p.timestampMs, p.healthPct, tzOffsetMs) }
        }
        if (points.size >= MIN_POINTS) HealthLine(m, points) else null
    }
}
