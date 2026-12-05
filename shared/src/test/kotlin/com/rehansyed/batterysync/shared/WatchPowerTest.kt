package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargeDisplay.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch on its own dock, plugged in and not charging, shows the plug state; charging logic is unchanged. */
class WatchPowerTest {
    private val now = 10_000_000L

    private fun watch(charge: ChargeState, level: Int = 80) = BatteryState(
        deviceId = "watch", name = "Watch", kind = DeviceKind.WATCH, level = level, chargeState = charge, timestampMs = now,
    )

    @Test fun mapsStatusAndPlugged() {
        assertEquals(ChargeState.CHARGING, WatchPower.chargeState(WatchPower.STATUS_CHARGING, true))
        assertEquals(ChargeState.FULL, WatchPower.chargeState(WatchPower.STATUS_FULL, true))
        assertEquals(ChargeState.NOT_CHARGING, WatchPower.chargeState(WatchPower.STATUS_NOT_CHARGING, true))
        assertEquals(ChargeState.DISCHARGING, WatchPower.chargeState(WatchPower.STATUS_NOT_CHARGING, false))
        assertEquals(ChargeState.DISCHARGING, WatchPower.chargeState(3, false))
        // Plugged with an unknown status: on power still means charging, as before.
        assertEquals(ChargeState.CHARGING, WatchPower.chargeState(1, true))
    }

    @Test fun pluggedNotChargingDisplaysPluggedAndIsNotCharging() {
        val s = watch(WatchPower.chargeState(WatchPower.STATUS_NOT_CHARGING, true))
        assertEquals(Kind.PLUGGED, ChargeDisplay.of(s, now))
        assertFalse(s.isCharging)
        assertTrue(WatchPower.onPower(s))
        assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(watch(ChargeState.NOT_CHARGING, 100), now))
        assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(watch(ChargeState.FULL), now))
        assertEquals(Kind.CHARGING, ChargeDisplay.of(watch(ChargeState.CHARGING), now))
    }

    @Test fun onPowerCoversChargingAndHoldingButNotDischarging() {
        assertTrue(WatchPower.onPower(watch(ChargeState.CHARGING)))
        assertTrue(WatchPower.onPower(watch(ChargeState.FULL)))
        assertFalse(WatchPower.onPower(watch(ChargeState.DISCHARGING)))
    }
}
