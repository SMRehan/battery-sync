package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FreshestReadingTest {
    private fun state(level: Int, ts: Long, connected: Boolean = true, charge: ChargeState = ChargeState.DISCHARGING, temp: Float? = null, cap: Double? = null) =
        BatteryState(
            deviceId = "watch", name = "Pixel Watch 2", kind = DeviceKind.WATCH, level = level, chargeState = charge,
            temperatureC = temp, voltageMv = temp?.let { 4000 }, capacityMah = cap, connected = connected, timestampMs = ts,
        )

    @Test fun firstReadingIsStoredAsIs() {
        val s = state(35, 100)
        assertEquals(s, FreshestReading.merge(null, s))
    }

    @Test fun newerBluetoothLevelWinsButKeepsDataLayerExtras() {
        val dl = state(35, 100, temp = 31.5f, cap = 410.0)
        val bt = state(34, 200, charge = ChargeState.UNKNOWN)
        val m = FreshestReading.merge(dl, bt)
        assertEquals(34, m.level)
        assertEquals(200L, m.timestampMs)
        assertEquals(ChargeState.DISCHARGING, m.chargeState)
        assertEquals(31.5f, m.temperatureC)
        assertEquals(4000, m.voltageMv)
        assertEquals(410.0, m.capacityMah)
    }

    @Test fun olderReadingNeverOverwritesNewer() {
        val bt = state(34, 200, charge = ChargeState.UNKNOWN)
        val dl = state(35, 100, temp = 31.5f)
        val m = FreshestReading.merge(bt, dl)
        assertEquals(34, m.level)
        assertEquals(200L, m.timestampMs)
        // The richer fields of the older Data Layer reading still fill the gaps.
        assertEquals(31.5f, m.temperatureC)
        assertEquals(ChargeState.DISCHARGING, m.chargeState)
    }

    @Test fun newerDataLayerReadingWins() {
        val m = FreshestReading.merge(state(34, 200, charge = ChargeState.UNKNOWN), state(33, 300, temp = 30f, charge = ChargeState.CHARGING))
        assertEquals(33, m.level)
        assertEquals(ChargeState.CHARGING, m.chargeState)
        assertEquals(30f, m.temperatureC)
    }

    @Test fun connectionComesFromTheNewerReading() {
        assertEquals(true, FreshestReading.merge(state(35, 100, connected = false), state(34, 200)).connected)
        assertEquals(false, FreshestReading.merge(state(35, 200, connected = false), state(34, 100)).connected)
    }

    @Test fun missingExtrasStayMissing() {
        assertNull(FreshestReading.merge(state(35, 100), state(34, 200)).temperatureC)
    }

    @Test fun aWatchCurrentIsCarriedOnlyWhileItStillDescribesTheFreshReading() {
        val dl = state(35, 100).copy(currentMa = -120)
        val soon = state(34, 100 + 10 * 60_000L)
        assertEquals(-120, FreshestReading.merge(dl, soon).currentMa)
        val late = state(34, 100 + FreshestReading.CURRENT_CARRY_MS + 1)
        assertNull(FreshestReading.merge(dl, late).currentMa)
        // The fresh reading's own current always wins.
        assertEquals(-50, FreshestReading.merge(dl, late.copy(currentMa = -50)).currentMa)
    }
}
