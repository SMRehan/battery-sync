package com.rehansyed.batterysync.shared

/** One mini pill in the ongoing notification (expanded) or one chip (collapsed). */
data class NotifRow(
    val deviceId: String,
    val name: String,
    val kind: DeviceKind,
    val level: Int,
    /** Short secondary text: "Charging", "Full · on charger", "L 64% · case 41%", "17m ago", or empty. */
    val line: String,
    val charging: Boolean,
    val stale: Boolean,
    val family: DisplayRules.Family,
    /** A charged device still on its charger (live reading). */
    val full: Boolean = false,
    /** [line] lists the parts of earbuds ("L 64% · case 41%") and is the status as it stands. */
    val parts: Boolean = false,
    /** The bar is the charging stripes; null follows the device ([charging], below 100 %). Earbuds parts set it from their own flag ([BudsPartFill]). */
    val stripes: Boolean? = null,
    /** Plugged in and holding below 100 % ([ChargeDisplay.Kind.PLUGGED]): [full] and [charging] are set (the plug glyph), the words are "Plugged in". */
    val plugged: Boolean = false,
) {
    /** Whether the row's bar draws the charging stripes. */
    val showsStripes: Boolean get() = stripes ?: (ChargingFill.shows(charging, level) && !full)
}

/** Rows for the ongoing notification, from the design in HANDOVER §6. */
object NotificationRows {
    /** A device that left shows for this long after it was last seen. */
    const val RECENT_MS = 6 * 3_600_000L

    /**
     * Every connected device plus any that left in the last [RECENT_MS], ordered by
     * [DisplayRules.order]. Earbuds merge into one row by the buds rule, otherwise Left and Right
     * rows; the case always shows here. Home Assistant devices are not with the user (a doorbell, a sensor) and
     * would always count as connected, so they are left out; their low alerts still come as heads-up notices.
     */
    fun build(others: List<BatteryState>, nowMs: Long): List<NotifRow> =
        DisplayRules.order(listed(others, nowMs), nowMs).flatMap { rowsFor(it, nowMs) }

    /** The devices the notification lists (unordered): [build]'s filter, shared with the device cells. */
    fun listed(others: List<BatteryState>, nowMs: Long): List<BatteryState> =
        others.filter { it.kind != DeviceKind.PHONE || it.deviceId != "phone" }
            .filter { !HomeAssistant.isHaDevice(it.deviceId) }
            .filter { it.connected || DisplayRules.ageMs(it, nowMs) <= RECENT_MS }

    /**
     * One row for the whole device, earbuds always merged into one (the level is the lower bud, the line
     * lists the other parts): what a device cell shows, where [build] may split far-apart buds into rows.
     */
    fun deviceRow(s: BatteryState, nowMs: Long): NotifRow = rowsFor(s, nowMs, alwaysMergeBuds = true).single()

    private fun rowsFor(s: BatteryState, now: Long, alwaysMergeBuds: Boolean = false): List<NotifRow> {
        val stale = DisplayRules.isStale(s, now)
        val charging = DisplayRules.displayCharging(s, now)
        val family = DisplayRules.family(s, now)
        val age = DeviceStatusText.compact(s, now)
            ?: if (DisplayRules.showsAge(s, now)) "${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago" else null
        val kind = ChargeDisplay.of(s, now)
        val status = age ?: ChargeDisplay.text(kind).orEmpty()
        val l = s.leftLevel?.takeIf { it in 0..100 }
        val r = s.rightLevel?.takeIf { it in 0..100 }
        val c = s.caseLevel?.takeIf { it in 0..100 }
        val full = ChargeDisplay.plug(kind)
        val plugged = kind == ChargeDisplay.Kind.PLUGGED
        // [stripes] null = the device rule; for earbuds parts the part's own flag decides (device charging only when it has no flag).
        fun row(name: String, level: Int, line: String, parts: Boolean = false, stripes: PartFill? = null) =
            NotifRow(
                s.deviceId, name, s.kind, level, line, charging || plugged, stale, DisplayRules.family(s.copy(level = level), now), full, parts,
                stripes?.let { it == PartFill.CHARGING_STRIPES }, plugged,
            )
        if (s.kind != DeviceKind.EARBUDS || l == null || r == null) {
            // One or no bud level known: say what is known ("L 100% · case 95%", "R charging") in place of the generic status.
            val parts = if (s.kind == DeviceKind.EARBUDS && age == null) BudsText.status(s) else null
            // With exactly one bud known its own flag decides the stripes.
            val lone = if (s.kind == DeviceKind.EARBUDS && (l == null) != (r == null)) {
                BudsPartFill.of(s.level, if (l != null) s.leftCharging else s.rightCharging, !stale, charging)
            } else null
            return listOf(
                NotifRow(s.deviceId, s.name, s.kind, s.level, age ?: parts ?: status, charging || plugged, stale, family, full, parts != null,
                    lone?.let { it == PartFill.CHARGING_STRIPES }, plugged),
            )
        }
        val leftCharging = BudsPartFill.charging(s, BudPart.LEFT, now)
        val rightCharging = BudsPartFill.charging(s, BudPart.RIGHT, now)
        if (alwaysMergeBuds || DisplayRules.mergeBuds(l, r, leftCharging, rightCharging)) {
            val parts = if (age == null) BudsText.status(s) else null
            return listOf(row(s.name, minOf(l, r), age ?: parts.orEmpty(), parts != null, BudsPartFill.merged(s, minOf(l, r), now, charging)))
        }
        return buildList {
            add(row("${s.name} left", l, age ?: status, stripes = BudsPartFill.of(l, s.leftCharging, !stale, charging)))
            add(row("${s.name} right", r, age ?: status, stripes = BudsPartFill.of(r, s.rightCharging, !stale, charging)))
            c?.let { add(row("${s.name} case", it, age ?: "", stripes = BudsPartFill.of(it, s.caseCharging, !stale, charging))) }
        }
    }
}
