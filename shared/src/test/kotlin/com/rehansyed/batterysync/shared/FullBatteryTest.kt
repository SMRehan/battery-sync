package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullBatteryTest {
    private val h = 3_600_000L
    private val day = 24 * h

    private fun totals(
        total: Double = 100.0, on: Double = 40.0, off: Double = 60.0, discharge: Long = 10 * h, onDischarge: Long = 2 * h,
        hasScreen: Boolean = true,
    ) = DrainTotals(total, on, off, discharge, onDischarge, onDischarge, hasScreen)

    @Test fun hoursAreHundredOverRate() {
        // on: 40 pts in 2 h = 20 %/h = 5 h; off: 60 pts in 8 h = 7.5 %/h = 13 h 20 min; mix: 10 %/h = 10 h
        val f = FullBatteryMath.of(totals(), 7 * day, 63)
        assertEquals(false, f.learning)
        assertEquals("5 h 0 min", f.screenOn!!.durationText)
        assertEquals("20.0% per hour", f.screenOn!!.rateText)
        assertEquals("13 h 20 min", f.screenOff!!.durationText)
        assertEquals("7.5% per hour", f.screenOff!!.rateText)
        assertEquals("10 h 0 min", f.mix!!.durationText)
        assertEquals("63 sessions", f.mixSub)
        assertEquals("your last 7 days", f.basis)
        assertEquals("20.0% per hour", f.screenOnSub)
    }

    @Test fun learningUnderThreeDays() {
        val f = FullBatteryMath.of(totals(), 3 * day - 1, 5)
        assertTrue(f.learning)
        assertNull(f.screenOn); assertNull(f.screenOff); assertNull(f.mix)
        assertEquals("Ready after 3 days of use", f.mixSub)
        assertEquals("Ready after 3 days of use", f.screenOnSub)
        assertEquals("Ready after 3 days of use", f.screenOffSub)
        // The heading carries no "after 3 days" claim; only the tiles do.
        assertNull(f.basis)
    }

    @Test fun threeDaysIsEnough() {
        assertEquals(false, FullBatteryMath.of(totals(), 3 * day, 5).learning)
    }

    @Test fun noScreenDataIsLearning() {
        val f = FullBatteryMath.of(totals(hasScreen = false), 7 * day, 5)
        assertTrue(f.learning)
        assertNull(f.mix)
    }

    @Test fun thinStateIsNullOthersStay() {
        // 5 min of screen-on discharge: that tile is null, the others stay.
        val f = FullBatteryMath.of(totals(onDischarge = 5 * 60_000L), 7 * day, 3)
        assertNull(f.screenOn)
        assertNotNull(f.screenOff)
        assertNotNull(f.mix)
    }

    @Test fun noDrainIsNull() {
        val f = FullBatteryMath.of(totals(total = 0.0, on = 0.0, off = 0.0), 7 * day, 0)
        assertNull(f.screenOn); assertNull(f.screenOff); assertNull(f.mix)
        assertEquals(false, f.learning)
    }

    @Test fun oneSession() {
        assertEquals("1 session", FullBatteryMath.of(totals(), 7 * day, 1).mixSub)
    }
}
