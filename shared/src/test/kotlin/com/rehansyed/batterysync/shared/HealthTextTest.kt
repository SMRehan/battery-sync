package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTextTest {
    private val min = 60_000L

    @Test fun lineIsPlainWhileLive() {
        assertEquals("Health 87%", HealthText.line(87.2f, "Automate", 5 * min, live = true))
    }

    @Test fun lineCarriesSourceAndAgeWhenStale() {
        assertEquals("Health 87% · Automate, 1h ago", HealthText.line(86.6f, "Automate", 61 * min, live = false))
        assertEquals("Health 87% · Automate, 25m ago", HealthText.line(87f, "Automate", 25 * min, live = false))
        assertEquals("Health 87% · Automate, just now", HealthText.line(87f, "Automate", 10_000, live = false))
        assertEquals("Health 87% · Automate, 3d ago", HealthText.line(87f, "Automate", 72 * 60 * min, live = false))
    }

    @Test fun sourceLabels() {
        assertEquals("Automate", HealthText.sourceLabel(HealthMethod.PRIVILEGED_LEARNED_CAPACITY))
        assertEquals("Charge counter", HealthText.sourceLabel(HealthMethod.CHARGE_COUNTER))
    }

    @Test fun privilegedFreshness() {
        val now = 100_000_000L
        assertTrue(HealthText.privilegedFresh(now - 10 * min, now - 10 * min, 0, 900, now))
        // Older than 6 x 15 min.
        assertFalse(HealthText.privilegedFresh(now - 91 * min, now - 91 * min, 0, 900, now))
        // A wrong token newer than the last valid broadcast.
        assertFalse(HealthText.privilegedFresh(now - 20 * min, now - 20 * min, now - 5 * min, 900, now))
        // No payload yet.
        assertFalse(HealthText.privilegedFresh(0, 0, 0, 900, now))
    }

    @Test fun liveUntil() {
        assertEquals(1_000L + 90 * min, HealthText.liveUntilMs(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, 1_000L, 900))
        assertEquals(Long.MAX_VALUE, HealthText.liveUntilMs(HealthMethod.CHARGE_COUNTER, 1_000L, 900))
        assertEquals(1_000L + 90 * min, HealthText.liveUntilMs(HealthMethod.SYSTEM_STATE_OF_HEALTH, 1_000L, 900))
    }

    @Test fun holdingPlugged() {
        assertTrue(ChargeHold.holding(ChargeState.NOT_CHARGING))
        assertFalse(ChargeHold.holding(ChargeState.CHARGING))
        assertFalse(ChargeHold.holding(ChargeState.DISCHARGING))
        assertFalse(ChargeHold.showsChargingPrediction(ChargeState.NOT_CHARGING))
        assertTrue(ChargeHold.showsChargingPrediction(ChargeState.CHARGING))
        assertEquals("Holding at 86%", ChargeHold.statusLine(86))
    }
}
