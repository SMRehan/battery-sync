package com.rehansyed.batterysync.shared

/** Quiet hours: which alerts stay silent at night. Pure, so it is unit-tested. Times are minutes of the day (0..1439). */
object QuietHours {
    const val DEFAULT_START = 23 * 60
    const val DEFAULT_END = 7 * 60

    /** Alert types that are muted in quiet hours. Low battery, drain, accessory and data-source alerts are not. */
    private val MUTED_TYPES = setOf("alarm", "heat")

    /** Minutes of the day for [hour]:[minute]. The one place hour and minute are combined. */
    fun minutes(hour: Int, minute: Int = 0): Int = (hour * 60 + minute).coerceIn(0, 24 * 60 - 1)

    /** "23:00" for 1380. */
    fun clock(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

    /**
     * Whether [minuteOfDay] is inside the quiet window from [startMin] to [endMin] (minutes of the day).
     * The window wraps past midnight when start is later than end (23:00 to 07:00). Equal times mean no window.
     */
    fun isQuiet(minuteOfDay: Int, startMin: Int, endMin: Int): Boolean {
        if (startMin == endMin) return false
        return if (startMin < endMin) minuteOfDay in startMin until endMin else minuteOfDay >= startMin || minuteOfDay < endMin
    }

    /** Whether an alert of [type] should be held back right now. */
    fun mutes(type: String, minuteOfDay: Int, startMin: Int, endMin: Int, enabled: Boolean = true): Boolean =
        enabled && type in MUTED_TYPES && isQuiet(minuteOfDay, startMin, endMin)

    /** "Quiet 23:00–07:00". */
    fun label(startMin: Int, endMin: Int): String = "Quiet ${clock(startMin)}–${clock(endMin)}"

    /** Subtitle under the charge alarm: the window, or "No quiet hours" when off or empty. */
    fun subtitle(enabled: Boolean, startMin: Int, endMin: Int): String =
        if (enabled && startMin != endMin) label(startMin, endMin) else "No quiet hours"
}

/** Accessory-low alert: once per discharge, re-armed when the level climbs 10 points above the threshold. */
object AccessoryLow {
    const val REARM_POINTS = 10

    /** Whether to fire now. [armed] is true while no alert has fired since the last re-arm. */
    fun shouldFire(level: Int, connected: Boolean, charging: Boolean, threshold: Int, armed: Boolean): Boolean =
        armed && connected && !charging && level <= threshold

    /** The armed state after seeing [level]: re-arms once it is [REARM_POINTS] above [threshold] or the device charges. */
    fun nextArmed(level: Int, charging: Boolean, threshold: Int, armed: Boolean, fired: Boolean): Boolean = when {
        fired -> false
        charging || level >= threshold + REARM_POINTS -> true
        else -> armed
    }
}
