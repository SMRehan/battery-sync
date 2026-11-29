package com.rehansyed.batterysync.shared

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class HoldDebounceTest {
    private val t0 = 1_000_000L

    @Test fun firstReadingPassesThrough() {
        val d = HoldDebounce()
        assertEquals(ChargeState.NOT_CHARGING, d.accept(ChargeState.NOT_CHARGING, t0))
        assertFalse(d.pending)
    }

    @Test fun otherStatesPassThrough() {
        val d = HoldDebounce()
        assertEquals(ChargeState.DISCHARGING, d.accept(ChargeState.DISCHARGING, t0))
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.CHARGING, t0 + 1_000))
        assertEquals(ChargeState.FULL, d.accept(ChargeState.FULL, t0 + 2_000))
    }

    @Test fun chargingStaysChargingForOneNotChargingReading() {
        val d = HoldDebounce()
        d.accept(ChargeState.CHARGING, t0)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000))
        assertTrue(d.pending)
        // Back to charging: the blip never showed.
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.CHARGING, t0 + 2_000))
        assertFalse(d.pending)
    }

    @Test fun burstOfReadingsCountsOnce() {
        val d = HoldDebounce()
        d.accept(ChargeState.CHARGING, t0)
        d.accept(ChargeState.NOT_CHARGING, t0 + 1_000)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_500))
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 3_000))
    }

    @Test fun twoSeparateReadingsConfirm() {
        val d = HoldDebounce()
        d.accept(ChargeState.CHARGING, t0)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000))
        assertEquals(ChargeState.NOT_CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000 + HoldDebounce.MIN_GAP_MS))
        assertFalse(d.pending)
        // Stays confirmed on the next reading.
        assertEquals(ChargeState.NOT_CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 60_000))
    }

    @Test fun sixtySecondsConfirmWithASingleLaterReading() {
        val d = HoldDebounce()
        d.accept(ChargeState.CHARGING, t0)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000))
        assertEquals(ChargeState.NOT_CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000 + HoldDebounce.CONFIRM_MS))
    }

    @Test fun dischargingStaysUntilConfirmed() {
        val d = HoldDebounce()
        d.accept(ChargeState.DISCHARGING, t0)
        assertEquals(ChargeState.DISCHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 1_000))
    }

    @Test fun chargingInterruptionRestartsTheCount() {
        val d = HoldDebounce()
        d.accept(ChargeState.CHARGING, t0)
        d.accept(ChargeState.NOT_CHARGING, t0 + 1_000)
        d.accept(ChargeState.CHARGING, t0 + 5_000)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.NOT_CHARGING, t0 + 20_000))
        assertTrue(d.pending)
    }

    @Test fun leavingHoldIsImmediate() {
        val d = HoldDebounce()
        d.accept(ChargeState.NOT_CHARGING, t0)
        assertEquals(ChargeState.CHARGING, d.accept(ChargeState.CHARGING, t0 + 1_000))
    }
}
