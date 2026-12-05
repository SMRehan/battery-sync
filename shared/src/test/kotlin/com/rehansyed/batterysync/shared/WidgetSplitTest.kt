package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Split earbuds cells and "nothing is drawn that is not being reported" (the slot allocator is in [WidgetSlotsTest]). */
class WidgetSplitTest {
    private val now = 10_000_000L
    private val min = 60_000L
    private val low = DisplayRules.DEFAULT_LOW_LEVEL

    private fun phone(level: Int = 80) =
        BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = now)

    private fun other(id: String, level: Int, kind: DeviceKind = DeviceKind.CONTROLLER, connected: Boolean = true, ageMin: Long = 0) =
        BatteryState(deviceId = id, name = id, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, connected = connected, timestampMs = now - ageMin * min)

    /** Earbuds with a fresh link; the per-part values were read [partsAgeMin] minutes ago. */
    private fun buds(
        l: Int? = null, r: Int? = null, c: Int? = null, level: Int = 70, partsAgeMin: Long = 1,
        lc: Boolean? = null, rc: Boolean? = null, cc: Boolean? = null,
        connected: Boolean = true, linkAgeMin: Long = 0, readingAgeMin: Long? = null,
    ) = BatteryState(
        deviceId = "buds", name = "Buds", kind = DeviceKind.EARBUDS, level = level, chargeState = ChargeState.DISCHARGING,
        connected = connected, timestampMs = now - linkAgeMin * min, readingAtMs = readingAgeMin?.let { now - it * min },
        leftLevel = l, rightLevel = r, caseLevel = c, leftCharging = lc, rightCharging = rc, caseCharging = cc,
        partsAtMs = if (l != null || r != null || c != null) now - partsAgeMin * min else null,
    )

    private fun build(vararg s: BatteryState, mode: EarbudsMode = EarbudsMode.SPLIT) = WidgetRows.build(s.toList(), now, low, mode)
    private fun plan(vararg s: BatteryState, mode: EarbudsMode, size: WidgetSizeClass) =
        WidgetSlots.plan(s.toList(), now, low, size, WidgetSettings(earbuds = mode))

    // ---- split cells -----------------------------------------------------------------------------------------------

    @Test fun splitDrawsLeftCaseRightInPhysicalOrderEachWithItsOwnLevel() {
        val rows = build(buds(l = 64, r = 58, c = 41))
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT), rows.map { it.part })
        assertEquals(listOf(64, 41, 58), rows.map { it.level })
        assertTrue(rows.all { it.grouped && it.deviceId == "buds" })
        assertEquals(setOf("buds#LEFT", "buds#CASE", "buds#RIGHT"), rows.map { it.rowId }.toSet())
    }

    @Test fun splitStripesByEachPartsOwnFlag() {
        val rows = build(buds(l = 30, r = 90, c = 41, lc = true, cc = false, rc = false)).associateBy { it.part }
        assertTrue(rows.getValue(WidgetPart.LEFT).stripes)
        assertEquals(WidgetStatus.CHARGING, rows.getValue(WidgetPart.LEFT).status)
        assertFalse(rows.getValue(WidgetPart.CASE).stripes)
        assertFalse(rows.getValue(WidgetPart.RIGHT).stripes)
        assertEquals(WidgetStatus.NONE, rows.getValue(WidgetPart.RIGHT).status)
        // A charging case stripes alone too; at 100 % the box is flat but still charging.
        val chargingCase = build(buds(l = 64, r = 58, c = 100, cc = true)).associateBy { it.part }
        assertFalse(chargingCase.getValue(WidgetPart.CASE).stripes)
        assertTrue(chargingCase.getValue(WidgetPart.CASE).full)
    }

    @Test fun splitCaseShowsEvenWhenNotLowAndLowPartsUseTheLowFamily() {
        val rows = build(buds(l = 60, r = 55, c = 90)).associateBy { it.part }
        assertEquals(90, rows.getValue(WidgetPart.CASE).level)
        val lowBud = build(buds(l = 10, r = 55, c = 90)).associateBy { it.part }
        assertEquals(DisplayRules.Family.LOW, lowBud.getValue(WidgetPart.LEFT).family)
        assertEquals(WidgetStatus.LOW, lowBud.getValue(WidgetPart.LEFT).status)
        assertEquals(DisplayRules.Family.ACCESSORY, lowBud.getValue(WidgetPart.RIGHT).family)
    }

    @Test fun aSplitGroupStaysTogetherWhileOtherDevicesAreOrderedAround() {
        val rows = build(phone(80), buds(l = 40, r = 45, c = 50), other("watch", 60, DeviceKind.WATCH), other("pad", 70))
        assertEquals(listOf("phone", "buds", "buds", "buds", "watch", "pad"), rows.map { it.deviceId })
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT), rows.filter { it.deviceId == "buds" }.map { it.part })
    }

    @Test fun combinedModeKeepsTheSingleCell() {
        val rows = build(buds(l = 64, r = 58, c = 41), mode = EarbudsMode.COMBINED)
        assertEquals(1, rows.size)
        assertEquals(WidgetPart.WHOLE, rows.single().part)
        assertFalse(rows.single().grouped)
        assertEquals(58, rows.single().level)
    }

    // ---- not reporting is not drawn ---------------------------------------------------------------------------------

    @Test fun splitDrawsOnlyThePartsThatReport() {
        // 3 / 2 / 1 reporting parts; the missing ones leave no cell at all.
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT), build(buds(l = 64, r = 58, c = 41)).map { it.part })
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE), build(buds(l = 64, c = 41)).map { it.part })
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.RIGHT), build(buds(l = 64, r = 58)).map { it.part })
        assertEquals(listOf(WidgetPart.CASE, WidgetPart.RIGHT), build(buds(r = 58, c = 41)).map { it.part })
        assertEquals(listOf(WidgetPart.LEFT), build(buds(l = 64)).map { it.part })
        assertEquals(listOf(WidgetPart.CASE), build(buds(c = 41)).map { it.part })
    }

    @Test fun aLevelOfMinusOneIsNotReported() {
        val s = buds(l = 64, c = 41).copy(rightLevel = -1, rightCharging = true)
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE), build(s).map { it.part })
        assertEquals(listOf(WidgetPart.LEFT), build(s, mode = EarbudsMode.COMBINED).map { it.part })
    }

    @Test fun nothingReportingFromTheBudsDrawsTheDeviceLevelOnlyWhileItIsFresh() {
        // No part reports, but the Bluetooth level is fresh: one plain cell in either mode.
        for (mode in EarbudsMode.entries) {
            val rows = build(buds(level = 70), mode = mode)
            assertEquals(listOf(WidgetPart.WHOLE), rows.map { it.part })
            assertEquals(70, rows.single().level)
        }
        // And with the link down and no reading since, one greyed cell with its age (never split into parts).
        for (mode in EarbudsMode.entries) {
            val rows = build(buds(level = 70, connected = false, linkAgeMin = 120), mode = mode)
            assertEquals(listOf(WidgetPart.WHOLE), rows.map { it.part })
            assertEquals(WidgetStatus.NOT_CONNECTED, rows.single().status)
        }
    }

    @Test fun partsOlderThanTheStaleWindowAreNotDrawn() {
        val old = DisplayRules.STALE_AFTER_MS / min + 1
        val fresh = DisplayRules.STALE_AFTER_MS / min
        // 3 stale parts: the fresh link level is all that is reported.
        assertEquals(listOf(WidgetPart.WHOLE), build(buds(l = 64, r = 58, c = 41, partsAgeMin = old)).map { it.part })
        // Exactly at the window they still report.
        assertEquals(3, build(buds(l = 64, r = 58, c = 41, partsAgeMin = fresh)).size)
    }

    @Test fun eachPartIsJudgedByItsOwnSightingWhenThereIsNoPartsStamp() {
        val s = buds(l = 64, r = 58, c = 41).copy(
            partsAtMs = null, leftSeenMs = now - 40 * min, rightSeenMs = now - 2 * min, caseSeenMs = now - 5 * min,
        )
        assertEquals(listOf(WidgetPart.CASE, WidgetPart.RIGHT), build(s).map { it.part })
    }

    @Test fun aStaleDeviceIsGreyedAfterTheConnectedOnes() {
        val rows = build(
            phone(), other("watch", 71, DeviceKind.WATCH, connected = false, ageMin = 120), other("old", 40, ageMin = 31),
            other("fresh", 55, ageMin = 29),
        )
        assertEquals(listOf("phone", "fresh"), rows.take(2).map { it.deviceId })
        assertEquals(setOf("watch", "old"), rows.drop(2).map { it.deviceId }.toSet())
        assertTrue(rows.drop(2).all { it.family == DisplayRules.Family.STALE })
        assertTrue(rows.take(2).none { it.family == DisplayRules.Family.STALE })
    }

    @Test fun aSoleStaleDeviceIsStillDrawnGreyed() {
        for (size in WidgetSizeClass.entries) {
            for (mode in EarbudsMode.entries) {
                val p = plan(other("watch", 71, DeviceKind.WATCH, connected = false, ageMin = 120), mode = mode, size = size)
                val row = (p.cells.single() as WidgetCell.Single).row
                assertEquals(DisplayRules.Family.STALE, row.family)
                assertEquals(WidgetStatus.NOT_CONNECTED, row.status)
            }
        }
        // Only with no devices at all is the plan empty (the widget's "open battery-sync" prompt).
        for (size in WidgetSizeClass.entries) assertTrue(WidgetSlots.plan(emptyList(), now, low, size).isEmpty)
    }

    @Test fun earbudsInTheirCaseButReportingStillShow() {
        // Link down, but a reading arrived since it dropped (Fast Pair): reporting, so drawn, with the in-case badge on the buds only.
        val s = buds(l = 100, c = 86, connected = false, linkAgeMin = 360, readingAgeMin = 3)
        val rows = build(s).associateBy { it.part }
        assertEquals(setOf(WidgetPart.LEFT, WidgetPart.CASE), rows.keys)
        assertEquals(WidgetStatus.IN_CASE, rows.getValue(WidgetPart.LEFT).status)
        assertEquals(WidgetStatus.NONE, rows.getValue(WidgetPart.CASE).status)
    }

    // ---- combined mode with a part missing ----------------------------------------------------------------------------

    @Test fun combinedWithOneBudMissingStillDrawsFromTheReportingParts() {
        // Right not reporting: the cell is the left bud's level; the missing bud adds nothing and is not a dash.
        val rows = build(buds(l = 64, c = 41), mode = EarbudsMode.COMBINED)
        assertEquals(1, rows.size)
        assertEquals(64, rows.single().level)
        assertEquals(WidgetPart.LEFT, rows.single().part)
        assertEquals(null, rows.single().right)
        // Both buds reporting still merge into the combined cell (the lower level) and carry the case for its description.
        val both = build(buds(l = 64, r = 58, c = 41), mode = EarbudsMode.COMBINED).single()
        assertEquals(58, both.level)
        assertEquals(41, both.case)
        // A stale case is not carried.
        val noCase = build(buds(l = 64, r = 58).copy(caseLevel = 41, caseSeenMs = now - 90 * min, partsAtMs = null, leftSeenMs = now, rightSeenMs = now), mode = EarbudsMode.COMBINED).single()
        assertEquals(null, noCase.case)
    }
}
