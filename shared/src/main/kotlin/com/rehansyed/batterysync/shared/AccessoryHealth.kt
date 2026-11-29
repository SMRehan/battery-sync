package com.rehansyed.batterysync.shared

/** One full discharge of an accessory: from ≥ 90 % down to ≤ 20 % with no charging between. */
data class DischargeCycle(val startLevel: Int, val endLevel: Int, val activeMs: Long, val endedAtMs: Long) {
    /** Use time a full 100 % would give at this cycle's rate, in hours. */
    val hoursPerFullCharge: Double
        get() = activeMs / 3_600_000.0 * 100.0 / (startLevel - endLevel)
}

/** Health of an accessory relative to its rated battery life. */
data class AccessoryHealthEstimate(val healthPct: Double, val hoursPerFullCharge: Double, val cycles: Int)

/**
 * Health for devices that report only a level (earbuds, headphones, controllers).
 *
 * They report no charge in mAh, so capacity can't be measured. Instead: use time per full
 * charge ÷ the rated battery life the user enters (DESIGN.md "Health for every device").
 * Only time while the device is connected and reporting counts; gaps longer than
 * [maxGapMs] between readings are treated as "not in use" and skipped. The default is 90 min
 * because many earbuds report in 10 % steps, which arrive 40–60 min apart during normal use.
 */
class AccessoryHealth(
    private val startAtLeast: Int = 90,
    private val endAtMost: Int = 20,
    private val minCycles: Int = 3,
    private val cyclesToAverage: Int = 5,
    private val maxGapMs: Long = 90 * 60_000L,
) {
    /** Finds full discharge cycles in [points] (any order). */
    fun cycles(points: List<LevelPoint>): List<DischargeCycle> {
        val sorted = points.sortedBy { it.timestampMs }
        val result = mutableListOf<DischargeCycle>()
        var start: LevelPoint? = null
        var active = 0L
        var prev: LevelPoint? = null
        for (p in sorted) {
            if (p.charging) {
                start = null; active = 0; prev = p; continue
            }
            if (start == null) {
                if (p.level >= startAtLeast) { start = p; active = 0 }
                prev = p
                continue
            }
            val gap = p.timestampMs - (prev?.timestampMs ?: p.timestampMs)
            if (gap in 1..maxGapMs) active += gap
            if (p.level > (prev?.level ?: p.level)) {
                // Level went up without a charging flag: treat as a charge and restart.
                start = if (p.level >= startAtLeast) p else null
                active = 0
            } else if (p.level <= endAtMost) {
                if (active > 0) result += DischargeCycle(start.level, p.level, active, p.timestampMs)
                start = null; active = 0
            }
            prev = p
        }
        return result
    }

    /** @return null until [minCycles] cycles exist or when [ratedHours] is not positive. */
    fun estimate(points: List<LevelPoint>, ratedHours: Double): AccessoryHealthEstimate? {
        if (ratedHours <= 0) return null
        val recent = cycles(points).sortedByDescending { it.endedAtMs }.take(cyclesToAverage)
        if (recent.size < minCycles) return null
        val hours = recent.map { it.hoursPerFullCharge }.average()
        return AccessoryHealthEstimate((hours / ratedHours * 100).coerceIn(0.0, 150.0), hours, recent.size)
    }
}
