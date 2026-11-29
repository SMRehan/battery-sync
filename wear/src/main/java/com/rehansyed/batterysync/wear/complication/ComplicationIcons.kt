package com.rehansyed.batterysync.wear.complication

import androidx.annotation.DrawableRes
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.IconVariant
import com.rehansyed.batterysync.shared.IconVariants
import com.rehansyed.batterysync.shared.StateBadge
import com.rehansyed.batterysync.wear.R

/**
 * The one place the watch picks a device icon for its state (complications, tiles, the ring). The device glyph is
 * kept in every state and only a small badge changes: a bolt while charging, the plug mark when full on the charger,
 * the low mark when low. The decision ([IconVariants.of]) is pure and tested in :shared; this maps it to drawables.
 *
 * The `ic_bs_<kind>_charging|_full|_low` drawables are provisional layer-lists (device glyph plus badge) until the
 * design boards' art replaces them.
 */
object ComplicationIcons {
    /**
     * Icon for a [kind] in [display] state. [low] is only used when not charging: charging and full-on-charger win
     * over low (a charging device is not low).
     */
    @DrawableRes
    fun iconFor(kind: DeviceKind, display: ChargeDisplay.Kind, low: Boolean): Int = res(IconVariants.of(kind, display, low))

    /** Maps a variant to its drawable; a badge-less variant (and the not-connected / in-case badges, drawn elsewhere) is the plain device icon. */
    @DrawableRes
    fun res(v: IconVariant): Int = when (v.kind) {
            DeviceKind.PHONE -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_phone
                StateBadge.BOLT -> R.drawable.ic_bs_phone_charging
                StateBadge.FULL -> R.drawable.ic_bs_phone_full
                StateBadge.LOW -> R.drawable.ic_bs_phone_low
            }
            DeviceKind.WATCH -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_watch
                StateBadge.BOLT -> R.drawable.ic_bs_watch_charging
                StateBadge.FULL -> R.drawable.ic_bs_watch_full
                StateBadge.LOW -> R.drawable.ic_bs_watch_low
            }
            DeviceKind.EARBUDS -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_buds
                StateBadge.BOLT -> R.drawable.ic_bs_buds_charging
                StateBadge.FULL -> R.drawable.ic_bs_buds_full
                StateBadge.LOW -> R.drawable.ic_bs_buds_low
            }
            DeviceKind.HEADPHONES -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_headphones
                StateBadge.BOLT -> R.drawable.ic_bs_headphones_charging
                StateBadge.FULL -> R.drawable.ic_bs_headphones_full
                StateBadge.LOW -> R.drawable.ic_bs_headphones_low
            }
            DeviceKind.SPEAKER -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_speaker
                StateBadge.BOLT -> R.drawable.ic_bs_speaker_charging
                StateBadge.FULL -> R.drawable.ic_bs_speaker_full
                StateBadge.LOW -> R.drawable.ic_bs_speaker_low
            }
            DeviceKind.CAR -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_car
                StateBadge.BOLT -> R.drawable.ic_bs_car_charging
                StateBadge.FULL -> R.drawable.ic_bs_car_full
                StateBadge.LOW -> R.drawable.ic_bs_car_low
            }
            DeviceKind.CONTROLLER -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_controller
                StateBadge.BOLT -> R.drawable.ic_bs_controller_charging
                StateBadge.FULL -> R.drawable.ic_bs_controller_full
                StateBadge.LOW -> R.drawable.ic_bs_controller_low
            }
            DeviceKind.STYLUS -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_stylus
                StateBadge.BOLT -> R.drawable.ic_bs_stylus_charging
                StateBadge.FULL -> R.drawable.ic_bs_stylus_full
                StateBadge.LOW -> R.drawable.ic_bs_stylus_low
            }
            DeviceKind.OTHER -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_bluetooth
                StateBadge.BOLT -> R.drawable.ic_bs_bluetooth_charging
                StateBadge.FULL -> R.drawable.ic_bs_bluetooth_full
                StateBadge.LOW -> R.drawable.ic_bs_bluetooth_low
            }
            DeviceKind.LAPTOP -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_laptop
                StateBadge.BOLT -> R.drawable.ic_bs_laptop_charging
                StateBadge.FULL -> R.drawable.ic_bs_laptop_full
                StateBadge.LOW -> R.drawable.ic_bs_laptop_low
            }
    }
}
