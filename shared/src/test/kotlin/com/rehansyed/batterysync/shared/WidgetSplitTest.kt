package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Split earbuds cells, the slot budget, and "nothing is drawn that is not being reported". */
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
    private fun select(vararg s: BatteryState, mode: EarbudsMode, size: WidgetSizeClass, pills: Int = 4) =
        WidgetSlots.select(s.toList(), now, low, mode, size, pills)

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
        // And with the link down and no reading since, there is nothing at all.
        for (mode in EarbudsMode.entries) {
            assertTrue(build(buds(level = 70, connected = false, linkAgeMin = 120), mode = mode).isEmpty())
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

    @Test fun aStaleDeviceIsLeftOutOfEveryWidgetRatherThanGreyed() {
        val rows = build(
            phone(), other("watch", 71, DeviceKind.WATCH, connected = false, ageMin = 120), other("old", 40, ageMin = 31),
            other("fresh", 55, ageMin = 29),
        )
        assertEquals(listOf("phone", "fresh"), rows.map { it.deviceId })
        assertTrue(rows.none { it.family == DisplayRules.Family.STALE })
    }

    @Test fun aSoleStaleDeviceLeavesNothingToDraw() {
        for (size in WidgetSizeClass.entries) {
            for (mode in EarbudsMode.entries) {
                assertTrue(select(other("watch", 71, DeviceKind.WATCH, connected = false, ageMin = 120), mode = mode, size = size).isEmpty())
            }
        }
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

    // ---- slot budget ------------------------------------------------------------------------------------------------

    @Test fun slotsPerSize() {
        assertEquals(1, WidgetSlots.slots(WidgetSizeClass.ONE))
        assertEquals(1, WidgetSlots.slots(WidgetSizeClass.SMALL))
        assertEquals(2, WidgetSlots.slots(WidgetSizeClass.PAIR))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.ROW))
        assertEquals(2, WidgetSlots.slots(WidgetSizeClass.ROW, rowPills = 2))
        assertEquals(1, WidgetSlots.slots(WidgetSizeClass.ROW, rowPills = 0))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.GRID))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.HERO))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.TALL))
    }

    private val field = arrayOf(phone(80), other("watch", 60, DeviceKind.WATCH), other("pad", 70))

    @Test fun aSplitTrioTakesThreeSlotsAndFreesNothingForOthers() {
        val tall = select(*field, buds(l = 40, r = 45, c = 50), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.TALL)
        assertEquals(listOf("phone", "buds", "buds", "buds"), tall.map { it.deviceId })
        // Combined: one cell for the buds, so the watch fits as well.
        val combined = select(*field, buds(l = 40, r = 45, c = 50), mode = EarbudsMode.COMBINED, size = WidgetSizeClass.TALL)
        assertEquals(listOf("phone", "buds", "watch", "pad"), combined.map { it.deviceId })
    }

    @Test fun reportingPartsDecideTheSlotsTaken() {
        fun ids(l: Int?, r: Int?, c: Int?) =
            select(*field, buds(l = l, r = r, c = c), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.TALL).map { it.deviceId }
        assertEquals(listOf("phone", "buds", "buds", "buds"), ids(40, 45, 50)) // 3 parts: 1 + 3
        assertEquals(listOf("phone", "buds", "buds", "watch"), ids(40, null, 50)) // 2 parts: the freed slot goes to the watch
        assertEquals(listOf("phone", "buds", "watch", "pad"), ids(null, 45, null)) // 1 part (45, lowest): watch and pad fit
        // 0 parts, link fresh: the single device cell (level 70, after the watch).
        assertEquals(listOf("phone", "watch", "buds", "pad"), ids(null, null, null))
    }

    @Test fun aGroupThatDoesNotFitFallsBackToOneCombinedCell() {
        val states = arrayOf(phone(80), buds(l = 40, r = 45, c = 50), other("watch", 60, DeviceKind.WATCH))
        // 2x1 pair: phone, then the trio would need 3 of the 1 left: it falls back to the combined cell.
        val pair = select(*states, mode = EarbudsMode.SPLIT, size = WidgetSizeClass.PAIR)
        assertEquals(listOf("phone", "watch"), pair.map { it.deviceId }) // the pair prefers phone and watch
        val noWatch = select(phone(80), buds(l = 40, r = 45, c = 50), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.PAIR)
        assertEquals(listOf(WidgetPart.WHOLE, WidgetPart.WHOLE), noWatch.map { it.part })
        assertEquals(listOf("phone", "buds"), noWatch.map { it.deviceId })
        // 1x1 and 2x1: one slot, so the trio is the one combined cell.
        for (size in listOf(WidgetSizeClass.ONE, WidgetSizeClass.SMALL)) {
            val one = select(buds(l = 40, r = 45, c = 50), mode = EarbudsMode.SPLIT, size = size)
            assertEquals(listOf(WidgetPart.WHOLE), one.map { it.part })
        }
    }

    @Test fun theFourByOneRowBudgetsByPillCount() {
        val trio = buds(l = 40, r = 45, c = 50)
        // 2 pills: a trio does not fit, a pair does.
        assertEquals(listOf(WidgetPart.WHOLE), select(trio, mode = EarbudsMode.SPLIT, size = WidgetSizeClass.ROW, pills = 2).map { it.part })
        assertEquals(
            listOf(WidgetPart.LEFT, WidgetPart.RIGHT),
            select(buds(l = 40, r = 45), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.ROW, pills = 2).map { it.part },
        )
        // 3 pills: the trio fits exactly; 4 pills: room for one more device after it.
        assertEquals(3, select(trio, other("pad", 70), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.ROW, pills = 3).size)
        assertEquals(
            listOf("buds", "buds", "buds", "pad"),
            select(trio, other("pad", 70), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.ROW, pills = 4).map { it.deviceId },
        )
        // A later, smaller device fills room a trio could not use.
        assertEquals(
            listOf("pad", "buds"),
            select(other("pad", 10), trio.copy(level = 40), mode = EarbudsMode.SPLIT, size = WidgetSizeClass.ROW, pills = 2).map { it.deviceId },
        )
    }

    @Test fun combinedModeBudgetIsOneSlotPerRowAsBefore() {
        val rows = select(*field, buds(l = 40, r = 45, c = 50), other("x", 90), other("y", 95), mode = EarbudsMode.COMBINED, size = WidgetSizeClass.GRID)
        assertEquals(4, rows.size)
        assertEquals("phone", rows.first().deviceId)
    }

    @Test fun staleAndNonReportingThingsAreNotCountedInTheBudget() {
        // Right bud not reporting and a stale watch: phone + left + case + pad all fit in four slots.
        val rows = select(
            phone(80), buds(l = 40, c = 50), other("watch", 60, DeviceKind.WATCH, connected = false, ageMin = 90), other("pad", 70),
            mode = EarbudsMode.SPLIT, size = WidgetSizeClass.TALL,
        )
        assertEquals(listOf("phone", "buds", "buds", "pad"), rows.map { it.deviceId })
        assertEquals(listOf(WidgetPart.WHOLE, WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.WHOLE), rows.map { it.part })
    }
}
