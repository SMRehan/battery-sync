package com.rehansyed.batterysync.shared

/**
 * One health reading from one method, with when it was measured.
 *
 * @property healthPct capacity as a percentage of design capacity.
 * @property measuredAtMs when the value was measured (payload time for device data, now for own estimates).
 * @property sessionsUsed charging sessions behind the value (1 for a device figure).
 * @property spreadPct disagreement between those sessions, percent of the mean.
 */
data class HealthCandidate(
    val method: HealthMethod,
    val healthPct: Double,
    val measuredAtMs: Long,
    val sessionsUsed: Int = 1,
    val spreadPct: Double = 0.0,
)

/** This estimate as a [HealthChoice] candidate measured at [measuredAtMs]. */
fun HealthEstimate.toCandidate(measuredAtMs: Long) = HealthCandidate(method, healthPct, measuredAtMs, sessionsUsed, spreadPct)

/**
 * Result of [HealthChoice.pick].
 *
 * @property chosen the reading every surface shows (card, widgets, watch, notification), null when no method has a value.
 * @property automatic what the automatic order picks (equal to [chosen] unless an override is in force).
 * @property override the method the user chose, or null for automatic.
 * @property overrideUnavailable the user chose a method that has no reading yet, so [chosen] is [automatic].
 */
data class HealthPick(
    val chosen: HealthCandidate?,
    val automatic: HealthCandidate?,
    val override: HealthMethod?,
    val overrideUnavailable: Boolean,
) {
    /** True when [chosen] is there because the user chose that method. */
    val overridden: Boolean get() = override != null && !overrideUnavailable && chosen != null

    /** Line for the Battery health screen when the chosen method has no value, else null. */
    val fallbackNote: String? get() = if (overrideUnavailable) HealthChoice.FALLBACK_NOTE else null
}

/**
 * Which health figure the app shows, in one pure function so every surface agrees.
 *
 * Automatic order (device data first):
 * 1. the kernel's learned capacity ([HealthMethod.PRIVILEGED_LEARNED_CAPACITY], charge_full / charge_full_design);
 * 2. Android's own health ([HealthMethod.SYSTEM_STATE_OF_HEALTH]) when it is a real capacity figure, not the flat
 *    100 index a Pixel reports (it read 100 while the kernel said 87 %, 2026-11-28);
 * 3. the app's own estimates (charge counter, then current integration; more sessions and lower spread first).
 *
 * Device data older than [DEVICE_FRESH_MS] drops below the own estimates (health moves over months, not years).
 * A flat 100 index is shown only when nothing else exists. An override beats the order when its method has a
 * reading; otherwise the automatic pick is used and [HealthPick.overrideUnavailable] is set.
 */
object HealthChoice {
    /** Device figures older than this no longer outrank the app's own estimates. */
    const val DEVICE_FRESH_MS = 90L * 24 * 60 * 60 * 1000

    /** The Pixel health index reads exactly this while the battery is fine; it is not a capacity ratio. */
    const val FLAT_INDEX_PCT = 100.0

    const val FALLBACK_NOTE = "Chosen method has no reading yet, showing automatic"

    /** "Automatic (device data first)", the row that clears the override. */
    const val AUTOMATIC_LABEL = "Automatic (device data first)"

    /** True when [c] is a real capacity figure; Android's index counts only below the flat 100. */
    fun isRealCapacity(c: HealthCandidate): Boolean =
        c.method != HealthMethod.SYSTEM_STATE_OF_HEALTH || c.healthPct < FLAT_INDEX_PCT

    /** The stored override name back to a method; null (automatic) for blank or unknown text. */
    fun parse(name: String?): HealthMethod? =
        name?.takeIf { it.isNotBlank() }?.let { n -> HealthMethod.entries.firstOrNull { it.name == n } }

    /** Lower tier is preferred. */
    private fun tier(c: HealthCandidate, nowMs: Long): Int {
        val stale = nowMs - c.measuredAtMs > DEVICE_FRESH_MS
        return when (c.method) {
            HealthMethod.PRIVILEGED_LEARNED_CAPACITY -> if (stale) 2 else 0
            HealthMethod.SYSTEM_STATE_OF_HEALTH -> when {
                !isRealCapacity(c) -> 3
                stale -> 2
                else -> 1
            }
            HealthMethod.CHARGE_COUNTER, HealthMethod.CURRENT_INTEGRATION -> 2
        }
    }

    private fun order(nowMs: Long) = compareBy<HealthCandidate> { tier(it, nowMs) }
        .thenByDescending { if (it.method == HealthMethod.CHARGE_COUNTER || it.method == HealthMethod.CURRENT_INTEGRATION) it.sessionsUsed else 0 }
        .thenBy { it.spreadPct }
        .thenByDescending { it.measuredAtMs }

    /** The automatic pick, or null when [candidates] is empty. Several readings of one method: the newest counts. */
    fun automatic(candidates: List<HealthCandidate>, nowMs: Long): HealthCandidate? =
        newestPerMethod(candidates).sortedWith(order(nowMs)).firstOrNull()

    /**
     * The reading to show: [override] when that method has a reading, else the automatic pick.
     * [override] null means automatic.
     */
    fun pick(candidates: List<HealthCandidate>, override: HealthMethod?, nowMs: Long): HealthPick {
        val auto = automatic(candidates, nowMs)
        val wanted = override?.let { m -> newestPerMethod(candidates).firstOrNull { it.method == m } }
        return HealthPick(
            chosen = wanted ?: auto,
            automatic = auto,
            override = override,
            overrideUnavailable = override != null && wanted == null,
        )
    }

    private fun newestPerMethod(candidates: List<HealthCandidate>): List<HealthCandidate> =
        candidates.groupBy { it.method }.values.map { g -> g.maxByOrNull { it.measuredAtMs }!! }
}
