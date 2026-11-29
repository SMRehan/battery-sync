package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietHoursTest {
    private fun m(h: Int, min: Int = 0) = h * 60 + min

    @Test fun windowWrapsPastMidnight() {
        assertTrue(QuietHours.isQuiet(m(23), m(23), m(7)))
        assertTrue(QuietHours.isQuiet(m(2, 30), m(23), m(7)))
        assertTrue(QuietHours.isQuiet(m(6, 59), m(23), m(7)))
        assertFalse(QuietHours.isQuiet(m(7), m(23), m(7)))
        assertFalse(QuietHours.isQuiet(m(12), m(23), m(7)))
        assertFalse(QuietHours.isQuiet(m(22, 59), m(23), m(7)))
    }

    @Test fun windowWithinOneDay() {
        assertTrue(QuietHours.isQuiet(m(13), m(13), m(15)))
        assertFalse(QuietHours.isQuiet(m(15), m(13), m(15)))
        assertFalse(QuietHours.isQuiet(m(12, 59), m(13), m(15)))
    }

    @Test fun equalHoursMeanNoWindow() {
        assertFalse(QuietHours.isQuiet(m(0), m(7), m(7)))
        assertFalse(QuietHours.isQuiet(m(7), m(7), m(7)))
    }

    @Test fun onlyAlarmAndHeatAreMuted() {
        assertTrue(QuietHours.mutes("alarm", m(1), m(23), m(7)))
        assertTrue(QuietHours.mutes("heat", m(1), m(23), m(7)))
        assertFalse(QuietHours.mutes("low", m(1), m(23), m(7)))
        assertFalse(QuietHours.mutes("drain", m(1), m(23), m(7)))
        assertFalse(QuietHours.mutes("alarm", m(12), m(23), m(7)))
        assertFalse(QuietHours.mutes("alarm", m(1), m(23), m(7), enabled = false))
    }

    @Test fun label() = assertEquals("Quiet 23:00–07:00", QuietHours.label(m(23), m(7)))

    @Test fun accessoryLowFiresOncePerDischarge() {
        assertTrue(AccessoryLow.shouldFire(20, connected = true, charging = false, threshold = 20, armed = true))
        assertFalse(AccessoryLow.shouldFire(20, true, false, 20, armed = false))
        assertFalse(AccessoryLow.shouldFire(25, true, false, 20, armed = true))
        assertFalse(AccessoryLow.shouldFire(10, connected = false, charging = false, threshold = 20, armed = true))
        assertFalse(AccessoryLow.shouldFire(10, true, charging = true, threshold = 20, armed = true))
    }

    @Test fun accessoryRearmsTenPointsAbove() {
        assertFalse(AccessoryLow.nextArmed(25, false, 20, armed = false, fired = false))
        assertTrue(AccessoryLow.nextArmed(30, false, 20, armed = false, fired = false))
        assertTrue(AccessoryLow.nextArmed(5, charging = true, threshold = 20, armed = false, fired = false))
        assertFalse(AccessoryLow.nextArmed(15, false, 20, armed = true, fired = true))
    }

    @Test fun minuteGranularity() {
        val start = m(22, 30)
        val end = m(6, 45)
        assertFalse(QuietHours.isQuiet(m(22, 29), start, end))
        assertTrue(QuietHours.isQuiet(m(22, 30), start, end))
        assertTrue(QuietHours.isQuiet(m(6, 44), start, end))
        assertFalse(QuietHours.isQuiet(m(6, 45), start, end))
        assertTrue(QuietHours.isQuiet(m(7, 10), m(7, 5), m(7, 15)))
        assertFalse(QuietHours.isQuiet(m(7, 15), m(7, 5), m(7, 15)))
        assertFalse(QuietHours.isQuiet(m(7, 30), m(7, 30), m(7, 30)))
    }

    @Test fun minutesAndClock() {
        assertEquals(1350, QuietHours.minutes(22, 30))
        assertEquals("22:30", QuietHours.clock(1350))
        assertEquals("00:05", QuietHours.clock(5))
        assertEquals("Quiet 22:30–06:45", QuietHours.label(m(22, 30), m(6, 45)))
        assertEquals(QuietHours.DEFAULT_START, QuietHours.minutes(23))
        assertEquals(QuietHours.DEFAULT_END, QuietHours.minutes(7))
    }

    @Test fun subtitle() {
        assertEquals("Quiet 23:00–07:00", QuietHours.subtitle(true, m(23), m(7)))
        assertEquals("No quiet hours", QuietHours.subtitle(false, m(23), m(7)))
        assertEquals("No quiet hours", QuietHours.subtitle(true, m(7), m(7)))
    }
}
