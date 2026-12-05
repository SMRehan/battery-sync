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

    @Test fun lostBudWithAChargingFlagGetsNoRowAndNoCharging() {
        // Left 100, right -1 with right_charging true, case 91: only the left bud is drawn, not the lost bud.
        val buds = state("buds", "Buds", DeviceKind.EARBUDS, level = 91, left = 100, case = 91).copy(rightCharging = true, leftCharging = true)
        val rows = WidgetRows.build(listOf(buds), now)
        assertEquals(listOf(WidgetPart.LEFT), rows.map { it.part })
        // The left bud is full on its charger by its own flag; the lost right bud has no row.
        assertEquals(WidgetStatus.CHARGING, rows.single().status)
        assertTrue(rows.single().full)
        assertFalse(rows.single().stripes)
        assertEquals(100, rows.single().level)
    }

    @Test fun budsMergeToTheLowerLevelWithinTheGap() {
        val rows = WidgetRows.build(
            listOf(state("buds", "Buds", DeviceKind.EARBUDS, left = 64, right = 58, case = 41)), now,
        )
        assertEquals(1, rows.size)
        assertEquals(58, rows[0].level)
        assertEquals(WidgetPart.WHOLE, rows[0].part)
        assertEquals(41, rows[0].case) // kept for the description, but no separate case row
    }

    @Test fun budsSplitWhenFarApart() {
        val rows = WidgetRows.build(
            listOf(state("buds", "Buds", DeviceKind.EARBUDS, left = 100, right = 12, case = 80)), now,
        )
        assertEquals(listOf(WidgetPart.RIGHT, WidgetPart.LEFT), rows.map { it.part }) // lowest first
        assertEquals(listOf(12, 100), rows.map { it.level })
    }

    @Test fun caseShowsOnlyWhenLow() {
        val ok = WidgetRows.build(listOf(state("buds", kind = DeviceKind.EARBUDS, left = 60, right = 60, case = 16)), now)
        assertFalse(ok.any { it.part == WidgetPart.CASE })
        val low = WidgetRows.build(listOf(state("buds", kind = DeviceKind.EARBUDS, left = 60, right = 60, case = 15)), now)
        val case = low.single { it.part == WidgetPart.CASE }
        assertEquals(15, case.level)
        assertEquals(DisplayRules.Family.LOW, case.family)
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
        val rows = WidgetRows.build(listOf(buds), now).associateBy { it.part }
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
        val noFlag = WidgetRows.build(listOf(buds.copy(caseCharging = null)), now).single { it.part == WidgetPart.CASE }
        assertEquals(WidgetStatus.LOW, noFlag.status)
    }

    @Test fun lowBadgeAndFamilyOnlyWhenNotCharging() {
        val low = WidgetRows.build(listOf(phone(9)), now).single()
        assertEquals(WidgetStatus.LOW, low.status)
        val charging = WidgetRows.build(listOf(phone(9, ChargeState.CHARGING)), now).single()
        assertEquals(WidgetStatus.CHARGING, charging.status)
        assertEquals(DisplayRules.Family.PHONE, charging.family)
    }

    @Test fun devicesWithoutALevelAreSkipped() {
        val rows = WidgetRows.build(listOf(state("n", level = -1), phone()), now)
        assertEquals(listOf("phone"), rows.map { it.deviceId })
    }
}
