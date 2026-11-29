package com.rehansyed.batterysync.shared

/** How one earbuds part (Left, Right or Case) fills its box. */
enum class PartFill {
    /** The 45° charging stripes of [ChargingFill]: this part is charging on a live reading. */
    CHARGING_STRIPES,

    /** The flat fill, up to the part's level. */
    SOLID,

    /** Nothing to fill: the part has no level. */
    NONE,
}

/**
 * The per-part charging fill for earbuds, one rule for the Devices row, the Earbuds page, widgets
 * and the notification. Fast Pair readings arrive with an unknown device charge state, so the
 * device-level rule ([ChargingFill.shows] on a state) never fires for buds; each part carries its
 * own flag (leftCharging, rightCharging, caseCharging) instead.
 *
 * The level rule is the phone card's, by reuse: [ChargingFill.shows] (charging, live, level below
 * 100). A charging part at 100 % is flat, so it is [PartFill.SOLID]. The device-level rule is
 * unchanged: a bud charging inside a discharging case does not make the device charging.
 */
object BudsPartFill {
    /** The part's own charging flag, or null when the source did not report one. */
    fun flag(s: BatteryState, part: BudPart): Boolean? =
        when (part) { BudPart.LEFT -> s.leftCharging; BudPart.RIGHT -> s.rightCharging; BudPart.CASE -> s.caseCharging }

    /**
     * Fill for a part with [level] (null = not seen) and its own [chargingFlag]; [live] is whether
     * the reading is fresh. With no flag (null) and [deviceCharging] true (the whole device is
     * charging on a live reading) the part follows the device, as before per-part flags existed;
     * an explicit false flag always wins.
     */
    fun of(level: Int?, chargingFlag: Boolean?, live: Boolean, deviceCharging: Boolean = false): PartFill {
        if (level == null) return PartFill.NONE
        return if (ChargeDisplay.stripes(display(level, chargingFlag, live, deviceCharging))) PartFill.CHARGING_STRIPES else PartFill.SOLID
    }

    /**
     * The [ChargeDisplay] decision behind [of] (fill) and every part's text: the same inputs, so the fill and the words
     * ("Charging", "Full · on charger") cannot disagree. A part with no level is not charging.
     */
    fun display(level: Int?, chargingFlag: Boolean?, live: Boolean, deviceCharging: Boolean = false): ChargeDisplay.Kind =
        ChargeDisplay.of(level, chargingFlag ?: deviceCharging, live)

    /** The decision for [part] of [s] at [nowMs]. */
    fun display(s: BatteryState, part: BudPart, nowMs: Long): ChargeDisplay.Kind =
        display(BudsText.level(s, part), flag(s, part), !DisplayRules.isStale(s, nowMs))

    /** Fill for [part] of [s] at [nowMs]; the reading is live unless [DisplayRules.isStale]. */
    fun of(s: BatteryState, part: BudPart, nowMs: Long): PartFill =
        of(BudsText.level(s, part), flag(s, part), !DisplayRules.isStale(s, nowMs))

    /**
     * Whether [part] counts as charging for merging left and right into one box: it has a level, its
     * flag is true and the reading is live (the same rule as the box's bolt). Null flags are not charging.
     */
    fun charging(s: BatteryState, part: BudPart, nowMs: Long): Boolean =
        BudsText.level(s, part) != null && flag(s, part) == true && !DisplayRules.isStale(s, nowMs)

    /**
     * Fill for the merged "Earbuds" box ([level] is the lower of the two). Left and right only merge
     * when they charge alike, so it stripes when both flags are true; with both flags null it follows
     * [deviceCharging].
     */
    fun merged(s: BatteryState, level: Int, nowMs: Long, deviceCharging: Boolean = false): PartFill =
        if (ChargeDisplay.stripes(mergedDisplay(s, level, nowMs, deviceCharging))) PartFill.CHARGING_STRIPES else PartFill.SOLID

    /** The [ChargeDisplay] decision of the merged "Earbuds" box (the rule of [merged]). */
    fun mergedDisplay(s: BatteryState, level: Int, nowMs: Long, deviceCharging: Boolean = false): ChargeDisplay.Kind {
        val l = s.leftCharging
        val r = s.rightCharging
        val flag = if (l == null && r == null) null else l == true && r == true
        return display(level, flag, !DisplayRules.isStale(s, nowMs), deviceCharging)
    }
}
