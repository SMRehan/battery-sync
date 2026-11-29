package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared priority order: every class, the 30 minute full window, the host last, ties, drain thresholds, the full-since bookkeeping. */
class DevicePriorityTest {
    private val now = 100_000_000L
    private val min = 60_000L
    private val hour = 3_600_000L

    private fun dev(
        id: String, level: Int, kind: DeviceKind = DeviceKind.CONTROLLER, charge: ChargeState = ChargeState.DISCHARGING,
        connected: Boolean = true, ageMs: Long = 0L, name: String = id,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = charge, connected = connected, timestampMs = now - ageMs,
    )

    private fun phone(level: Int = 50) = dev("phone", level, DeviceKind.PHONE, name = "Pixel 8")

    private fun order(signals: DevicePriority.Signals, vararg s: BatteryState) = DevicePriority.orderStates(s.toList(), now, signals).map { it.deviceId }

    private val fullSince10 = DevicePriority.Signals(fullSinceMs = mapOf("fullpad" to now - 10 * min))

    // ---- the full order -------------------------------------------------------------------------------------------------

    @Test fun everyClassInOrderWithTheHostLast() {
        val states = arrayOf(
            phone(5), // low, but the host: last of all
            dev("gone", 70, connected = false, ageMs = 3 * hour),
            dev("plain", 60),
            dev("chg", 40, charge = ChargeState.CHARGING),
            dev("fast", 80).copy(drainPctPerHour = -25.0, rateAtMs = now),
            dev("low", 9),
            dev("fullpad", 100, charge = ChargeState.FULL),
        )
        assertEquals(listOf("fullpad", "low", "fast", "chg", "plain", "gone", "phone"), order(fullSince10, *states))
        val ranks = states.associate { it.deviceId to DevicePriority.candidateOf(it, now, fullSince10).rank }
        assertEquals(DevicePriority.Rank.JUST_FULL, ranks["fullpad"])
        assertEquals(DevicePriority.Rank.LOW, ranks["low"])
        assertEquals(DevicePriority.Rank.DRAINING_FAST, ranks["fast"])
        assertEquals(DevicePriority.Rank.CHARGING, ranks["chg"])
        assertEquals(DevicePriority.Rank.CONNECTED, ranks["plain"])
        assertEquals(DevicePriority.Rank.NOT_CONNECTED, ranks["gone"])
    }

    @Test fun theHostIsLastEvenBehindNotConnectedDevices() {
        val order = order(DevicePriority.Signals.NONE, phone(60), dev("gone", 70, connected = false, ageMs = 3 * hour), dev("plain", 90))
        assertEquals(listOf("plain", "gone", "phone"), order)
    }

    // ---- the 30 minute full window --------------------------------------------------------------------------------------

    @Test fun theFullWindowIsThirtyMinutesExclusive() {
        fun rank(sinceAgo: Long?): DevicePriority.Rank {
            val signals = DevicePriority.Signals(fullSinceMs = sinceAgo?.let { mapOf("fullpad" to now - it) } ?: emptyMap())
            return DevicePriority.candidateOf(dev("fullpad", 100, charge = ChargeState.FULL), now, signals).rank
        }
        assertEquals(DevicePriority.Rank.JUST_FULL, rank(0))
        assertEquals(DevicePriority.Rank.JUST_FULL, rank(30 * min - 1))
        // At exactly 30 minutes the nudge is over; the charged device is just connected (not charging: it is full).
        assertEquals(DevicePriority.Rank.CONNECTED, rank(30 * min))
        assertEquals(DevicePriority.Rank.CONNECTED, rank(2 * hour))
        // Without a known time it is never "just full".
        assertEquals(DevicePriority.Rank.CONNECTED, rank(null))
    }

    @Test fun onlyAFullDeviceOnItsChargerGetsTheNudge() {
        val signals = DevicePriority.Signals(fullSinceMs = mapOf("pad" to now - min))
        // At 100 % but off the charger: no nudge.
        assertEquals(DevicePriority.Rank.CONNECTED, DevicePriority.candidateOf(dev("pad", 100), now, signals).rank)
        // Not full: charging.
        assertEquals(DevicePriority.Rank.CHARGING, DevicePriority.candidateOf(dev("pad", 90, charge = ChargeState.CHARGING), now, signals).rank)
        assertTrue(DevicePriority.justReachedFull(true, now - min, now))
        assertFalse(DevicePriority.justReachedFull(false, now - min, now))
        assertFalse(DevicePriority.justReachedFull(true, now + min, now)) // a time in the future is not "since"
    }

    // ---- ties -----------------------------------------------------------------------------------------------------------

    @Test fun tiesAreBrokenByLevelThenName() {
        val order = order(DevicePriority.Signals.NONE, dev("b", 50), dev("a", 50), dev("c", 30), dev("z", 70))
        assertEquals(listOf("c", "a", "b", "z"), order)
        // Not connected: newest reading first, then name.
        val stale = order(
            DevicePriority.Signals.NONE,
            dev("old", 10, connected = false, ageMs = 5 * hour), dev("newB", 90, connected = false, ageMs = 2 * hour),
            dev("newA", 80, connected = false, ageMs = 2 * hour),
        )
        assertEquals(listOf("newA", "newB", "old"), stale)
    }

    // ---- drain ----------------------------------------------------------------------------------------------------------

    @Test fun theDrainRateIsReadFromWhateverTheDeviceCarries() {
        // A signed %/h: negative while draining.
        assertEquals(20.0, DevicePriority.drainPctPerHour(dev("a", 50).copy(drainPctPerHour = -20.0, rateAtMs = now), now)!!, 1e-9)
        // Charging or flat: no drain.
        assertNull(DevicePriority.drainPctPerHour(dev("a", 50).copy(drainPctPerHour = 5.0, rateAtMs = now), now))
        // A stale estimate is ignored.
        assertNull(DevicePriority.drainPctPerHour(dev("a", 50).copy(drainPctPerHour = -20.0, rateAtMs = now - RateEstimator.STALE_MS - 1), now))
        // A watch: discharge current over its measured capacity (300 mA of 300 mAh = 100 %/h).
        val watch = dev("watch", 50, DeviceKind.WATCH).copy(currentMa = -30, capacityMah = 300.0)
        assertEquals(10.0, DevicePriority.drainPctPerHour(watch, now)!!, 1e-9)
        assertNull(DevicePriority.drainPctPerHour(dev("x", 50), now))
    }

    @Test fun fastMeansAboveTheDefaultOrAboveTheDevicesOwnBaseline() {
        fun draining(rate: Double) = dev("w", 50, DeviceKind.WATCH).copy(drainPctPerHour = -rate, rateAtMs = now)
        // Default: 12 %/h.
        assertEquals(12.0, DevicePriority.DEFAULT_FAST_PCT_PER_HOUR, 0.0)
        assertFalse(DevicePriority.isFastDrain(draining(12.0), now, null))
        assertTrue(DevicePriority.isFastDrain(draining(12.5), now, null))
        // Own baseline 4 %/h: threshold is max(6, 7) = 7; baseline 10: max(15, 13) = 15.
        assertEquals(7.0, DevicePriority.fastThreshold(4.0), 1e-9)
        assertEquals(15.0, DevicePriority.fastThreshold(10.0), 1e-9)
        assertTrue(DevicePriority.isFastDrain(draining(8.0), now, 4.0))
        assertFalse(DevicePriority.isFastDrain(draining(8.0), now, 10.0))
        // Never while charging.
        assertFalse(DevicePriority.isFastDrain(draining(30.0).copy(chargeState = ChargeState.CHARGING), now, null))
        // A device that carries only a current (no capacity): a plain mA threshold.
        val ma = dev("p", 50, DeviceKind.WATCH).copy(currentMa = -(DevicePriority.FAST_DISCHARGE_MA + 1))
        assertTrue(DevicePriority.isFastDrain(ma, now, null))
        assertFalse(DevicePriority.isFastDrain(ma.copy(currentMa = -100), now, null))
        // An accessory with no rate is never fast.
        assertFalse(DevicePriority.isFastDrain(dev("pad", 50), now, null))
    }

    @Test fun theBaselineIsTheAverageDrainOverSevenDaysOfDischargingReadings() {
        // 8 hours at 5 %/h in 30 minute steps (2.5 points a step, as 5 then 0 alternating would be coarse: use 1 point per 12 min).
        val points = (0..40).map { ReadingPoint(now - 8 * hour + it * 12 * min, 100 - it, charging = false, screenOn = null) }
        assertEquals(5.0, DevicePriority.baselinePctPerHour(points, now)!!, 1e-9)
        // Charging steps and gaps over the 30 minute limit do not count.
        val withCharge = points + ReadingPoint(now - 8 * hour + 41 * 12 * min, 99, charging = true, screenOn = null)
        assertEquals(5.0, DevicePriority.baselinePctPerHour(withCharge, now)!!, 1e-9)
        // Under six hours of data: no baseline. Outside the window: ignored.
        assertNull(DevicePriority.baselinePctPerHour(points.take(20), now))
        assertNull(DevicePriority.baselinePctPerHour(points, now + 8 * 24 * hour))
        assertNull(DevicePriority.baselinePctPerHour(emptyList(), now))
    }

    // ---- when it reached full -----------------------------------------------------------------------------------------------

    @Test fun fullSinceKeepsTheFirstTimeAndForgetsWhenNotFullAnyMore() {
        val t0 = now
        val first = FullSince.next(emptyMap(), setOf("a"), t0)
        assertEquals(mapOf("a" to t0), first)
        // Still full later: unchanged; b newly full.
        val second = FullSince.next(first, setOf("a", "b"), t0 + 10 * min)
        assertEquals(mapOf("a" to t0, "b" to t0 + 10 * min), second)
        // a unplugged: forgotten, so plugging it in and filling it again starts a new window.
        val third = FullSince.next(second, setOf("b"), t0 + 20 * min)
        assertEquals(mapOf("b" to t0 + 10 * min), third)
        assertEquals(t0 + 40 * min, FullSince.next(third, setOf("a"), t0 + 40 * min)["a"])
        // A time after now (a clock set back) restarts.
        assertEquals(t0, FullSince.next(mapOf("a" to t0 + hour), setOf("a"), t0)["a"])
    }

    @Test fun fullIdsAreTheDevicesFullOnTheirCharger() {
        val states = listOf(
            dev("full", 100, charge = ChargeState.FULL), dev("chg", 90, charge = ChargeState.CHARGING),
            dev("at100", 100), dev("gone", 100, charge = ChargeState.FULL, connected = false, ageMs = 3 * hour),
        )
        assertEquals(setOf("full"), FullSince.fullIds(states, now))
    }

    @Test fun theStoredMapRoundTrips() {
        val map = mapOf("AA:BB:CC:DD:EE:FF" to 123L, "macdev:pods|EARBUDS" to 456L)
        assertEquals(map, FullSince.decode(FullSince.encode(map)))
        assertEquals(emptyMap<String, Long>(), FullSince.decode(null))
        assertEquals(emptyMap<String, Long>(), FullSince.decode("not json"))
        assertNotNull(FullSince.encode(emptyMap()))
    }
}
