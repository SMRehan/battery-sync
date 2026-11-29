package com.rehansyed.batterysync.monitor

import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.NotifLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification's model (HANDOVER §6 "Round 4 layout"): the phone's stats as head text, the device cells in place of the table. */
class NotificationModelTest {
    private val now = 10_000_000_000L

    private fun dev(id: String, level: Int, kind: DeviceKind = DeviceKind.OTHER) =
        BatteryState(deviceId = id, name = id, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = now)

    private val phone = BatteryState(
        deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 82, chargeState = ChargeState.DISCHARGING,
        currentMa = -412, temperatureC = 31.4f, healthPct = 87f, timestampMs = now,
    )

    private fun model(devices: List<BatteryState>, scale: Float = 1f) =
        Notifications.model(phone, devices, null, null, now, layout = NotifLayout.forFontScale(scale))

    @Test fun theHeadTextIsThePhonesStatsAndTheDeviceCellsReplaceTheTable() {
        val m = model(listOf(dev("a", 40), dev("b", 50, DeviceKind.WATCH), dev("c", 60), dev("d", 70)))
        assertEquals("31.4 °C · −412 mA · health 87%", m.stats)
        assertEquals(4, m.cells.cells.size)
        assertEquals(2, m.cells.columns)
        // The header and collapsed line count connected devices.
        assertEquals("4 devices", m.collapsedText)
        // The shared priority (DevicePriority): the watch is an ordinary connected device, so the lowest level comes first.
        assertEquals("a", m.cells.cells.first().deviceId)
    }

    @Test fun largeTextTrimsTheStatsAndTheCells() {
        val devices = (1..5).map { dev("d$it", 10 + it * 10) }
        val mid = model(devices, 1.2f)
        assertEquals("31.4 °C · −412 mA · health 87%", mid.stats)
        assertEquals(2, mid.cells.columns)
        // From 1.3 one full-width column of three rows: two cells and "+3 more".
        val one = model(devices, 1.3f)
        assertEquals(1, one.cells.columns)
        assertEquals(2, one.cells.cells.size)
        assertEquals("+3 more", one.cells.more?.text)
        val big = model(devices, 2.0f)
        assertEquals("31.4 °C · health 87%", big.stats)
        assertEquals(1, big.cells.columns)
        assertEquals(2, big.cells.cells.size)
        assertEquals("+3 more", big.cells.more?.text)
    }

    @Test fun noDevicesIsAnEmptyGrid() {
        val m = model(emptyList())
        assertTrue(m.cells.isEmpty)
        assertEquals("No other devices yet", m.collapsedText)
    }

    @Test fun theSmallIconIsThePlugAtOneHundredOnTheChargerAndTheBoltBelow() {
        fun state(p: BatteryState) = Notifications.model(p, emptyList(), null, null, now, layout = NotifLayout.forFontScale(1f)).phoneState
        assertEquals(PhoneState.NORMAL, state(phone))
        assertEquals(PhoneState.CHARGING, state(phone.copy(chargeState = ChargeState.CHARGING)))
        assertEquals(PhoneState.CHARGING, state(phone.copy(level = 99, chargeState = ChargeState.CHARGING)))
        assertEquals(PhoneState.FULL, state(phone.copy(level = 100, chargeState = ChargeState.CHARGING)))
        assertEquals(PhoneState.FULL, state(phone.copy(level = 100, chargeState = ChargeState.FULL)))
        assertEquals(PhoneState.NORMAL, state(phone.copy(level = 100, chargeState = ChargeState.DISCHARGING)))
        // One icon per state, so it only swaps when the state changes.
        assertEquals(PhoneState.values().size, PhoneState.values().map { smallIconFor(it) }.toSet().size)
        assertEquals(R.drawable.ic_stat_phone_full, smallIconFor(PhoneState.FULL))
        assertEquals(R.drawable.ic_stat_phone_charging, smallIconFor(PhoneState.CHARGING))
    }
}
