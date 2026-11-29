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

    @Test fun phoneFirstThenLowestAndNotConnectedIsLeftOut() {
        val rows = WidgetRows.build(
            listOf(
                state("a", "Away", level = 5, connected = false, ageMs = 1_000), // not connected: left out of widgets
                state("b", "High", level = 90),
                state("c", "Low", level = 30),
                phone(80),
            ),
            now,
        )
        assertEquals(listOf("phone", "c", "b"), rows.map { it.deviceId })
    }

    @Test fun lostBudWithAChargingFlagGetsNoRowAndNoCharging() {
        // Left 100, right -1 with right_charging true, case 91: only the left bud is drawn, never as charging.
        val buds = state("buds", "Buds", DeviceKind.EARBUDS, level = 91, left = 100, case = 91).copy(rightCharging = true, leftCharging = true)
        val rows = WidgetRows.build(listOf(buds), now)
        assertEquals(listOf(WidgetPart.LEFT), rows.map { it.part })
        assertEquals(WidgetStatus.NONE, rows.single().status)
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
        // Older than the stale window the device is not drawn at all, so nothing can show as charging.
        assertTrue(WidgetRows.build(listOf(state("x", level = 40, charge = ChargeState.CHARGING, ageMs = 31 * 60_000)), now).isEmpty())
        // A live-enough reading that has begun to age still shows its age.
        val aging = WidgetRows.build(listOf(state("x", level = 40, charge = ChargeState.CHARGING, ageMs = 5 * 60_000)), now).single()
        assertTrue(aging.showsAge)
    }

    @Test fun aDeviceWithNoFreshReadingIsLeftOutNotGreyed() {
        // Not connected and nothing since the link dropped: the app's pages say "not seen", widgets draw nothing.
        assertTrue(WidgetRows.build(listOf(state("w", kind = DeviceKind.WATCH, level = 71, connected = false, ageMs = 7_200_000)), now).isEmpty())
        // Even a recent reading is not drawn while its link is down with no newer reading.
        assertTrue(WidgetRows.build(listOf(state("w", kind = DeviceKind.WATCH, level = 71, connected = false, ageMs = 60_000)), now).isEmpty())
        // Connected but older than the stale window.
        assertTrue(WidgetRows.build(listOf(state("w", level = 71, ageMs = 31 * 60_000)), now).isEmpty())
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
