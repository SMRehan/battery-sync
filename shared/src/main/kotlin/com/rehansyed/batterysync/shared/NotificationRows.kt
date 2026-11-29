package com.rehansyed.batterysync.shared

/** One mini pill in the ongoing notification (expanded) or one chip (collapsed). */
data class NotifRow(
    val deviceId: String,
    val name: String,
    val kind: DeviceKind,
    val level: Int,
    /** Short secondary text: "Charging", "L 64% · case 41%", "17m ago", or empty. */
    val line: String,
    val charging: Boolean,
    val stale: Boolean,
    val family: DisplayRules.Family,
    /** A charged device still on its charger (live reading). */
    val full: Boolean = false,
    /** [line] lists the parts of earbuds ("L 64% · case 41%") and is the status as it stands. */
    val parts: Boolean = false,
)

/** Rows for the ongoing notification, from the design in HANDOVER §6. */
object NotificationRows {
    /** A device that left shows for this long after it was last seen. */
    const val RECENT_MS = 6 * 3_600_000L

    /**
     * Every connected device plus any that left in the last [RECENT_MS], ordered by
     * [DisplayRules.order]. Earbuds merge into one row by the buds rule, otherwise Left and Right
     * rows; the case always shows here.
     */
    fun build(others: List<BatteryState>, nowMs: Long): List<NotifRow> {
        val shown = others.filter { it.kind != DeviceKind.PHONE || it.deviceId != "phone" }
            .filter { it.connected || DisplayRules.ageMs(it, nowMs) <= RECENT_MS }
        return DisplayRules.order(shown, nowMs).flatMap { rowsFor(it, nowMs) }
    }

    private fun rowsFor(s: BatteryState, now: Long): List<NotifRow> {
        val stale = DisplayRules.isStale(s, now)
        val charging = DisplayRules.displayCharging(s, now)
        val family = DisplayRules.family(s, now)
        val age = DeviceStatusText.compact(s, now)
            ?: if (DisplayRules.showsAge(s, now)) "${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago" else null
        val status = age ?: if (charging) "Charging" else ""
        val l = s.leftLevel?.takeIf { it in 0..100 }
        val r = s.rightLevel?.takeIf { it in 0..100 }
        val c = s.caseLevel?.takeIf { it in 0..100 }
        val full = charging && s.chargeState == ChargeState.FULL
        fun row(name: String, level: Int, line: String, parts: Boolean = false) =
            NotifRow(s.deviceId, name, s.kind, level, line, charging, stale, DisplayRules.family(s.copy(level = level), now), full, parts)
        if (s.kind != DeviceKind.EARBUDS || l == null || r == null) {
            // One or no bud level known: say what is known ("L 100% · case 95%", "R charging") in place of the generic status.
            val parts = if (s.kind == DeviceKind.EARBUDS && age == null) BudsText.status(s) else null
            return listOf(NotifRow(s.deviceId, s.name, s.kind, s.level, age ?: parts ?: status, charging, stale, family, full, parts != null))
        }
        if (DisplayRules.mergeBuds(l, r, s.isCharging, s.isCharging)) {
            val parts = if (age == null) BudsText.status(s) else null
            return listOf(row(s.name, minOf(l, r), age ?: parts.orEmpty(), parts != null))
        }
        return buildList {
            add(row("${s.name} left", l, age ?: status))
            add(row("${s.name} right", r, age ?: status))
            c?.let { add(row("${s.name} case", it, age ?: "")) }
        }
    }
}
