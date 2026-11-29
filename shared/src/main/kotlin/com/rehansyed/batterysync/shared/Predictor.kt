package com.rehansyed.batterysync.shared

import kotlin.math.max

/**
 * A battery level observation used for rate estimation.
 *
 * @property timestampMs wall-clock time.
 * @property level battery % (0..100).
 * @property charging whether the device was charging at that moment.
 * @property hourOfWeek 0..167 (Monday 00:00 = 0), local time; used for the usage profile.
 */
data class LevelPoint(
    val timestampMs: Long,
    val level: Int,
    val charging: Boolean,
    val hourOfWeek: Int,
)

/** A prediction with the inputs it was based on, so the UI can explain it. */
data class Prediction(
    val minutes: Int,
    val ratePctPerHour: Double,
    val basis: Basis,
) {
    enum class Basis { RECENT_ONLY, PROFILE_ONLY, BLENDED }
}

/**
 * Predicts when a battery reaches a level, from its own history.
 *
 * Method: a drain profile per hour of the week (median %/h seen in that hour over past weeks),
 * blended with the drain rate of the current session. The recent rate wins when there is plenty
 * of it; the profile fills in when the session is young or behaviour changes later in the day.
 */
class Predictor(
    private val recentWindowMs: Long = 90 * 60_000L,
    private val minRecentSpanMs: Long = 20 * 60_000L,
) {
    /** Median discharge rate (%/h, positive number) per hour of week from [history]. */
    fun dischargeProfile(history: List<LevelPoint>): Map<Int, Double> {
        val ratesByHour = HashMap<Int, MutableList<Double>>()
        history.sortedBy { it.timestampMs }.zipWithNext().forEach { (a, b) ->
            if (a.charging || b.charging) return@forEach
            val dtH = (b.timestampMs - a.timestampMs) / 3_600_000.0
            if (dtH <= 0 || dtH > 3) return@forEach
            val drop = a.level - b.level
            if (drop < 0) return@forEach
            ratesByHour.getOrPut(a.hourOfWeek) { mutableListOf() }.add(drop / dtH)
        }
        return ratesByHour.mapValues { (_, v) -> v.sorted()[v.size / 2] }
    }

    /** Discharge rate (%/h) of the current, uninterrupted discharge in [recent], or null. */
    fun recentDischargeRate(recent: List<LevelPoint>, nowMs: Long): Double? {
        val window = recent.filter { it.timestampMs >= nowMs - recentWindowMs }.sortedBy { it.timestampMs }
        val sinceUnplug = window.takeLastWhile { !it.charging }
        if (sinceUnplug.size < 2) return null
        val first = sinceUnplug.first()
        val last = sinceUnplug.last()
        val span = last.timestampMs - first.timestampMs
        if (span < minRecentSpanMs) return null
        val drop = first.level - last.level
        return max(0.0, drop / (span / 3_600_000.0))
    }

    /**
     * Minutes until the battery falls from [currentLevel] to [targetLevel].
     *
     * Walks forward hour by hour so each future hour uses its own profile rate, blended with the
     * recent rate (weight decays the further ahead we look).
     *
     * @return null when there is no usable rate yet, or the target is not below the level.
     */
    fun minutesUntilLevel(
        currentLevel: Int,
        targetLevel: Int,
        nowMs: Long,
        nowHourOfWeek: Int,
        recentRate: Double?,
        profile: Map<Int, Double>,
        maxHours: Int = 72,
    ): Prediction? {
        if (targetLevel >= currentLevel) return null
        val profileFallback = profile.values.takeIf { it.isNotEmpty() }?.average()
        if (recentRate == null && profileFallback == null) return null
        var remaining = (currentLevel - targetLevel).toDouble()
        var minutes = 0.0
        var usedRate = 0.0
        for (h in 0 until maxHours) {
            val hour = (nowHourOfWeek + h) % 168
            val profileRate = profile[hour] ?: profileFallback
            val recentWeight = if (recentRate == null) 0.0 else 0.8 / (1 + h * 0.5)
            val rate = when {
                profileRate == null -> recentRate!!
                recentRate == null -> profileRate
                else -> recentWeight * recentRate + (1 - recentWeight) * profileRate
            }.coerceAtLeast(0.2)
            if (h == 0) usedRate = rate
            if (remaining <= rate) {
                minutes += remaining / rate * 60
                remaining = 0.0
                break
            }
            remaining -= rate
            minutes += 60
        }
        if (remaining > 0) return null
        val basis = when {
            recentRate != null && profile.isNotEmpty() -> Prediction.Basis.BLENDED
            recentRate != null -> Prediction.Basis.RECENT_ONLY
            else -> Prediction.Basis.PROFILE_ONLY
        }
        return Prediction(minutes.toInt(), usedRate, basis)
    }

    /**
     * Battery level after [minutes] of discharge from [currentLevel], using the same blend of
     * recent rate and hour-of-week profile as [minutesUntilLevel].
     *
     * @return null when there is no usable rate yet.
     */
    fun levelAfter(
        currentLevel: Int,
        minutes: Int,
        nowHourOfWeek: Int,
        recentRate: Double?,
        profile: Map<Int, Double>,
    ): Int? {
        val profileFallback = profile.values.takeIf { it.isNotEmpty() }?.average()
        if (recentRate == null && profileFallback == null) return null
        var level = currentLevel.toDouble()
        var left = minutes.toDouble()
        var h = 0
        while (left > 0 && level > 0) {
            val profileRate = profile[(nowHourOfWeek + h) % 168] ?: profileFallback
            val recentWeight = if (recentRate == null) 0.0 else 0.8 / (1 + h * 0.5)
            val rate = when {
                profileRate == null -> recentRate!!
                recentRate == null -> profileRate
                else -> recentWeight * recentRate + (1 - recentWeight) * profileRate
            }.coerceAtLeast(0.2)
            val step = minOf(60.0, left)
            level -= rate * step / 60
            left -= step
            h++
        }
        return level.coerceAtLeast(0.0).toInt()
    }

    /**
     * Minutes until a charging battery reaches [targetLevel], from the recent charge rate.
     * Above 80 % the rate is tapered linearly to a third, matching the constant-voltage phase.
     */
    fun minutesUntilCharged(currentLevel: Int, targetLevel: Int, chargeRatePctPerHour: Double): Int? {
        if (targetLevel <= currentLevel || chargeRatePctPerHour <= 0) return null
        var minutes = 0.0
        for (p in currentLevel until targetLevel) {
            val taper = if (p < 80) 1.0 else 1.0 - (p - 80) / 20.0 * (2.0 / 3.0)
            minutes += 60.0 / (chargeRatePctPerHour * taper)
        }
        return minutes.toInt()
    }
}
