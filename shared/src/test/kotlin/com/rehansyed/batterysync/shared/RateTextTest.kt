package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RateTextTest {
    private val now = 1_000_000_000L
    private val ma = DisplayUnits(current = CurrentUnit.MA)
    private val watt = DisplayUnits(current = CurrentUnit.WATT)
    private val pct = DisplayUnits(current = CurrentUnit.PERCENT_PER_HOUR, capacityMah = 4000.0)

    private fun state(
        kind: DeviceKind = DeviceKind.EARBUDS, id: String = "AA:BB", current: Int? = null, volt: Int? = null, rate: Double? = null,
        estimated: Boolean = true, rateAt: Long? = now, ts: Long = now, connected: Boolean = true, cap: Double? = null,
    ) = BatteryState(
        deviceId = id, name = "x", kind = kind, level = 50, chargeState = ChargeState.DISCHARGING, currentMa = current, voltageMv = volt,
        drainPctPerHour = rate, rateEstimated = estimated, rateAtMs = rateAt, timestampMs = ts, connected = connected, capacityMah = cap,
    )

    @Test fun realCurrentInMilliamps() {
        assertEquals("−566 mA", RateText.of(state(DeviceKind.WATCH, "watch", current = -566), ma, now))
        assertEquals("+1,450 mA", RateText.of(state(DeviceKind.WATCH, "watch", current = 1450), ma, now))
    }

    @Test fun realCurrentInWatts() {
        assertEquals("+7.2 W", RateText.of(state(DeviceKind.LAPTOP, "mac:1", current = 1800, volt = 4000), watt, now))
        assertEquals("−2.2 W", RateText.of(state(DeviceKind.WATCH, "watch", current = -566, volt = 3850), watt, now))
    }

    @Test fun percentPerHourUsesTheDevicesOwnCapacityNotThePhones() {
        // The watch has no capacity: falls back to mA instead of dividing by the phone's.
        assertEquals("−566 mA", RateText.of(state(DeviceKind.WATCH, "watch", current = -566), pct, now))
        assertEquals("−17 %/h", RateText.of(state(DeviceKind.WATCH, "watch", current = -566, cap = 3300.0), pct, now))
        // The phone uses the capacity in the units.
        assertEquals("−14 %/h", RateText.of(state(DeviceKind.PHONE, "phone", current = -566), pct, now))
    }

    @Test fun estimateIsMarked() {
        assertEquals("≈ −4 %/h", RateText.of(state(rate = -4.2), ma, now))
        assertEquals("≈ +12 %/h", RateText.of(state(rate = 11.6), ma, now))
        assertEquals("≈ −0.4 %/h", RateText.of(state(rate = -0.4), ma, now))
        assertTrue(RateText.isEstimate(state(rate = -4.2), ma, now))
    }

    @Test fun measuredPercentRateHasNoApprox() {
        assertEquals("−3 %/h", RateText.of(state(rate = -3.0, estimated = false), ma, now))
    }

    @Test fun realBeatsEstimate() {
        val s = state(DeviceKind.WATCH, "watch", current = -300, rate = -4.0)
        assertEquals("−300 mA", RateText.of(s, ma, now))
        assertFalse(RateText.isEstimate(s, ma, now))
    }

    @Test fun unknownOrZeroIsNull() {
        assertNull(RateText.of(state(), ma, now))
        assertNull(RateText.of(state(current = 0), ma, now))
        assertNull(RateText.of(state(rate = 0.0), ma, now))
        assertNull(RateText.of(state(rate = 0.04), ma, now))
        // 3 mA is 0.0 W.
        assertNull(RateText.of(state(current = 3, volt = 3850), watt, now))
    }

    @Test fun estimateGoesStaleAfterTwoHours() {
        assertEquals("≈ −4 %/h", RateText.of(state(rate = -4.0, rateAt = now - RateEstimator.STALE_MS), ma, now))
        assertNull(RateText.of(state(rate = -4.0, rateAt = now - RateEstimator.STALE_MS - 1), ma, now))
        // Without rateAtMs the reading's own time counts.
        assertNull(RateText.of(state(rate = -4.0, rateAt = null, ts = now - 3 * 3_600_000L), ma, now))
    }

    @Test fun realCurrentGoesStale() {
        assertEquals("−100 mA", RateText.of(state(DeviceKind.WATCH, "watch", current = -100, ts = now - RateText.REAL_MAX_AGE_MS), ma, now))
        assertNull(RateText.of(state(DeviceKind.WATCH, "watch", current = -100, ts = now - RateText.REAL_MAX_AGE_MS - 1), ma, now))
        assertNull(RateText.of(state(DeviceKind.WATCH, "watch", current = -100, connected = false), ma, now))
    }

    @Test fun homeAssistantUnavailableShowsNothingButAnotherDisconnectedDeviceKeepsItsFreshEstimate() {
        assertNull(RateText.of(state(id = "ha:sensor.x", rate = -4.0, connected = false), ma, now))
        assertEquals("≈ −4 %/h", RateText.of(state(id = "ha:sensor.x", rate = -4.0), ma, now))
        assertEquals("≈ +20 %/h", RateText.of(state(rate = 20.0, connected = false), ma, now))
    }

    @Test fun percentPerHourRounding() {
        assertEquals("≈ −1 %/h", RateText.percentPerHour(-1.0))
        assertEquals("≈ −0.9 %/h", RateText.percentPerHour(-0.94))
        assertNull(RateText.percentPerHour(0.0))
    }

    @Test fun rateFieldsRoundTripAndOldJsonDecodes() {
        val s = state(rate = -3.5)
        val back = Protocol.decodeState(Protocol.encode(s))!!
        assertEquals(-3.5, back.drainPctPerHour!!, 0.0)
        assertEquals(now, back.rateAtMs)
        // A payload from a build without the fields.
        val old = Protocol.decodeState("""{"deviceId":"a","name":"b","kind":"EARBUDS","level":5,"chargeState":"DISCHARGING","timestampMs":1}""".encodeToByteArray())!!
        assertNull(old.drainPctPerHour)
        assertTrue(old.rateEstimated)
    }
}
