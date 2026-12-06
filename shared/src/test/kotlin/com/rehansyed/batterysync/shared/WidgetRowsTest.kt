package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetRowsTest {
    private val now = 10_000_000L

    private fun state(
        id: String, name: String = id, kind: DeviceKind = DeviceKind.OTHER, level: Int = 50,
        charge: ChargeState = ChargeState.DISCHARGING, connected: Boolean = true, ageMs: Long = 0,
        left: Int? = null, right: Int? = null, case: Int? = null,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = charge, connected = connected,
        timestampMs = now - ageMs, leftLevel = left, rightLevel = right, caseLevel = case,
    )

    private fun phone(level: Int = 58, charge: ChargeState = ChargeState.DISCHARGING) =
        state("phone", "Pixel 8", DeviceKind.PHONE, level, charge)

    @Test fun phoneFirstThenLowestAndNotConnectedLast() {
        val rows = WidgetRows.build(
            listOf(
                state("a", "Away", level = 5, connected = false, ageMs = 1_000), // not connected: greyed, after the connected ones
                state("b", "High", level = 90),
                state("c", "Low", level = 30),
                phone(80),
            ),
            now,
        )
        assertEquals(listOf("phone", "c", "b", "a"), rows.map { it.deviceId })
        assertEquals(DisplayRules.Family.STALE, rows.last().family)
    }

    private fun buds(l: Int? = null, r: Int? = null, c: Int? = null, level: Int = 50) =
        state("buds", "Buds", DeviceKind.EARBUDS, level = level, left = l, right = r, case = c)

    @Test fun oneBudReportingIsStillOneWholeEarbudsTile() {
        // Left 100, right lost (right_charging true), case 91: one tile at the reporting bud's level, no LEFT row, no bolt for the lost bud.
        val row = WidgetRows.build(listOf(buds(l = 100, c = 91, level = 91).copy(rightCharging = true, leftCharging = true)), now).single()
        assertEquals(WidgetPart.WHOLE, row.part)
        assertEquals(100, row.level)
        assertTrue(row.full)
        assertFalse(row.stripes)
        // A single bud reporting 40 with the device level 70: the bud's level wins over the device's.
        val low = WidgetRows.build(listOf(buds(r = 40, level = 70)), now).single()
        assertEquals(WidgetPart.WHOLE, low.part)
        assertEquals(40, low.level)
        // Nothing per-part: the device level.
        assertEquals(70, WidgetRows.build(listOf(buds(level = 70)), now).single().level)
    }

    @Test fun theShownBudsOwnFlagDecidesChargingOnTheCombinedTile() {
        // The lower bud (right, 58) is the one shown: its flag counts, the other bud's does not.
        val lowerCharging = WidgetRows.build(listOf(buds(l = 64, r = 58).copy(rightCharging = true)), now).single()
        assertEquals(WidgetPart.WHOLE, lowerCharging.part)
        assertEquals(58, lowerCharging.level)
        assertTrue(lowerCharging.stripes)
        assertEquals(WidgetStatus.CHARGING, lowerCharging.status)
        assertFalse(WidgetRows.build(listOf(buds(l = 64, r = 58).copy(leftCharging = true)), now).single().stripes)
        assertFalse(WidgetRows.build(listOf(buds(l = 64, r = 58)), now).single().stripes)
        // Far apart levels are still one tile, at the lower level.
        val apart = WidgetRows.build(listOf(buds(l = 100, r = 40, c = 80)), now).single()
        assertEquals(40, apart.level)
        assertEquals(WidgetPart.WHOLE, apart.part)
    }

    @Test fun budsAtTheSameLevelAreOneTile() {
        val row = WidgetRows.build(listOf(buds(l = 60, r = 60, c = 55).copy(leftCharging = true)), now).single()
        assertEquals(WidgetPart.WHOLE, row.part)
        assertEquals(60, row.level)
        assertEquals(55, row.case) // kept for the description
        assertTrue("either bud's flag counts at the same level", row.stripes)
    }

    @Test fun aLowCaseBelowTheBudsIsTheShownPart() {
        val rows = WidgetRows.build(listOf(buds(l = 60, r = 70, c = 12).copy(caseCharging = true, leftCharging = true)), now)
        val row = rows.single()
        assertEquals(WidgetPart.CASE, row.part)
        assertEquals(12, row.level)
        // The case's own flag: striped (charging), not the buds'.
        assertTrue(row.stripes)
        val idle = WidgetRows.build(listOf(buds(l = 60, r = 70, c = 12)), now).single()
        assertEquals(WidgetPart.CASE, idle.part)
        assertEquals(DisplayRules.Family.LOW, idle.family)
        assertEquals(WidgetStatus.LOW, idle.status)
        assertEquals(StateBadge.LOW, StateBadges.of(idle))
        assertFalse(idle.stripes)
    }

    @Test fun aLowBudAndALowCaseShowTheLowerOne() {
        assertEquals(WidgetPart.WHOLE, WidgetRows.build(listOf(buds(l = 8, r = 40, c = 12)), now).single().part)
        assertEquals(8, WidgetRows.build(listOf(buds(l = 8, r = 40, c = 12)), now).single().level)
        val case = WidgetRows.build(listOf(buds(l = 14, r = 40, c = 9)), now).single()
        assertEquals(WidgetPart.CASE, case.part)
        assertEquals(9, case.level)
        // A tie goes to the buds.
        assertEquals(WidgetPart.WHOLE, WidgetRows.build(listOf(buds(l = 10, r = 40, c = 10)), now).single().part)
    }

    @Test fun aCaseLowerThanTheBudsButNotLowNeverDisplacesThem() {
        val row = WidgetRows.build(listOf(buds(l = 60, r = 70, c = 30)), now).single()
        assertEquals(WidgetPart.WHOLE, row.part)
        assertEquals(60, row.level)
        assertEquals(30, row.case)
        assertFalse(row.family == DisplayRules.Family.LOW)
    }

    @Test fun staleNeverDrawsCharging() {
        val live = WidgetRows.build(listOf(state("x", level = 40, charge = ChargeState.CHARGING)), now).single()
        assertEquals(WidgetStatus.CHARGING, live.status)
        // Older than the stale window the device is greyed with its age, so nothing can show as charging.
        val stale = WidgetRows.build(listOf(state("x", level = 40, charge = ChargeState.CHARGING, ageMs = 31 * 60_000)), now).single()
        assertEquals(WidgetStatus.NOT_CONNECTED, stale.status)
        assertEquals(DisplayRules.Family.STALE, stale.family)
        assertFalse(stale.stripes)
        // A live-enough reading that has begun to age still shows its age.
        val aging = WidgetRows.build(listOf(state("x", level = 40, charge = ChargeState.CHARGING, ageMs = 5 * 60_000)), now).single()
        assertTrue(aging.showsAge)
    }

    @Test fun aDeviceWithNoFreshReadingIsGreyedWithItsAge() {
        // Not connected and nothing since the link dropped: a greyed row with its age, never missing.
        val away = WidgetRows.build(listOf(state("w", kind = DeviceKind.WATCH, level = 71, connected = false, ageMs = 7_200_000)), now).single()
        assertEquals(DisplayRules.Family.STALE, away.family)
        assertEquals(WidgetStatus.NOT_CONNECTED, away.status)
        assertEquals(7_200_000L, away.ageMs)
        // Even a recent reading is greyed while its link is down with no newer reading.
        assertEquals(WidgetStatus.NOT_CONNECTED, WidgetRows.build(listOf(state("w", kind = DeviceKind.WATCH, level = 71, connected = false, ageMs = 60_000)), now).single().status)
        // Connected but older than the stale window.
        assertEquals(WidgetStatus.NOT_CONNECTED, WidgetRows.build(listOf(state("w", level = 71, ageMs = 31 * 60_000)), now).single().status)
        // No devices at all: no rows.
        assertTrue(WidgetRows.build(emptyList(), now).isEmpty())
    }

    @Test fun staleAndConnectedOrderConnectedFirstAndNoneIsLost() {
        val rows = WidgetRows.build(
            listOf(state("old", level = 10, ageMs = 3 * 3_600_000L), state("fresh", level = 90), state("gone", level = 5, connected = false, ageMs = 60_000)),
            now,
        )
        assertEquals("fresh", rows.first().deviceId)
        assertEquals(setOf("old", "gone"), rows.drop(1).map { it.deviceId }.toSet())
        assertTrue(rows.drop(1).all { it.family == DisplayRules.Family.STALE && it.showsAge })
    }

    @Test fun eachEarbudsPartRowUsesItsOwnState() {
        // L charging 60, R full 100, case critical 8 (not charging): the case is its own red LOW row, never charging.
        val buds = state("buds", "Buds", DeviceKind.EARBUDS, level = 60, left = 60, right = 100, case = 8)
            .copy(leftCharging = true, rightCharging = true, caseCharging = false, partsAtMs = now)
        val rows = WidgetRows.build(listOf(buds), now, earbuds = EarbudsMode.SPLIT).associateBy { it.part }
        val case = rows.getValue(WidgetPart.CASE)
        assertEquals(WidgetStatus.LOW, case.status)
        assertEquals(DisplayRules.Family.LOW, case.family)
        assertFalse(case.stripes)
        assertFalse(case.full)
        assertEquals(WidgetStatus.CHARGING, rows.getValue(WidgetPart.LEFT).status)
        assertTrue(rows.getValue(WidgetPart.LEFT).stripes)
        val right = rows.getValue(WidgetPart.RIGHT)
        assertEquals(WidgetStatus.CHARGING, right.status)
        assertTrue(right.full)
        assertFalse(right.stripes)
        // A case with no flag of its own and a device that is not charging stays plain too.
        val noFlag = WidgetRows.build(listOf(buds.copy(caseCharging = null)), now, earbuds = EarbudsMode.SPLIT).single { it.part == WidgetPart.CASE }
        assertEquals(WidgetStatus.LOW, noFlag.status)
    }

    @Test fun lowBadgeAndFamilyOnlyWhenNotCharging() {
        val low = WidgetRows.build(listOf(phone(9)), now).single()
        assertEquals(WidgetStatus.LOW, low.status)
        val charging = WidgetRows.build(listOf(phone(9, ChargeState.CHARGING)), now).single()
        assertEquals(WidgetStatus.CHARGING, charging.status)
        assertEquals(DisplayRules.Family.SELF, charging.family)
    }

    @Test fun devicesWithoutALevelAreSkipped() {
        val rows = WidgetRows.build(listOf(state("n", level = -1), phone()), now)
        assertEquals(listOf("phone"), rows.map { it.deviceId })
    }
}
