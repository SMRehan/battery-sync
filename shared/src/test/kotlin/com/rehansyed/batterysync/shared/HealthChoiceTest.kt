package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthChoiceTest {
    private val now = 1_000L * 24 * 3600 * 1000
    private val day = 24L * 3600 * 1000

    private fun c(m: HealthMethod, pct: Double, at: Long = now, sessions: Int = 1, spread: Double = 0.0) =
        HealthCandidate(m, pct, at, sessions, spread)

    private val kernel = c(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, 87.0)
    private val android = c(HealthMethod.SYSTEM_STATE_OF_HEALTH, 92.0)
    private val flat = c(HealthMethod.SYSTEM_STATE_OF_HEALTH, 100.0)
    private val counter = c(HealthMethod.CHARGE_COUNTER, 85.0, sessions = 5, spread = 1.0)
    private val current = c(HealthMethod.CURRENT_INTEGRATION, 83.0, sessions = 3, spread = 2.0)

    @Test fun deviceDataBeatsOwnEstimates() {
        assertEquals(kernel, HealthChoice.automatic(listOf(counter, current, kernel), now))
        assertEquals(kernel, HealthChoice.automatic(listOf(android, counter, kernel), now))
    }

    @Test fun realAndroidHealthBeatsOwnButNotKernel() {
        assertEquals(android, HealthChoice.automatic(listOf(counter, current, android), now))
        assertEquals(kernel, HealthChoice.automatic(listOf(android, kernel), now))
    }

    @Test fun flatHundredAndroidIndexIsSkipped() {
        assertFalse(HealthChoice.isRealCapacity(flat))
        assertTrue(HealthChoice.isRealCapacity(android))
        assertEquals(counter, HealthChoice.automatic(listOf(flat, counter, current), now))
        // Only the flat index exists: shown, nothing better.
        assertEquals(flat, HealthChoice.automatic(listOf(flat), now))
    }

    @Test fun ownEstimatesWhenNoDeviceData() {
        assertEquals(counter, HealthChoice.automatic(listOf(current, counter), now))
        val fewer = counter.copy(sessionsUsed = 2)
        assertEquals(current, HealthChoice.automatic(listOf(fewer, current), now))
        // Equal sessions: lower spread wins.
        assertEquals(counter, HealthChoice.automatic(listOf(current.copy(sessionsUsed = 5, spreadPct = 4.0), counter), now))
        assertNull(HealthChoice.automatic(emptyList(), now))
    }

    @Test fun staleDeviceDataDropsBelowOwnEstimates() {
        val old = now - HealthChoice.DEVICE_FRESH_MS - day
        val staleKernel = kernel.copy(measuredAtMs = old)
        assertEquals(counter, HealthChoice.automatic(listOf(staleKernel, counter), now))
        // Still shown when it is all there is.
        assertEquals(staleKernel, HealthChoice.automatic(listOf(staleKernel), now))
        // 30 days old still counts as device data.
        assertEquals(kernel.copy(measuredAtMs = now - 30 * day), HealthChoice.automatic(listOf(kernel.copy(measuredAtMs = now - 30 * day), counter), now))
    }

    @Test fun newestReadingOfAMethodCounts() {
        val older = kernel.copy(healthPct = 90.0, measuredAtMs = now - day)
        assertEquals(kernel, HealthChoice.automatic(listOf(older, kernel), now))
    }

    @Test fun overrideWinsWhenAvailable() {
        val p = HealthChoice.pick(listOf(kernel, counter, current), HealthMethod.CURRENT_INTEGRATION, now)
        assertEquals(current, p.chosen)
        assertEquals(kernel, p.automatic)
        assertTrue(p.overridden)
        assertFalse(p.overrideUnavailable)
        assertNull(p.fallbackNote)
    }

    @Test fun overrideMayChooseTheFlatIndexExplicitly() {
        assertEquals(flat, HealthChoice.pick(listOf(kernel, flat), HealthMethod.SYSTEM_STATE_OF_HEALTH, now).chosen)
    }

    @Test fun unavailableOverrideFallsBackToAutomaticAndSaysSo() {
        val p = HealthChoice.pick(listOf(counter, current), HealthMethod.PRIVILEGED_LEARNED_CAPACITY, now)
        assertEquals(counter, p.chosen)
        assertTrue(p.overrideUnavailable)
        assertFalse(p.overridden)
        assertEquals("Chosen method has no reading yet, showing automatic", p.fallbackNote)
    }

    @Test fun noOverrideIsAutomatic() {
        val p = HealthChoice.pick(listOf(kernel, counter), null, now)
        assertEquals(kernel, p.chosen)
        assertFalse(p.overridden)
        assertFalse(p.overrideUnavailable)
    }

    @Test fun overrideWithNothingAtAll() {
        val p = HealthChoice.pick(emptyList(), HealthMethod.CHARGE_COUNTER, now)
        assertNull(p.chosen)
        assertTrue(p.overrideUnavailable)
    }

    @Test fun parseStoredName() {
        assertEquals(HealthMethod.CHARGE_COUNTER, HealthChoice.parse("CHARGE_COUNTER"))
        assertNull(HealthChoice.parse(""))
        assertNull(HealthChoice.parse(null))
        assertNull(HealthChoice.parse("NOT_A_METHOD"))
    }

    @Test fun estimatorPickDefaultUsesTheSameOrder() {
        val est = HealthEstimator()
        val a = HealthEstimate(HealthMethod.CHARGE_COUNTER, 3900.0, 85.7, 5, 1.0)
        val soh = HealthEstimate(HealthMethod.SYSTEM_STATE_OF_HEALTH, 4000.0, 92.0, 1, 0.0)
        val flatSoh = soh.copy(healthPct = 100.0)
        assertEquals(soh, est.pickDefault(listOf(a, soh)))
        assertEquals(a, est.pickDefault(listOf(a, flatSoh)))
    }
}
