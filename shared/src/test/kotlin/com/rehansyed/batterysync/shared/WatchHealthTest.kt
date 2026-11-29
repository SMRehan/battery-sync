package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchHealthTest {
    private fun charge(from: Int, to: Int, uah: Long, t: Long = 1) = WatchChargeSample(from, to, 100_000, 100_000 + uah, t)

    @Test fun capacityFromChargeCounter() {
        // 20 → 100 % (80 points) added 245 mAh ⇒ 306 mAh at 100 %.
        assertEquals(306.25, charge(20, 100, 245_000).capacityMah, 0.01)
    }

    @Test fun shortChargesAndGlitchesAreIgnored() {
        assertFalse(WatchHealth.usable(charge(50, 100, 150_000))) // 50 points < 60
        assertTrue(WatchHealth.usable(charge(40, 100, 180_000)))
        assertFalse(WatchHealth.usable(WatchChargeSample(20, 100, 500_000, 400_000, 1))) // counter went backwards
        assertFalse(WatchHealth.usable(charge(20, 100, 800_000_000))) // 1 Ah per % — a reset
    }

    @Test fun needsTwoUsableCharges() {
        assertNull(WatchHealth.estimate(listOf(charge(10, 100, 275_000)), 306.0))
        assertNull(WatchHealth.estimate(listOf(charge(10, 100, 275_000), charge(50, 100, 150_000)), 306.0))
    }

    @Test fun healthIsCapacityOverDesign() {
        val e = WatchHealth.estimate(listOf(charge(10, 100, 270_000, 1), charge(20, 100, 240_000, 2)), 306.0)!!
        assertEquals(2, e.samples)
        assertEquals(300.0, e.capacityMah, 0.01)
        assertEquals(98.04, e.healthPct!!, 0.01)
    }

    @Test fun noDesignCapacityGivesCapacityOnly() {
        val e = WatchHealth.estimate(listOf(charge(10, 100, 270_000, 1), charge(20, 100, 240_000, 2)), null)!!
        assertEquals(300.0, e.capacityMah, 0.01)
        assertNull(e.healthPct)
    }

    @Test fun averagesTheLastFive() {
        val samples = (1..7).map { charge(0, 100, 200_000L + it * 10_000L, it.toLong()) }
        val e = WatchHealth.estimate(samples, 400.0)!!
        assertEquals(5, e.samples)
        assertEquals((3..7).map { 200.0 + it * 10 }.average(), e.capacityMah, 0.01)
    }

    @Test fun protocolCarriesCapacity() {
        val s = BatteryState(deviceId = "watch", name = "W", kind = DeviceKind.WATCH, level = 50,
            chargeState = ChargeState.DISCHARGING, timestampMs = 1, capacityMah = 301.5, capacitySamples = 3)
        assertEquals(s, Protocol.decodeState(Protocol.encode(s)))
    }
}
