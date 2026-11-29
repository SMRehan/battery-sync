package com.rehansyed.batterysync.shared

/**
 * Debounces the "plugged in but not charging" reading. Right after plug-in a charger negotiates for a
 * moment: Android reports NOT_CHARGING or the current is briefly at or below zero, and the card must
 * not flash "Holding at N%" for it. [accept] gives the charge state to show: a NOT_CHARGING reading only
 * replaces the previously shown state once it has persisted for [CONFIRM_READINGS] readings (at least
 * [MIN_GAP_MS] apart, so a burst of broadcasts counts once) or for [CONFIRM_MS]; until then the previous
 * state stays (charging stays charging). Every other state passes through at once.
 */
class HoldDebounce {
    private var shown: ChargeState? = null
    private var pendingSinceMs = 0L
    private var lastCountedMs = 0L
    private var pendingReadings = 0

    /** True while a NOT_CHARGING reading is waiting to be confirmed; the caller should look again after [CONFIRM_MS]. */
    var pending: Boolean = false
        private set

    fun accept(raw: ChargeState, nowMs: Long): ChargeState {
        val current = shown
        if (raw != ChargeState.NOT_CHARGING || current == null || current == ChargeState.NOT_CHARGING) {
            pending = false
            pendingReadings = 0
            shown = raw
            return raw
        }
        if (!pending) {
            pending = true
            pendingSinceMs = nowMs
            lastCountedMs = nowMs
            pendingReadings = 1
        } else if (nowMs - lastCountedMs >= MIN_GAP_MS) {
            lastCountedMs = nowMs
            pendingReadings++
        }
        if (pendingReadings >= CONFIRM_READINGS || nowMs - pendingSinceMs >= CONFIRM_MS) {
            pending = false
            pendingReadings = 0
            shown = ChargeState.NOT_CHARGING
            return ChargeState.NOT_CHARGING
        }
        return current
    }

    companion object {
        const val CONFIRM_READINGS = 2
        const val CONFIRM_MS = 60_000L

        /** Readings closer together than this are one reading (broadcast bursts). */
        const val MIN_GAP_MS = 10_000L
    }
}
