package com.rehansyed.batterysync.shared

import kotlin.math.abs

/** How a session's capacity was measured. Users can compare methods side by side. */
enum class HealthMethod {
    /** Δ of BatteryManager.CHARGE_COUNTER (coulomb counter) over the session. */
    CHARGE_COUNTER,

    /** Σ current × Δt from CURRENT_NOW samples (AccuBattery's approach). */
    CURRENT_INTEGRATION,

    /** BatteryManager state-of-health property, needs the BATTERY_STATS grant. */
    SYSTEM_STATE_OF_HEALTH,

    /** Learned capacity from batterystats / charge_full via a privileged source. */
    PRIVILEGED_LEARNED_CAPACITY,
}

/**
 * One finished charging session as seen by a single measurement method.
 *
 * @property startLevel battery % at plug-in.
 * @property endLevel battery % at unplug (or when the session was closed).
 * @property chargedMah charge that went into the battery during the session.
 * @property deepSleepFraction share of the session the device spent in deep sleep (0..1);
 *   only matters for [HealthMethod.CURRENT_INTEGRATION], which misses charge while asleep.
 */
data class ChargeSessionMeasurement(
    val method: HealthMethod,
    val startLevel: Int,
    val endLevel: Int,
    val chargedMah: Double,
    val deepSleepFraction: Double = 0.0,
    val endedAtMs: Long,
)

/** Result of combining sessions for one method. */
data class HealthEstimate(
    val method: HealthMethod,
    val capacityMah: Double,
    val healthPct: Double,
    val sessionsUsed: Int,
    val spreadPct: Double,
)

/**
 * Estimates battery capacity from charging sessions.
 *
 * Rules follow AccuBattery's published behaviour (see research/accubattery.md §3): a session
 * counts only if it gained at least [minGainPct] percentage points, spent at most
 * [maxDeepSleepFraction] in deep sleep, and its implied capacity is within
 * [minPlausibleRatio]..[maxPlausibleRatio] of the design capacity. The estimate is the mean of
 * the last [sessionsToAverage] valid sessions.
 */
class HealthEstimator(
    private val minGainPct: Int = 60,
    private val maxDeepSleepFraction: Double = 0.10,
    private val minPlausibleRatio: Double = 0.60,
    private val maxPlausibleRatio: Double = 1.25,
    private val sessionsToAverage: Int = 5,
) {
    /** Capacity implied by one session, or null if the session does not qualify. */
    fun sessionCapacity(session: ChargeSessionMeasurement, designCapacityMah: Double): Double? {
        val gained = session.endLevel - session.startLevel
        if (gained < minGainPct) return null
        if (session.chargedMah <= 0.0) return null
        if (session.method == HealthMethod.CURRENT_INTEGRATION &&
            session.deepSleepFraction > maxDeepSleepFraction
        ) return null
        val capacity = session.chargedMah / (gained / 100.0)
        val ratio = capacity / designCapacityMah
        if (ratio < minPlausibleRatio || ratio > maxPlausibleRatio) return null
        return capacity
    }

    /**
     * Combines the most recent qualifying sessions of one method.
     *
     * @return null when no session qualifies yet.
     */
    fun estimate(
        method: HealthMethod,
        sessions: List<ChargeSessionMeasurement>,
        designCapacityMah: Double,
    ): HealthEstimate? {
        val capacities = sessions
            .filter { it.method == method }
            .sortedByDescending { it.endedAtMs }
            .mapNotNull { sessionCapacity(it, designCapacityMah) }
            .take(sessionsToAverage)
        if (capacities.isEmpty()) return null
        val mean = capacities.average()
        val spread = if (capacities.size < 2) 0.0 else capacities.maxOf { abs(it - mean) } / mean * 100
        return HealthEstimate(
            method = method,
            capacityMah = mean,
            healthPct = (mean / designCapacityMah * 100).coerceIn(0.0, 150.0),
            sessionsUsed = capacities.size,
            spreadPct = spread,
        )
    }

    /**
     * Picks the estimate to show by default, using the automatic order of [HealthChoice]: kernel
     * learned capacity, then Android's health when it is a real capacity figure (not the flat 100
     * index), then the measured method with the most sessions (ties: lower spread).
     */
    fun pickDefault(estimates: List<HealthEstimate>): HealthEstimate? {
        val chosen = HealthChoice.automatic(estimates.map { it.toCandidate(0L) }, 0L) ?: return null
        return estimates.first { it.method == chosen.method }
    }
}
