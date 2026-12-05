package com.rehansyed.batterysync.shared

import kotlin.math.abs

/**
 * Display rules every surface shares (app, widgets, notification, tile, complications),
 * from DESIGN.md and design/HANDOVER.md §4.
 */
object DisplayRules {
    /** A reading older than this shows its age. */
    const val SHOW_AGE_AFTER_MS = 2 * 60_000L

    /** A reading older than this (or from a disconnected device) uses the stale colour family. */
    const val STALE_AFTER_MS = 30 * 60_000L

    /** Earbuds merge into one row when left and right differ by at most this many points. */
    const val BUDS_MERGE_MAX_GAP = 24

    /** Default low threshold when the system's config_lowBatteryWarningLevel is unavailable. */
    const val DEFAULT_LOW_LEVEL = 15

    /**
     * Which colour family a reading uses: its [ConnectionLevel] ([SELF] blue, [DIRECT] purple, [RELAYED] teal), or [LOW] (critical,
     * red, at any level) or [STALE] (not connected, grey).
     */
    enum class Family {
        SELF, DIRECT, RELAYED, LOW, STALE;

        companion object {
            fun of(level: ConnectionLevel): Family = when (level) {
                ConnectionLevel.SELF -> SELF
                ConnectionLevel.DIRECT -> DIRECT
                ConnectionLevel.RELAYED -> RELAYED
            }
        }
    }

    /**
     * When the newest reading of [state] arrived, from any source. The phone has only its own
     * [BatteryState.timestampMs]; other devices also count [BatteryState.readingAtMs] (Fast Pair
     * broadcasts and collector payloads, which need no audio link).
     */
    fun readingMs(state: BatteryState): Long = maxOf(ownReadingMs(state), state.haCheckedAtMs ?: 0L)

    /** [readingMs] without the time Home Assistant was last read: when the device's own sources last reported. */
    fun ownReadingMs(state: BatteryState): Long =
        if (state.kind == DeviceKind.PHONE) state.timestampMs else maxOf(state.timestampMs, state.readingAtMs ?: 0L)

    fun ageMs(state: BatteryState, nowMs: Long): Long = (nowMs - readingMs(state)).coerceAtLeast(0)

    /** The link is down but a reading newer than the last link reading arrived (a bud in its case, in range). */
    fun linkless(state: BatteryState): Boolean =
        state.kind != DeviceKind.PHONE && !state.connected &&
            state.readingAtMs != null && state.readingAtMs >= state.timestampMs

    /** The link is down and nothing has been read since it dropped: only the last link reading is left. */
    private fun linkDown(state: BatteryState): Boolean = !state.connected && !linkless(state)

    /** Stale means the newest reading is old; a down link counts only when no reading arrived since it dropped. */
    fun isStale(state: BatteryState, nowMs: Long): Boolean =
        linkDown(state) || ageMs(state, nowMs) > STALE_AFTER_MS

    fun showsAge(state: BatteryState, nowMs: Long): Boolean =
        linkDown(state) || ageMs(state, nowMs) > SHOW_AGE_AFTER_MS

    /** Never draw charging unless the reading is live (and, for the device as a whole, linked). */
    fun displayCharging(state: BatteryState, nowMs: Long): Boolean =
        state.isCharging && state.connected && !isStale(state, nowMs)

    /** On power and holding ([ChargeState.NOT_CHARGING]): drawn as plugged in on a live, linked reading only; a stale one stays grey. */
    fun displayPlugged(state: BatteryState, nowMs: Long): Boolean =
        state.chargeState == ChargeState.NOT_CHARGING && state.connected && !isStale(state, nowMs)

    fun family(state: BatteryState, nowMs: Long, lowLevel: Int = DEFAULT_LOW_LEVEL, viewer: Viewer = Viewer.PHONE): Family = when {
        isStale(state, nowMs) -> Family.STALE
        // Critical is red at any connection level, also while plugged in and holding: the plug icon shows with the red.
        state.level <= lowLevel && !state.isCharging -> Family.LOW
        else -> Family.of(ConnectionLevel.of(state, viewer))
    }

    /**
     * Sort order everywhere: the phone first, then connected before not connected,
     * then lowest level first. Ties keep name order so lists don't jump around.
     */
    fun order(states: List<BatteryState>, nowMs: Long): List<BatteryState> =
        states.sortedWith(
            compareBy<BatteryState> { if (it.kind == DeviceKind.PHONE && it.deviceId == "phone") 0 else 1 }
                .thenBy { if (isStale(it, nowMs)) 1 else 0 }
                .thenBy { it.level }
                .thenBy { it.name },
        )

    /** Whether earbuds' left and right show as one row (with the lower level). */
    fun mergeBuds(left: Int, right: Int, leftCharging: Boolean, rightCharging: Boolean): Boolean =
        abs(left - right) <= BUDS_MERGE_MAX_GAP && leftCharging == rightCharging

    /** Compact age text: "now", "4m", "2h", "3d". */
    fun shortAge(ageMs: Long): String {
        val minutes = ageMs / 60_000
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "${minutes}m"
            minutes < 48 * 60 -> "${minutes / 60}h"
            else -> "${minutes / (24 * 60)}d"
        }
    }
}
