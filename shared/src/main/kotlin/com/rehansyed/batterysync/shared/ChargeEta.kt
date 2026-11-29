package com.rehansyed.batterysync.shared

import kotlin.math.ceil
import kotlin.math.roundToInt

/** What the current charging session has done so far: [startLevel] to [level] over [hours]. */
data class SessionRate(val startLevel: Int, val level: Int, val hours: Double)

/**
 * How much slower this phone charges above 80 % than from 20 to 80 % (the constant-voltage taper),
 * learned from its own past charges. Until [MIN_CHARGES] charges have been seen the fixed
 * [DEFAULT_FACTOR] applies (a third, as in [Predictor.minutesUntilCharged]).
 */
object ChargeTaper {
    /** Rate above 80 % as a share of the rate below it, before anything is learned. */
    const val DEFAULT_FACTOR = 1.0 / 3.0

    /** Charges needed before the learned factor replaces the default, and before "~" goes away. */
    const val MIN_CHARGES = 3

    const val TAPER_FROM = 80
    const val BASE_FROM = 20
    const val FULL_LEVEL = 95

    /** The newest this many charges decide the factor. */
    private const val MAX_CHARGES = 10

    /** A gap between readings longer than this ends a run (phone off, service dead). */
    private const val MAX_GAP_MS = 30 * 60_000L

    private const val MIN_FACTOR = 0.1

    /** The median [factor] over [charges] charges that reached [FULL_LEVEL]. */
    data class Learned(val factor: Double, val charges: Int)

    /** The factor to use: the learned one once [MIN_CHARGES] charges back it, else [DEFAULT_FACTOR]. */
    fun factor(learned: Learned?): Double =
        learned?.takeIf { it.charges >= MIN_CHARGES }?.factor ?: DEFAULT_FACTOR

    /**
     * The median slowdown above 80 % from stored phone readings ([samples] oldest first): for each
     * charging run that starts at 60 % or lower and reaches 95 %, the rate from 80 % to its top divided
     * by the rate from 20 % (or its start) to 80 %. Null when no run qualifies.
     */
    fun learn(samples: List<HistorySample>): Learned? {
        val factors = runs(samples).mapNotNull { runFactor(it) }.takeLast(MAX_CHARGES)
        if (factors.isEmpty()) return null
        val sorted = factors.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
        return Learned(median, factors.size)
    }

    private fun runs(samples: List<HistorySample>): List<List<HistorySample>> {
        val out = mutableListOf<List<HistorySample>>()
        var cur = mutableListOf<HistorySample>()
        for (s in samples) {
            if (!s.charging || (cur.isNotEmpty() && s.timestampMs - cur.last().timestampMs > MAX_GAP_MS)) {
                if (cur.isNotEmpty()) out += cur
                cur = mutableListOf()
            }
            if (s.charging) cur += s
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    private fun runFactor(run: List<HistorySample>): Double? {
        val a = run.firstOrNull { it.level >= BASE_FROM }?.takeIf { it.level <= 60 } ?: return null
        val at80 = run.firstOrNull { it.level >= TAPER_FROM } ?: return null
        val top = run.maxOf { it.level }
        if (top < FULL_LEVEL) return null
        val end = run.first { it.level == top }
        val lowH = (at80.timestampMs - a.timestampMs) / 3_600_000.0
        val highH = (end.timestampMs - at80.timestampMs) / 3_600_000.0
        if (lowH <= 0 || highH <= 0 || at80.level - a.level < 15 || end.level - at80.level < 10) return null
        val low = (at80.level - a.level) / lowH
        val high = (end.level - at80.level) / highH
        return (high / low).coerceIn(MIN_FACTOR, 1.0)
    }
}

/**
 * Time until the phone is full (HANDOVER §6): Android's own estimate when it has one, else the
 * session's charge rate with the [ChargeTaper] slowdown above 80 %. One text rule everywhere:
 * "Full ~17:35" from an hour away, "Full in ~40 min" under an hour, "~" while fewer than
 * [ChargeTaper.MIN_CHARGES] full charges have been seen.
 */
object ChargeEta {
    /** An estimate longer than this is not believed (a hold the system did not report). */
    private const val MAX_MINUTES = 24 * 60

    /** Minutes to 100 % from [rate], with the rate above 80 % reduced to [factor] of the rate below. Null with no usable rate or at 100 %. */
    fun minutesToFull(level: Int, rate: SessionRate?, factor: Double = ChargeTaper.DEFAULT_FACTOR): Int? {
        if (rate == null || level >= 100 || level <= rate.startLevel || rate.hours <= 0) return null
        val f = factor.coerceIn(0.1, 1.0)
        val below = (minOf(level, ChargeTaper.TAPER_FROM) - rate.startLevel).coerceAtLeast(0)
        val above = (level - maxOf(rate.startLevel, ChargeTaper.TAPER_FROM)).coerceAtLeast(0)
        // The session's progress expressed as % at the pre-taper rate gives the pre-taper rate itself.
        val base = (below + above / f) / rate.hours
        val left = (ChargeTaper.TAPER_FROM - level).coerceAtLeast(0) + (100 - maxOf(level, ChargeTaper.TAPER_FROM)) / f
        return (left / base * 60).roundToInt().coerceAtLeast(1)
    }

    /**
     * When the phone will be full, or null while holding (not charging), at 100 %, or before any
     * estimate exists. [systemRemainingMs] is BatteryManager.computeChargeTimeRemaining (null if unknown).
     */
    fun fullAtMs(
        chargeState: ChargeState,
        level: Int,
        nowMs: Long,
        systemRemainingMs: Long?,
        rate: SessionRate?,
        factor: Double,
    ): Long? {
        if (chargeState != ChargeState.CHARGING || level >= 100) return null
        val system = systemRemainingMs?.takeIf { it > 0 }?.let { (it / 60_000.0).roundToInt().coerceAtLeast(1) }
            ?.takeIf { it <= MAX_MINUTES }
        val minutes = system ?: minutesToFull(level, rate, factor) ?: return null
        return nowMs + minutes * 60_000L
    }

    /** "~" stays until the model has seen [ChargeTaper.MIN_CHARGES] charges to full. */
    fun approximate(fullCharges: Int): Boolean = fullCharges < ChargeTaper.MIN_CHARGES

    /** Whole minutes from [nowMs] to [fullAtMs], at least 1. */
    fun minutesLeft(fullAtMs: Long, nowMs: Long): Int = ceil((fullAtMs - nowMs) / 60_000.0).toInt().coerceAtLeast(1)

    /**
     * "Full ~17:35" (an hour or more away) or "Full in ~40 min"; [capital] false gives "full ~17:35"
     * for the middle of a line. The "~" is left out when [approx] is false.
     */
    fun fullText(fullAtMs: Long, nowMs: Long, approx: Boolean, clock: (Long) -> String, capital: Boolean = true): String {
        val tilde = if (approx) "~" else ""
        val word = if (capital) "Full" else "full"
        val minutes = minutesLeft(fullAtMs, nowMs)
        return if (minutes >= 60) "$word $tilde${clock(fullAtMs)}" else "$word in $tilde$minutes min"
    }

    /** The status-bar chip for the full time: the clock from an hour away, "40 min" under it. */
    fun chipText(fullAtMs: Long, nowMs: Long, clock: (Long) -> String): String {
        val minutes = minutesLeft(fullAtMs, nowMs)
        return if (minutes >= 60) clock(fullAtMs) else "$minutes min"
    }
}
