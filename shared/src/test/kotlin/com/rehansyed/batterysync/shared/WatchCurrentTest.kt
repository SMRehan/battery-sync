package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchCurrentTest {
    @Test fun documentedConventionIsMicroampsPositiveWhileCharging() {
        assertEquals(500, WatchCurrent.toMa(500_000, ChargeState.CHARGING, null))
        assertEquals(-120, WatchCurrent.toMa(-120_000, ChargeState.DISCHARGING, null))
    }

    @Test fun zeroAndUnsupportedMeanUnknown() {
        assertNull(WatchCurrent.toMa(0, ChargeState.DISCHARGING, null))
        assertNull(WatchCurrent.toMa(Long.MIN_VALUE, ChargeState.DISCHARGING, null))
        assertNull(WatchCurrent.toMa(null, ChargeState.CHARGING, null))
        // Under 1 mA rounds to zero: unknown rather than "0 mA".
        assertNull(WatchCurrent.toMa(400, ChargeState.DISCHARGING, null))
    }

    @Test fun discharging_neverReadsAsPositiveBeforeCalibration() {
        assertEquals(-120, WatchCurrent.toMa(120_000, ChargeState.DISCHARGING, null))
    }

    @Test fun learnedCalibrationIsApplied() {
        // A watch that reports mA with the sign flipped: raw +85 mA while discharging.
        val raws = List(6) { 85L + it }
        val cal = CurrentCalibration.calibrate(raws, charging = false)!!
        assertEquals(1000, cal.multiplierToMicroAmps)
        assertTrue(cal.invertSign)
        assertEquals(-90, WatchCurrent.toMa(90, ChargeState.DISCHARGING, cal))
        assertEquals(300, WatchCurrent.toMa(-300, ChargeState.CHARGING, cal))
    }

    @Test fun onlyAKnownDirectionTeaches() {
        assertTrue(WatchCurrent.teaches(ChargeState.CHARGING))
        assertTrue(WatchCurrent.teaches(ChargeState.DISCHARGING))
        assertFalse(WatchCurrent.teaches(ChargeState.FULL))
        assertFalse(WatchCurrent.teaches(ChargeState.UNKNOWN))
    }
}
