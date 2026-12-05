package com.rehansyed.batterysync.shared

/**
 * The small glyph a device or earbuds part carries next to (or over) its own icon. A device keeps its icon in every
 * state ("state lives in the icon", DESIGN.md); the badge is what changes.
 */
enum class StateBadge {
    /** Charging, the level is rising. */
    BOLT,

    /** The plug: full on the charger ("Full · on charger") or plugged in and holding ("Plugged in"); never a bolt. */
    FULL,

    /** Low and not charging. */
    LOW,

    /** Not connected / nearby (the unlinked glyph). */
    UNLINKED,

    /** Earbuds in their case. */
    CASE,
}

/**
 * The one glyph decision behind every badge, so a battery that is full on its charger can never draw a bolt
 * while its text says "Full · on charger". Pure so each surface's choice is unit-tested; the surfaces map a
 * [StateBadge] to their own drawable.
 *
 * Precedence: charging state (BOLT or FULL) wins over LOW (a charging device is not "low"), LOW wins over nothing.
 */
object StateBadges {
    /** BOLT while charging, FULL at full on the charger, else null. */
    fun forCharge(kind: ChargeDisplay.Kind): StateBadge? = when (kind) {
        ChargeDisplay.Kind.CHARGING -> StateBadge.BOLT
        ChargeDisplay.Kind.FULL_ON_CHARGER, ChargeDisplay.Kind.PLUGGED -> StateBadge.FULL
        ChargeDisplay.Kind.NOT_CHARGING -> null
    }

    /** The charge badge, else LOW when [low], else null. */
    fun of(kind: ChargeDisplay.Kind, low: Boolean): StateBadge? = forCharge(kind) ?: StateBadge.LOW.takeIf { low }

    /** The same from the flags the notification cell and the buds box carry: [full] only counts while [charging]. */
    fun of(charging: Boolean, full: Boolean, low: Boolean): StateBadge? = when {
        charging && full -> StateBadge.FULL
        charging -> StateBadge.BOLT
        low -> StateBadge.LOW
        else -> null
    }

    /** The badge of a widget row ([WidgetRow.status] and [WidgetRow.full]). */
    fun of(row: WidgetRow): StateBadge? = when (row.status) {
        WidgetStatus.CHARGING -> if (row.full) StateBadge.FULL else StateBadge.BOLT
        WidgetStatus.LOW -> StateBadge.LOW
        WidgetStatus.NOT_CONNECTED, WidgetStatus.NEARBY -> StateBadge.UNLINKED
        WidgetStatus.IN_CASE -> StateBadge.CASE
        WidgetStatus.NONE -> null
    }

    /** The glyph next to the phone's current: a bolt for a positive current, the FULL mark when the row is full on the charger. */
    fun currentGlyph(chargingCurrent: Boolean, full: Boolean): StateBadge? = when {
        !chargingCurrent -> null
        full -> StateBadge.FULL
        else -> StateBadge.BOLT
    }
}

/** A device icon with its badge: the device glyph is always kept, only the badge varies. */
data class IconVariant(val kind: DeviceKind, val badge: StateBadge?)

/** Which icon variant a device draws where only a single monochrome icon fits (watch complications, tiles, the ring). */
object IconVariants {
    /**
     * The device's own icon plus [StateBadges.of] ([display] then [low]): charging and full-on-charger win over low
     * (a charging device is not low).
     */
    fun of(kind: DeviceKind, display: ChargeDisplay.Kind, low: Boolean): IconVariant = IconVariant(kind, StateBadges.of(display, low))
}
