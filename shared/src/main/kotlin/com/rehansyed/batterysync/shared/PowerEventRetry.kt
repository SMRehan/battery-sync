package com.rehansyed.batterysync.shared

/**
 * The watch learns about a plug-in or unplug from a power broadcast, but the sticky battery state it reads to
 * build the report can lag the broadcast by a moment. The report is sent at once, and again until the state read
 * agrees with the event, a few times at most, so the phone never gets a stale "not charging" after a plug-in.
 */
object PowerEventRetry {
    const val MAX_ATTEMPTS = 4
    const val DELAY_MS = 750L

    /** What the event says: charging after a connect, not charging after a disconnect, null for any other action. */
    fun expectedCharging(action: String?): Boolean? = when (action) {
        "android.intent.action.ACTION_POWER_CONNECTED" -> true
        "android.intent.action.ACTION_POWER_DISCONNECTED" -> false
        else -> null
    }

    /** True while another read is worth making: the state still disagrees with the event and attempts remain. */
    fun shouldRetry(expectedCharging: Boolean, actualCharging: Boolean?, attemptsDone: Int): Boolean =
        attemptsDone < MAX_ATTEMPTS && actualCharging != expectedCharging
}
