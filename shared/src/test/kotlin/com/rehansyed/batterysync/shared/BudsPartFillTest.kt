package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsPartFillTest {
    private val now = 10 * 3_600_000L

    /** Fast Pair readings: the device charge state is UNKNOWN, only the part flags say who charges. */
    private fun buds(
        l: Int? = 64, r: Int? = 58, c: Int? = 41, lc: Boolean? = null, rc: Boolean? = null, cc: Boolean? = null,
        ageMin: Long = 0, charge: ChargeState = ChargeState.UNKNOWN,
    ) = BatteryState(
        deviceId = "aa", name = "Pixel Buds Pro 2", kind = DeviceKind.EARBUDS, level = 50, chargeState = charge,
        timestampMs = now - ageMin * 60_000, leftLevel = l, rightLevel = r, caseLevel = c,
        leftCharging = lc, rightCharging = rc, caseCharging = cc,
    )

    @Test fun chargingAndFreshIsStripes() =
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.of(64, chargingFlag = true, live = true))

    @Test fun chargingButStaleIsSolid() =
        assertEquals(PartFill.SOLID, BudsPartFill.of(64, chargingFlag = true, live = false))

    @Test fun noFlagOrFalseIsSolid() {
        assertEquals(PartFill.SOLID, BudsPartFill.of(64, chargingFlag = null, live = true))
        assertEquals(PartFill.SOLID, BudsPartFill.of(64, chargingFlag = false, live = true))
    }

    @Test fun noLevelIsNone() {
        assertEquals(PartFill.NONE, BudsPartFill.of(null, chargingFlag = true, live = true))
        assertEquals(PartFill.NONE, BudsPartFill.of(null, chargingFlag = null, live = false))
    }

    @Test fun fullIsFlatLikeThePhoneCard() {
        // ChargingFill.shows hides the stripes at 100 %; the part follows it.
        assertEquals(PartFill.SOLID, BudsPartFill.of(100, chargingFlag = true, live = true))
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.of(99, chargingFlag = true, live = true))
    }

    @Test fun aDeviceThatChargesCoversPartsWithoutAFlagButAnExplicitFalseWins() {
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.of(64, null, live = true, deviceCharging = true))
        assertEquals(PartFill.SOLID, BudsPartFill.of(64, false, live = true, deviceCharging = true))
        assertEquals(PartFill.SOLID, BudsPartFill.of(64, null, live = false, deviceCharging = true))
    }

    @Test fun eachPartUsesItsOwnFlag() {
        // Left charges inside a discharging (here unknown) device: only the left box stripes.
        val s = buds(lc = true)
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.of(s, BudPart.LEFT, now))
        assertEquals(PartFill.SOLID, BudsPartFill.of(s, BudPart.RIGHT, now))
        assertEquals(PartFill.SOLID, BudsPartFill.of(s, BudPart.CASE, now))
    }

    @Test fun aStaleReadingIsSolid() =
        assertEquals(PartFill.SOLID, BudsPartFill.of(buds(lc = true, ageMin = 31), BudPart.LEFT, now))

    @Test fun aFlagWithoutALevelIsNone() {
        val s = buds(l = null, lc = true)
        assertEquals(PartFill.NONE, BudsPartFill.of(s, BudPart.LEFT, now))
        assertFalse(BudsPartFill.charging(s, BudPart.LEFT, now))
    }

    @Test fun aBudChargingDoesNotMakeTheDeviceCharge() {
        val s = buds(lc = true, charge = ChargeState.DISCHARGING)
        assertFalse(ChargingFill.shows(s, now))
        assertFalse(DisplayRules.displayCharging(s, now))
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.of(s, BudPart.LEFT, now))
    }

    @Test fun mergedStripesNeedBothFlags() {
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.merged(buds(lc = true, rc = true), 58, now))
        assertEquals(PartFill.SOLID, BudsPartFill.merged(buds(lc = true, rc = false), 58, now))
        assertEquals(PartFill.SOLID, BudsPartFill.merged(buds(), 58, now))
        assertEquals(PartFill.CHARGING_STRIPES, BudsPartFill.merged(buds(), 58, now, deviceCharging = true))
    }

    // ---- the surfaces ----

    @Test fun devicesRowBoxStripesForTheChargingPartOnly() {
        val boxes = BudsRow.model(buds(lc = true), now).boxes.associateBy { it.part }
        assertTrue(boxes.getValue(BudPart.LEFT).stripes)
        assertTrue(boxes.getValue(BudPart.LEFT).charging)
        assertFalse(boxes.getValue(BudPart.RIGHT).stripes)
        assertFalse(boxes.getValue(BudPart.CASE).stripes)
        // Stale: no stripes, no bolt.
        assertFalse(BudsRow.model(buds(lc = true, ageMin = 31), now).boxes.first { it.part == BudPart.LEFT }.stripes)
        // Full: bolt (charging) but flat.
        val full = BudsRow.model(buds(l = 100, lc = true), now).boxes.first { it.part == BudPart.LEFT }
        assertTrue(full.charging)
        assertFalse(full.stripes)
    }

    @Test fun widgetPartRowsStripeByTheirOwnFlag() {
        // Levels 80 apart: left and right are separate rows; only the charging left one stripes.
        val rows = WidgetRows.build(listOf(buds(l = 30, r = 90, c = 41, lc = true)), now)
        assertEquals(true, rows.first { it.part == WidgetPart.LEFT }.stripes)
        assertEquals(false, rows.first { it.part == WidgetPart.RIGHT }.stripes)
    }

    @Test fun aChargingBudNextToAnotherInRangeKeepsItsOwnWidgetRow() {
        val rows = WidgetRows.build(listOf(buds(l = 64, r = 58, lc = true)), now)
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.RIGHT), rows.map { it.part }.sortedBy { it.ordinal })
        assertTrue(rows.first { it.part == WidgetPart.LEFT }.stripes)
        assertFalse(rows.first { it.part == WidgetPart.RIGHT }.stripes)
    }

    @Test fun mergedWidgetRowStripesWhenBothChargeAndNeverWhenOnlyOneDoes() {
        val both = WidgetRows.build(listOf(buds(l = 64, r = 58, lc = true, rc = true)), now).single()
        assertEquals(WidgetPart.WHOLE, both.part)
        assertTrue(both.stripes)
        assertFalse(WidgetRows.build(listOf(buds(l = 64, r = 58)), now).single().stripes)
    }

    @Test fun widgetStaleBudNeverStripes() {
        val rows = WidgetRows.build(listOf(buds(l = 30, r = 90, lc = true, ageMin = 31)), now)
        assertTrue(rows.none { it.stripes })
    }

    @Test fun notificationPartRowsStripeByTheirOwnFlag() {
        val rows = NotificationRows.build(listOf(buds(l = 30, r = 90, c = 41, lc = true)), now)
        assertEquals(listOf(true, false, false), rows.map { it.showsStripes })
        assertFalse("charging stays the device's", rows.any { it.charging })
    }

    @Test fun notificationMergedAndDeviceRows() {
        assertTrue(NotificationRows.build(listOf(buds(l = 64, r = 58, lc = true, rc = true)), now).single().showsStripes)
        // A charging bud in range of the other is its own row now.
        assertEquals(2, NotificationRows.build(listOf(buds(l = 64, r = 58, lc = true)), now).count { it.name.startsWith("Pixel Buds Pro 2 ") && !it.name.endsWith("case") })
        // A device row keeps the device rule (charging, below 100).
        val phoneRow = NotificationRows.build(
            listOf(BatteryState(deviceId = "w", name = "Watch", kind = DeviceKind.WATCH, level = 40, chargeState = ChargeState.CHARGING, timestampMs = now)), now,
        ).single()
        assertTrue(phoneRow.showsStripes)
    }
}
