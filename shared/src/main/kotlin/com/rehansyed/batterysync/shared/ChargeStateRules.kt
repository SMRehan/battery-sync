package com.rehansyed.batterysync.shared

/**
 * Turns Android's reported charge state into the one the app shows, from the battery current.
 *
 * A plugged-in battery that is still giving current is not charging (an adaptive-charging hold, a dock that flaps), so a
 * "charging" report with a clearly negative current is demoted to [ChargeState.NOT_CHARGING]. Right after a plug-in that
 * rule must not apply: a charger takes a minute or two to bring the current positive (negotiation, ramp-up), and Android
 * already says "charging" at once. Demoting it then made the complication, notification and card show nothing for 1 to 2
 * minutes after plugging in, while unplugging showed at once. Within [PLUG_GRACE_MS] of the plug-in Android's word stands.
 */
object ChargeStateRules {
    /** A negative current this large (µA, towards the battery being drained) means "not charging". */
    const val DISCHARGING_CURRENT_UA = -30_000L

    /** After a plug-in, Android's "charging" is trusted for this long whatever the current says. */
    const val PLUG_GRACE_MS = 3 * 60_000L

    /**
     * @param reported the state Android reports (already mapped to [ChargeState])
     * @param pluggedForMs how long the phone has been on power; null when it is not plugged in or the time is unknown
     */
    fun shown(reported: ChargeState, plugged: Boolean, currentUa: Long?, pluggedForMs: Long?): ChargeState {
        if (reported != ChargeState.CHARGING || !plugged || currentUa == null || currentUa >= DISCHARGING_CURRENT_UA) return reported
        val justPlugged = pluggedForMs != null && pluggedForMs < PLUG_GRACE_MS
        return if (justPlugged) reported else ChargeState.NOT_CHARGING
    }
}
