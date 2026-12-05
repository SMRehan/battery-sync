package com.rehansyed.batterysync.shared

/**
 * The one decision about how a charging reading is drawn and worded, so the fill and the text cannot
 * disagree: stripes and "Charging" while the level is rising, a flat fill and "Full · on charger" at
 * 100 % on the charger, a flat fill and "Plugged in" when on power but holding below 100 % (not charging), and
 * none of these when off power (or when the reading is not live).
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

        /**
         * On power and holding below 100 % ([ChargeState.NOT_CHARGING]: the Mac's external power with charging off, the
         * phone's BatteryManager NOT_CHARGING while plugged): flat fill, the plug glyph, "Plugged in".
         */
        PLUGGED,

        /** Not charging, or the reading is not live: flat fill, no charging text. */
        NOT_CHARGING,
    }

    /** Status word for [Kind.CHARGING]. */
    const val CHARGING_TEXT = "Charging"

    /** Status words for [Kind.FULL_ON_CHARGER]. */
    const val FULL_TEXT = "Full · on charger"

    /** Status words for [Kind.PLUGGED]. */
    const val PLUGGED_TEXT = "Plugged in"

    /**
     * The decision for a [level] (null = none) that is [charging] on a [live] reading. [fullStatus] is true when
     * the source itself says the battery is full (BatteryManager status FULL), which counts as full at any level.
     * [plugged] is true when on power but holding (not charging): [Kind.PLUGGED] below 100 %, [Kind.FULL_ON_CHARGER] at 100 %.
     */
    fun of(level: Int?, charging: Boolean, live: Boolean = true, fullStatus: Boolean = false, plugged: Boolean = false): Kind = when {
        level == null || !live -> Kind.NOT_CHARGING
        charging -> if (fullStatus || level >= 100) Kind.FULL_ON_CHARGER else Kind.CHARGING
        plugged -> if (level >= 100) Kind.FULL_ON_CHARGER else Kind.PLUGGED
        else -> Kind.NOT_CHARGING
    }

    /** The decision for a device state: charging or plugged only when linked and live ([DisplayRules.displayCharging], [DisplayRules.displayPlugged]). */
    fun of(state: BatteryState, nowMs: Long): Kind =
        of(state.level, DisplayRules.displayCharging(state, nowMs), true, state.chargeState == ChargeState.FULL, DisplayRules.displayPlugged(state, nowMs))

    /** True for the two kinds that draw the plug glyph (full on the charger, plugged in and holding). */
    fun plug(kind: Kind): Boolean = kind == Kind.FULL_ON_CHARGER || kind == Kind.PLUGGED

    /** Whether the fill draws the charging stripes. */
    fun stripes(kind: Kind): Boolean = kind == Kind.CHARGING

    /** "Charging", "Full · on charger" or null; the one wording of the decision. */
    fun text(kind: Kind): String? = when (kind) {
        Kind.CHARGING -> CHARGING_TEXT
        Kind.FULL_ON_CHARGER -> FULL_TEXT
        Kind.PLUGGED -> PLUGGED_TEXT
        Kind.NOT_CHARGING -> null
    }

    /** The same wording in lowercase, for surfaces that write state words in lowercase ("charging", "full · on charger"). */
    fun lowerText(kind: Kind): String? = text(kind)?.lowercase()

    /** Spoken suffix for a content description: ", charging", ", full, on charger", ", plugged in" or "". */
    fun spoken(kind: Kind): String = when (kind) {
        Kind.CHARGING -> ", charging"
        Kind.FULL_ON_CHARGER -> ", full, on charger"
        Kind.PLUGGED -> ", plugged in"
        Kind.NOT_CHARGING -> ""
    }
}
