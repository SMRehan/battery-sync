package com.rehansyed.batterysync.shared

/**
 * One charge of the watch measured with its own charge counter: levels and counter readings
 * (µAh) at the start and end of the charging session.
 */
data class WatchChargeSample(
    val startLevel: Int,
    val endLevel: Int,
    val startUah: Long,
    val endUah: Long,
    val endedAtMs: Long,
) {
    val levelSpan: Int get() = endLevel - startLevel

    /** Full capacity this charge implies, in mAh: charge added ÷ fraction of the range it covered. */
    val capacityMah: Double
        get() = (endUah - startUah) / 1000.0 / (levelSpan / 100.0)
}

/** Measured capacity of the watch battery and, when a design capacity is known, its health. */
data class WatchHealthEstimate(val capacityMah: Double, val healthPct: Double?, val samples: Int)

/**
 * Watch health: the watch's own charge counter over full charges ÷ design capacity
 * (DESIGN.md "Health for every device").
 */
object WatchHealth {
    /** A charge counts only when it covers at least this many percentage points. */
    const val MIN_SPAN = 60
    const val MIN_SAMPLES = 2
    const val SAMPLES_TO_AVERAGE = 5

    /** Capacities outside this range are counter glitches (wrap-around, reset), not a battery. */
    private const val MIN_MAH = 50.0
    private const val MAX_MAH = 20_000.0

    fun usable(s: WatchChargeSample): Boolean =
        s.levelSpan >= MIN_SPAN && s.endUah > s.startUah && s.capacityMah in MIN_MAH..MAX_MAH

    /**
     * Average capacity of the last [SAMPLES_TO_AVERAGE] usable charges; null until
     * [MIN_SAMPLES] exist. [designMah] null or not positive leaves the health empty.
     */
    fun estimate(samples: List<WatchChargeSample>, designMah: Double?): WatchHealthEstimate? {
        val recent = samples.filter(::usable).sortedByDescending { it.endedAtMs }.take(SAMPLES_TO_AVERAGE)
        if (recent.size < MIN_SAMPLES) return null
        val capacity = recent.map { it.capacityMah }.average()
        val health = designMah?.takeIf { it > 0 }?.let { (capacity / it * 100).coerceIn(0.0, 150.0) }
        return WatchHealthEstimate(capacity, health, recent.size)
    }
}
