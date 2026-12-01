package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetChargeLineTest {
    private val now = 10_000_000L
    private val ma = DisplayUnits(current = CurrentUnit.MA)
    private val watt = DisplayUnits(current = CurrentUnit.WATT)
    private val pctH = DisplayUnits(current = CurrentUnit.PERCENT_PER_HOUR, capacityMah = 4500.0)

    private fun state(kind: DeviceKind, currentMa: Int?, charge: ChargeState = ChargeState.CHARGING, level: Int = 58, voltageMv: Int? = 4_000,
                      id: String = kind.name.lowercase(), ageMs: Long = 0, drain: Double? = null) = BatteryState(
        deviceId = id, name = id, kind = kind, level = level, chargeState = charge, connected = true,
        timestampMs = now - ageMs, currentMa = currentMa, voltageMv = voltageMv, drainPctPerHour = drain,
    )

    private fun row(s: BatteryState): WidgetRow = WidgetRows.build(listOf(s), now).single()

    @Test fun milliampsBelowAnAmpAmpsFromThere() {
        assertEquals("+410 mA", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 410)), ma))
        assertEquals("+999 mA", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 999)), ma))
        assertEquals("+1.0 A", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1000)), ma))
        assertEquals("+1.2 A", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1234)), ma))
        assertEquals("+12 A", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 12_000)), ma))
    }

    @Test fun wattsWhenTheSettingIsWatts() {
        // 1,150 mA at 4.0 V is 4.6 W.
        assertEquals("+4.6 W", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1150)), watt))
        // No voltage: the nominal 3.85 V.
        assertEquals("+3.9 W", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1000, voltageMv = null)), watt))
        // A trickle that rounds to 0.0 W draws nothing rather than "+0.0 W".
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.PHONE, 5)), watt))
    }

    @Test fun percentPerHourSettingStillShowsTheCurrent() {
        assertEquals("+1.2 A", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1200)), pctH))
    }

    @Test fun shortFormDropsTheSign() {
        assertEquals("1.2 A", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1200)), ma, short = true))
        assertEquals("410 mA", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 410)), ma, short = true))
        assertEquals("4.6 W", WidgetChargeLine.of(row(state(DeviceKind.PHONE, 1150)), watt, short = true))
    }

    @Test fun theWatchGetsALineToo() {
        assertEquals("+410 mA", WidgetChargeLine.of(row(state(DeviceKind.WATCH, 410)), ma))
    }

    @Test fun otherDevicesNeverGetALineEvenWithAnEstimate() {
        for (k in listOf(DeviceKind.EARBUDS, DeviceKind.HEADPHONES, DeviceKind.LAPTOP, DeviceKind.CONTROLLER, DeviceKind.OTHER)) {
            assertNull("$k", WidgetChargeLine.of(row(state(k, 800, drain = 20.0)), ma))
        }
        // A phone or watch without a current: no line, no %/h guess.
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.PHONE, null, drain = 25.0)), ma))
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.WATCH, 0)), ma))
    }

    @Test fun onlyWhileCharging() {
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.PHONE, -566, ChargeState.DISCHARGING)), ma))
        // Full on the charger is not charging.
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.PHONE, 40, ChargeState.FULL, level = 100)), ma))
        // A stale reading is never drawn charging (widgets drop the stale device altogether).
        val stale = state(DeviceKind.WATCH, 400, ageMs = DisplayRules.STALE_AFTER_MS + 60_000)
        assertTrue(WidgetRows.build(listOf(stale), now).none { WidgetChargeLine.of(it, ma) != null })
        // A positive reading on a device that says it is discharging is noise.
        assertNull(WidgetChargeLine.of(row(state(DeviceKind.PHONE, 300, ChargeState.DISCHARGING)), ma))
    }

    @Test fun drawnOnlyOnTheRowAndTheSmallCells() {
        assertTrue(WidgetChargeLine.drawsOn(WidgetSizeClass.ROW))
        assertTrue(WidgetChargeLine.drawsOn(WidgetSizeClass.SMALL))
        for (s in WidgetSizeClass.entries - setOf(WidgetSizeClass.ROW, WidgetSizeClass.SMALL)) assertFalse("$s", WidgetChargeLine.drawsOn(s))
    }
}

class WidgetChipTest {
    @Test fun theHostPhoneHasNoChipEveryOtherPathDoes() {
        assertNull(WidgetSourceFit.chip(ConnectionSource.PhoneItself))
        assertEquals(SourceGlyph.SYNC, WidgetSourceFit.chip(ConnectionSource.WatchApp))
        assertEquals(SourceGlyph.BLUETOOTH, WidgetSourceFit.chip(ConnectionSource.DirectBluetooth))
        assertEquals(SourceGlyph.HOME, WidgetSourceFit.chip(ConnectionSource.HomeAssistantSource))
    }

    @Test fun theChipIsSixteenDpWithATenDpGlyph() {
        assertEquals(16f, WidgetSourceFit.CHIP_DP, 0f)
        assertEquals(10f, WidgetSourceFit.CHIP_GLYPH_DP, 0f)
    }
}
