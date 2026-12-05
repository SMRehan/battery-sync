package com.rehansyed.batterysync.shared

/**
 * How often the background pollers try again, so a device or server that is away is not scanned, connected to or fetched from
 * on every 15-minute tick. Each rule is pure: the callers keep the counters.
 */
object PollBackoff {
    private const val MIN = 60_000L

    /**
     * Wait before the next try after [failures] unreachable results in a row: none for the first, then 30 min, 1 h and 2 h.
     * A success resets the count to 0.
     */
    fun waitMs(failures: Int): Long = when {
        failures <= 1 -> 0L
        failures == 2 -> 30 * MIN
        failures == 3 -> 60 * MIN
        else -> 120 * MIN
    }

    /** True while [nowMs] is inside the wait that follows the last attempt at [lastAttemptMs] ([failures] unreachable results in a row). */
    fun inWait(failures: Int, lastAttemptMs: Long, nowMs: Long): Boolean {
        val wait = waitMs(failures)
        // A clock that went backwards must not hold a poller off for good.
        return wait > 0 && nowMs >= lastAttemptMs && nowMs - lastAttemptMs < wait
    }

    /**
     * Gap before the GATT battery read of a connected device that reports no level to the system is tried again after [failures]
     * reads in a row that gave nothing: the usual 15 minutes, then 30 min, 1 h, and 2 h at most. A level read resets the count.
     */
    fun bleReadGapMs(failures: Int): Long = when {
        failures <= 0 -> 15 * MIN
        failures == 1 -> 30 * MIN
        failures == 2 -> 60 * MIN
        else -> 120 * MIN
    }

    /**
     * The Home Assistant poll on the 15-minute tick: always while the screen is on, and with the screen off only once the last good
     * sync is [IDLE_GAP_MS] old (the history read catches up the readings in between, so nothing is lost, only the freshness
     * nobody is looking at). Never synced yet always runs.
     */
    fun haDue(screenOn: Boolean, lastOkMs: Long, nowMs: Long): Boolean =
        screenOn || lastOkMs <= 0 || nowMs < lastOkMs || nowMs - lastOkMs >= HA_IDLE_GAP_MS

    const val HA_IDLE_GAP_MS = 45 * MIN
}
