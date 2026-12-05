package com.rehansyed.batterysync.wear.complication

import androidx.annotation.DrawableRes
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.ComplicationLook
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.shared.DeviceIcon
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
     * The complication icon for a [kind] in a [look] drawn in [style]: the plain icon when nothing is notable, the outline with a
     * large "!" for low, the plain glyph's own outline filled solid with the "!" cut out for critical (style A), and for charging / full-on-charger a solid silhouette with the bolt / plug cut out (style A)
     * or the outline with the bolt / plug beside it (style B). Never a bare bolt: every look carries its device.
     */
    @DrawableRes
    fun glyph(kind: DeviceKind, look: ComplicationLook.State, style: GlyphStyle): Int {
        val k = kind.name
        return when (look) {
            ComplicationLook.State.NORMAL -> ComplicationGlyphs.plain.getValue(k)
            ComplicationLook.State.LOW -> ComplicationGlyphs.outline.getValue("${k}_low")
            ComplicationLook.State.CRITICAL ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${ComplicationLook.iconKey(kind)}_crit_a") else ComplicationGlyphs.outline.getValue("${k}_crit")
            ComplicationLook.State.CHARGING ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${ComplicationLook.iconKey(kind)}_chg_a") else ComplicationGlyphs.outline.getValue("${k}_chg_b")
            ComplicationLook.State.FULL ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${ComplicationLook.iconKey(kind)}_full_a") else ComplicationGlyphs.outline.getValue("${k}_full_b")
        }
    }

    /**
     * The complication icon for the [icon] the user picked: the kind's own looks when the icon is one of the kinds' (headphones, mouse,
     * laptop...), else the per-icon looks of [IconKeyGlyphs] (doorbell, camera, lock...). Same states and styles as [glyph].
     */
    @DrawableRes
    fun glyph(icon: DeviceIcon, look: ComplicationLook.State, style: GlyphStyle): Int {
        icon.kind?.let { return glyph(it, look, style) }
        val k = icon.key
        return when (look) {
            ComplicationLook.State.NORMAL -> IconKeyGlyphs.plain.getValue(k)
            ComplicationLook.State.LOW -> IconKeyGlyphs.low.getValue(k)
            ComplicationLook.State.CRITICAL ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${k}_crit_a") else IconKeyGlyphs.crit.getValue(k)
            ComplicationLook.State.CHARGING ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${k}_chg_a") else IconKeyGlyphs.chgB.getValue(k)
            ComplicationLook.State.FULL ->
                if (style == GlyphStyle.INSIDE) ComplicationGlyphs.silhouette.getValue("${k}_full_a") else IconKeyGlyphs.fullB.getValue(k)
        }
    }

    /** The tile and ring icon for the picked [icon] in [display] state: the kind's badge variants, or the per-icon ones. */
    @DrawableRes
    fun iconFor(icon: DeviceIcon, display: ChargeDisplay.Kind, low: Boolean): Int {
        icon.kind?.let { return iconFor(it, display, low) }
        val k = icon.key
        return when (IconVariants.of(DeviceKind.OTHER, display, low).badge) {
            StateBadge.BOLT -> IconKeyGlyphs.charging.getValue(k)
            StateBadge.FULL -> IconKeyGlyphs.full.getValue(k)
            StateBadge.LOW -> IconKeyGlyphs.lowBadge.getValue(k)
            null, StateBadge.UNLINKED, StateBadge.CASE -> IconKeyGlyphs.plain.getValue(k)
        }
    }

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
            DeviceKind.KEYBOARD -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_keyboard
                StateBadge.BOLT -> R.drawable.ic_bs_keyboard_charging
                StateBadge.FULL -> R.drawable.ic_bs_keyboard_full
                StateBadge.LOW -> R.drawable.ic_bs_keyboard_low
            }
            DeviceKind.MOUSE -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_mouse
                StateBadge.BOLT -> R.drawable.ic_bs_mouse_charging
                StateBadge.FULL -> R.drawable.ic_bs_mouse_full
                StateBadge.LOW -> R.drawable.ic_bs_mouse_low
            }
            DeviceKind.LAPTOP -> when (v.badge) {
                null, StateBadge.UNLINKED, StateBadge.CASE -> R.drawable.ic_bs_laptop
                StateBadge.BOLT -> R.drawable.ic_bs_laptop_charging
                StateBadge.FULL -> R.drawable.ic_bs_laptop_full
                StateBadge.LOW -> R.drawable.ic_bs_laptop_low
            }
    }
}
