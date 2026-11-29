package com.rehansyed.batterysync.shared

/**
 * The one decision about how a charging reading is drawn and worded, so the fill and the text cannot
 * disagree: stripes and "Charging" while the level is rising, a flat fill and "Full · on charger" at
 * 100 % on the charger, and neither when not charging (or when the reading is not live).
 *
 * [ChargingFill], [BudsPartFill] and every status text builder read [of]. A device whose charge status
 * is FULL ([ChargeState.FULL]) and one charging at 100 % are the same display.
 */
object ChargeDisplay {
    enum class Kind {
        /** On the charger and the level is rising: charging stripes, "Charging". */
        CHARGING,

        /** On the charger and full: flat fill, plug or bolt glyph, "Full · on charger". */
        FULL_ON_CHARGER,

        /** Not charging, or the reading is not live: flat fill, no charging text. */
        NOT_CHARGING,
    }

    /** Status word for [Kind.CHARGING]. */
    const val CHARGING_TEXT = "Charging"

    /** Status words for [Kind.FULL_ON_CHARGER]. */
    const val FULL_TEXT = "Full · on charger"

    /**
     * The decision for a [level] (null = none) that is [charging] on a [live] reading. [fullStatus] is true when
     * the source itself says the battery is full (BatteryManager status FULL), which counts as full at any level.
     */
    fun of(level: Int?, charging: Boolean, live: Boolean = true, fullStatus: Boolean = false): Kind = when {
        level == null || !charging || !live -> Kind.NOT_CHARGING
        fullStatus || level >= 100 -> Kind.FULL_ON_CHARGER
        else -> Kind.CHARGING
    }

    /** The decision for a device state: charging only when [DisplayRules.displayCharging] (linked, live). */
    fun of(state: BatteryState, nowMs: Long): Kind =
        of(state.level, DisplayRules.displayCharging(state, nowMs), true, state.chargeState == ChargeState.FULL)

    /** Whether the fill draws the charging stripes. */
    fun stripes(kind: Kind): Boolean = kind == Kind.CHARGING

    /** "Charging", "Full · on charger" or null; the one wording of the decision. */
    fun text(kind: Kind): String? = when (kind) {
        Kind.CHARGING -> CHARGING_TEXT
        Kind.FULL_ON_CHARGER -> FULL_TEXT
        Kind.NOT_CHARGING -> null
    }

    /** The same wording in lowercase, for surfaces that write state words in lowercase ("charging", "full · on charger"). */
    fun lowerText(kind: Kind): String? = text(kind)?.lowercase()

    /** Spoken suffix for a content description: ", charging", ", full, on charger" or "". */
    fun spoken(kind: Kind): String = when (kind) {
        Kind.CHARGING -> ", charging"
        Kind.FULL_ON_CHARGER -> ", full, on charger"
        Kind.NOT_CHARGING -> ""
    }
}
