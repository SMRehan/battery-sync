package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargeDisplay.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The glyph a charging device or part draws: a bolt only while charging, never at 100 % on the charger. */
class StateBadgeTest {
    private val now = 10_000_000L
    private val clock: (Long) -> String = { "19:55" }

    private fun dev(
        id: String, kind: DeviceKind, level: Int, charge: ChargeState = ChargeState.CHARGING,
        left: Int? = null, right: Int? = null, case: Int? = null, lc: Boolean? = null, rc: Boolean? = null,
    ) = BatteryState(
        deviceId = id, name = id, kind = kind, level = level, chargeState = charge, connected = true, timestampMs = now,
        leftLevel = left, rightLevel = right, caseLevel = case, leftCharging = lc, rightCharging = rc,
    )

    // ---- icon variants (watch complications, tiles, ring) ----

    @Test fun neverABareBoltForAnyKindAndState() {
        for (kind in DeviceKind.entries) for (display in Kind.entries) for (low in listOf(true, false)) {
            val v = IconVariants.of(kind, display, low)
            assertEquals("the device glyph is kept: $kind $display low=$low", kind, v.kind)
        }
    }

    @Test fun chargingFullAndLowEachHaveTheirBadge() {
        for (kind in DeviceKind.entries) {
            assertEquals(IconVariant(kind, StateBadge.BOLT), IconVariants.of(kind, Kind.CHARGING, false))
            assertEquals(IconVariant(kind, StateBadge.FULL), IconVariants.of(kind, Kind.FULL_ON_CHARGER, false))
            assertEquals(IconVariant(kind, StateBadge.LOW), IconVariants.of(kind, Kind.NOT_CHARGING, true))
            assertEquals(IconVariant(kind, null), IconVariants.of(kind, Kind.NOT_CHARGING, false))
        }
    }

    @Test fun fullOnChargerDiffersFromChargingForTheSameKind() {
        for (kind in DeviceKind.entries) assertNotEquals(IconVariants.of(kind, Kind.CHARGING, false), IconVariants.of(kind, Kind.FULL_ON_CHARGER, false))
    }

    @Test fun chargingWinsOverLowButLowWinsOverNothing() {
        assertEquals(StateBadge.BOLT, IconVariants.of(DeviceKind.PHONE, Kind.CHARGING, true).badge)
        assertEquals(StateBadge.FULL, IconVariants.of(DeviceKind.PHONE, Kind.FULL_ON_CHARGER, true).badge)
        assertEquals(StateBadge.LOW, IconVariants.of(DeviceKind.PHONE, Kind.NOT_CHARGING, true).badge)
        assertNull(IconVariants.of(DeviceKind.PHONE, Kind.NOT_CHARGING, false).badge)
    }

    @Test fun combinedComplicationKeepsTwoDistinctIconsWhileBothCharge() {
        // Watch 100 % on the charger and phone 49 % charging: two different device glyphs, two different badges.
        val watch = IconVariants.of(DeviceKind.WATCH, Kind.FULL_ON_CHARGER, false)
        val phone = IconVariants.of(DeviceKind.PHONE, Kind.CHARGING, false)
        assertNotEquals(watch, phone)
        assertNotEquals(watch.kind, phone.kind)
        // Both charging: still different (the kinds differ), and the badges are the same bolt.
        assertNotEquals(IconVariants.of(DeviceKind.WATCH, Kind.CHARGING, false), IconVariants.of(DeviceKind.PHONE, Kind.CHARGING, false))
    }

    // ---- the flag forms ----

    @Test fun flagFormNeverGivesABoltWhenFull() {
        assertEquals(StateBadge.BOLT, StateBadges.of(charging = true, full = false, low = false))
        assertEquals(StateBadge.FULL, StateBadges.of(charging = true, full = true, low = false))
        assertEquals(StateBadge.FULL, StateBadges.of(charging = true, full = true, low = true))
        assertEquals(StateBadge.BOLT, StateBadges.of(charging = true, full = false, low = true))
        assertEquals(StateBadge.LOW, StateBadges.of(charging = false, full = false, low = true))
        assertNull(StateBadges.of(charging = false, full = true, low = false))
    }

    @Test fun phoneCurrentGlyphIsTheFullMarkWhenFull() {
        assertEquals(StateBadge.BOLT, StateBadges.currentGlyph(chargingCurrent = true, full = false))
        assertEquals(StateBadge.FULL, StateBadges.currentGlyph(chargingCurrent = true, full = true))
        assertNull(StateBadges.currentGlyph(chargingCurrent = false, full = true))
    }

    // ---- the surfaces ----

    @Test fun widgetRowsAtFullDrawThePlugNotTheBolt() {
        val rows = WidgetRows.build(listOf(dev("phone", DeviceKind.PHONE, 100), dev("watch", DeviceKind.WATCH, 100, ChargeState.FULL), dev("ctl", DeviceKind.CONTROLLER, 60)), now)
        assertEquals(StateBadge.FULL, StateBadges.of(rows.first { it.deviceId == "phone" }))
        assertEquals(StateBadge.FULL, StateBadges.of(rows.first { it.deviceId == "watch" }))
        assertEquals(StateBadge.BOLT, StateBadges.of(rows.first { it.deviceId == "ctl" }))
    }

    @Test fun splitWidgetPartAtFullDrawsThePlugAndTheOtherPartItsBolt() {
        val buds = dev("buds", DeviceKind.EARBUDS, 70, ChargeState.DISCHARGING, left = 100, right = 40, case = 80, lc = true, rc = true)
        val rows = WidgetRows.build(listOf(buds), now, earbuds = EarbudsMode.SPLIT)
        assertEquals(StateBadge.FULL, StateBadges.of(rows.first { it.part == WidgetPart.LEFT }))
        assertEquals(StateBadge.BOLT, StateBadges.of(rows.first { it.part == WidgetPart.RIGHT }))
    }

    @Test fun budsRowBoxAtFullDrawsThePlug() {
        val buds = dev("buds", DeviceKind.EARBUDS, 70, ChargeState.DISCHARGING, left = 100, right = 40, case = 80, lc = true, rc = true)
        val boxes = BudsRow.model(buds, now).boxes.associateBy { it.part }
        val left = boxes.getValue(BudPart.LEFT)
        val right = boxes.getValue(BudPart.RIGHT)
        assertEquals(StateBadge.FULL, StateBadges.of(left.charging, left.full, left.low))
        assertEquals(StateBadge.BOLT, StateBadges.of(right.charging, right.full, right.low))
    }

    @Test fun notificationCellAtFullDrawsThePlug() {
        val cells = NotificationCells.build(listOf(dev("watch", DeviceKind.WATCH, 100), dev("ctl", DeviceKind.CONTROLLER, 55)), now, clock).cells.associateBy { it.deviceId }
        val phone = cells.getValue("watch")
        val ctl = cells.getValue("ctl")
        assertEquals(StateBadge.FULL, StateBadges.of(phone.charging, phone.full, phone.low))
        assertEquals(StateBadge.BOLT, StateBadges.of(ctl.charging, ctl.full, ctl.low))
        assertTrue(phone.charging)
    }
}
