package com.rehansyed.batterysync.shared

import kotlin.math.roundToInt

/**
 * Text and freshness rules for the phone's battery health. Health changes over months, so when the
 * live source (the Automate payload) goes stale the app keeps showing the last known value with its
 * source and age instead of hiding it.
 */
object HealthText {
    /** The privileged payload counts as live for 3 x 2 x interval (same window as the Automate banner). */
    private const val LIVE_INTERVALS = 6L

    /** Short source name for a health method. */
    fun sourceLabel(method: HealthMethod): String = when (method) {
        HealthMethod.PRIVILEGED_LEARNED_CAPACITY -> "Automate"
        HealthMethod.CHARGE_COUNTER -> "Charge counter"
        HealthMethod.CURRENT_INTEGRATION -> "Current integration"
        HealthMethod.SYSTEM_STATE_OF_HEALTH -> "Android health index"
    }

    /** Full method name for the Battery health screen, legend and picker. */
    fun methodLabel(method: HealthMethod): String = when (method) {
        HealthMethod.CHARGE_COUNTER -> "Charge counter"
        HealthMethod.CURRENT_INTEGRATION -> "Current integration"
        HealthMethod.SYSTEM_STATE_OF_HEALTH -> "Android health index (Google)"
        HealthMethod.PRIVILEGED_LEARNED_CAPACITY -> "Kernel capacity (privileged)"
    }

    /** True when the privileged payload received at [payloadMs] may still feed the health estimate. */
    fun privilegedFresh(payloadMs: Long, lastValidMs: Long, lastMismatchMs: Long, intervalS: Int, nowMs: Long): Boolean =
        payloadMs > 0 && lastMismatchMs <= lastValidMs && nowMs - payloadMs <= LIVE_INTERVALS * intervalS * 1000L

    /**
     * Until when a value of [method] measured at [payloadMs] counts as live: device data (the payload, or Android's
     * own health read through the grant) goes stale with its source; own estimates are always live.
     */
    fun liveUntilMs(method: HealthMethod, payloadMs: Long, intervalS: Int): Long =
        if (method == HealthMethod.PRIVILEGED_LEARNED_CAPACITY || method == HealthMethod.SYSTEM_STATE_OF_HEALTH)
            payloadMs + LIVE_INTERVALS * intervalS * 1000L
        else Long.MAX_VALUE

    /** "Automate, 1h ago"; "Automate, just now" under a minute. */
    fun sourceAge(method: String, ageMs: Long): String =
        if (ageMs < 60_000) "$method, just now" else "$method, ${DisplayRules.shortAge(ageMs)} ago"

    /** "Health 87%" while the source is live, "Health 87% · Automate, 1h ago" when it is stale or absent. */
    fun line(healthPct: Float, method: String, ageMs: Long, live: Boolean): String {
        val base = "Health ${healthPct.roundToInt()}%"
        return if (live) base else "$base · ${sourceAge(method, ageMs)}"
    }
}

/** Decisions for a phone that is plugged in but not charging (adaptive charging or a full battery is holding it). */
object ChargeHold {
    /** True when the reading says plugged in and not charging; no charging prediction applies then. */
    fun holding(chargeState: ChargeState): Boolean = chargeState == ChargeState.NOT_CHARGING

    /** Whether a time-to-full or charging prediction may be shown for this charge state. */
    fun showsChargingPrediction(chargeState: ChargeState): Boolean = !holding(chargeState)

    /** Status line for a phone that is holding: "Holding at 86%". */
    fun statusLine(level: Int): String = "Holding at $level%"
}
