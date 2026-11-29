package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingFillTest {
    private val now = 10 * 3_600_000L
    private fun s(level: Int, charge: ChargeState = ChargeState.CHARGING, ageMin: Long = 0, connected: Boolean = true) =
        BatteryState(deviceId = "p", name = "p", kind = DeviceKind.PHONE, level = level,
            chargeState = charge, connected = connected, timestampMs = now - ageMin * 60_000)

    @Test fun showsOnlyWhileTheLevelIsRising() {
        assertTrue(ChargingFill.shows(s(82), now))
        assertTrue(ChargingFill.shows(s(99), now))
        assertFalse("flat at 100 %", ChargingFill.shows(s(100), now))
        assertFalse("discharging", ChargingFill.shows(s(50, ChargeState.DISCHARGING), now))
        assertFalse("holding is flat", ChargingFill.shows(s(80, ChargeState.NOT_CHARGING), now))
    }

    @Test fun neverDrawnUnlessLive() {
        assertFalse(ChargingFill.shows(s(60, ageMin = 31), now))
        assertFalse(ChargingFill.shows(s(60, connected = false), now))
        assertFalse(ChargingFill.shows(charging = true, level = 60, live = false))
        assertTrue(ChargingFill.shows(charging = true, level = 60))
    }

    @Test fun tileIsHalfFillHalfStripeAndRepeats() {
        val n = 36
        for (y in 0 until n) {
            val stripes = (0 until n).count { ChargingFill.isStripe(it, y, n) }
            assertEquals("every row is half stripe", n / 2, stripes)
        }
        // Seamless: shifting a whole tile in x or y changes nothing; diagonals are constant along x - y.
        assertEquals(ChargingFill.isStripe(5, 2, n), ChargingFill.isStripe(5 + n, 2 + 2 * n, n))
        assertEquals(ChargingFill.isStripe(5, 2, n), ChargingFill.isStripe(6, 3, n))
        assertFalse(ChargingFill.isStripe(0, 0, n))
        assertTrue(ChargingFill.isStripe(n / 2, 0, n))
    }

    @Test fun tileSizeFollowsDensity() {
        assertEquals(36, ChargingFill.tilePx(3f))
        assertEquals(30, ChargingFill.tilePx(2.5f))
        assertEquals(12, ChargingFill.tilePx(1f))
        assertEquals(0, ChargingFill.tilePx(2.625f) % 2)
    }

    @Test fun driftIsOneDpPerSecondAndWraps() {
        assertEquals(0f, ChargingFill.driftDp(0), 0f)
        assertEquals(3f, ChargingFill.driftDp(3_000), 0.001f)
        assertEquals(1f, ChargingFill.driftDp(13_000), 0.001f)
        assertEquals(0f, ChargingFill.driftDp(-5), 0f)
    }
}
