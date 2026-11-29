package com.rehansyed.batterysync.shared

import java.util.Locale

/** How long one full battery lasts at a drain rate: [ratePctPerHour] and the [durationMs] that follows from it. */
data class LastTile(val ratePctPerHour: Double, val durationMs: Long) {
    /** "7 h 1 min". */
    val durationText: String get() = AppsTabLogic.duration(durationMs)

    /** "14.2% per hour". */
    val rateText: String get() = FullBattery.rateText(ratePctPerHour)
}

/**
 * "A full battery lasts" on the Phone page: screen on, screen off and the user's mix, each as hours = 100 / rate.
 * A tile is null while there is too little data for it; [learning] is true for the
 * first [FullBatteryMath.MIN_HISTORY_MS] of history or when no reading says whether the screen was on.
 * The heading is only "A full battery lasts"; the learning note lives on the tiles ([learningLine]).
 */
data class FullBattery(
    val learning: Boolean,
    val screenOn: LastTile?,
    val screenOff: LastTile?,
    val mix: LastTile?,
    val sessions: Int,
) {
    /** The line next to the heading once there is data; null while learning (the tiles say so). */
    val basis: String? get() = if (learning) null else "your last 7 days"

    /** The line under a tile that has no value yet. */
    val learningLine: String get() = LEARNING_LINE

    /** The line under the "Screen on" tile. */
    val screenOnSub: String get() = screenOn?.rateText ?: learningLine

    /** The line under the "Screen off" tile. */
    val screenOffSub: String get() = screenOff?.rateText ?: learningLine

    /** The line under the "Your mix" tile. */
    val mixSub: String get() = if (mix == null) learningLine else if (sessions == 1) "1 session" else "$sessions sessions"

    companion object {
        const val LEARNING_LINE = "Ready after 3 days of use"

        fun rateText(ratePctPerHour: Double): String = "%.1f%% per hour".format(Locale.ENGLISH, ratePctPerHour)
    }
}

object FullBatteryMath {
    /** History shorter than this is still learning. */
    const val MIN_HISTORY_MS = 3 * 24 * 3_600_000L

    /** A state needs at least this much discharge time (and some drain) before its tile is shown. */
    const val MIN_STATE_MS = 10 * 60_000L

    private fun tile(pct: Double, ms: Long): LastTile? {
        if (ms < MIN_STATE_MS || pct <= 0.0) return null
        val rate = pct * 3_600_000.0 / ms
        return LastTile(rate, (100.0 / rate * 3_600_000.0).toLong())
    }

    /**
     * From the [DrainTotals] over the last 7 days. [historyMs] is how long the phone has been recording
     * (capped by the window), [sessions] the charges and discharges in the window. Rate on = screen-on points over
     * screen-on discharge hours; off = the rest; mix = all points over all discharge hours.
     */
    fun of(totals: DrainTotals, historyMs: Long, sessions: Int): FullBattery {
        if (historyMs < MIN_HISTORY_MS || !totals.hasScreenData) return FullBattery(true, null, null, null, sessions)
        return FullBattery(
            learning = false,
            screenOn = tile(totals.screenOnPct, totals.screenOnDischargeMs),
            screenOff = tile(totals.screenOffPct, totals.dischargeMs - totals.screenOnDischargeMs),
            mix = tile(totals.totalPct, totals.dischargeMs),
            sessions = sessions,
        )
    }
}
