package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeEtaTest {
    private val now = 10_000_000_000L
    private val min = 60_000L
    private val hour = 3_600_000L
    private val clock: (Long) -> String = { ms -> "t${(ms - now) / min}" }

    /** One charge: 10% to 80% at 60 %/h, then 80% to 100% at [highRate] %/h; samples every 5 min. */
    private fun charge(start: Long, highRate: Double, topLevel: Int = 100, from: Int = 10): List<HistorySample> {
        val out = mutableListOf<HistorySample>()
        var t = start
        var level = from.toDouble()
        while (level < topLevel) {
            out += HistorySample(t, level.toInt(), true)
            val rate = if (level < ChargeTaper.TAPER_FROM) 60.0 else highRate
            level += rate / 12
            t += 5 * min
        }
        out += HistorySample(t, topLevel, true)
        out += HistorySample(t + 10 * min, topLevel, true)
        return out
    }

    private fun unplugged(at: Long) = HistorySample(at, 100, false)

    @Test fun learnedFactorIsTheMedianSlowdownAboveEighty() {
        val day = 24 * hour
        val samples = charge(0, 24.0) + unplugged(3 * hour) +
            charge(day, 20.0) + unplugged(day + 3 * hour) +
            charge(2 * day, 30.0) + unplugged(2 * day + 3 * hour)
        val learned = ChargeTaper.learn(samples)!!
        assertEquals(3, learned.charges)
        assertEquals(0.4, learned.factor, 0.06) // median of 0.4, 0.33 and 0.5
    }

    @Test fun chargesThatDoNotQualifyAreIgnored() {
        // Never reached 95%, started above 60%, or a gap in the readings.
        assertNull(ChargeTaper.learn(charge(0, 24.0, topLevel = 90)))
        assertNull(ChargeTaper.learn(charge(0, 24.0, from = 70)))
        val gap = charge(0, 24.0).let { run -> run.map { if (it.level >= 80) it.copy(timestampMs = it.timestampMs + 2 * hour) else it } }
        assertNull(ChargeTaper.learn(gap))
        assertNull(ChargeTaper.learn(emptyList()))
    }

    @Test fun defaultFactorUntilThreeChargesAreLearned() {
        assertEquals(ChargeTaper.DEFAULT_FACTOR, ChargeTaper.factor(null), 0.0)
        assertEquals(ChargeTaper.DEFAULT_FACTOR, ChargeTaper.factor(ChargeTaper.Learned(0.5, 2)), 0.0)
        assertEquals(0.5, ChargeTaper.factor(ChargeTaper.Learned(0.5, 3)), 0.0)
    }

    @Test fun modelSlowsDownAboveEighty() {
        // 20% to 60% in 40 min is 60 %/h: 20% to 80% takes 20 more min, 80% to 100% at a third takes 60.
        val rate = SessionRate(20, 60, 40 / 60.0)
        assertEquals(80, ChargeEta.minutesToFull(60, rate, 1.0 / 3))
        assertEquals(40, ChargeEta.minutesToFull(60, rate, 1.0))
        // Already in the taper: 80% to 90% takes 30 min at a third of 60 %/h, 10% more takes 30.
        assertEquals(30, ChargeEta.minutesToFull(90, SessionRate(20, 90, 1.5), 1.0 / 3))
    }

    @Test fun rateMeasuredInsideTheTaperIsTakenAsTapered() {
        // Plugged in at 80%, 10% in 30 min is 20 %/h tapered, so the base is 60 %/h and the last 10% takes 30 min.
        assertEquals(30, ChargeEta.minutesToFull(90, SessionRate(80, 90, 0.5), 1.0 / 3))
        // A session that crossed 80%: 40% to 90% in 1 h at a third above 80.
        // Base rate (40 + 10 * 3) / 1 h = 70 %/h, so the last 10% takes 30 / 70 h = 26 min.
        assertEquals(26, ChargeEta.minutesToFull(90, SessionRate(40, 90, 1.0), 1.0 / 3))
    }

    @Test fun noModelWithoutARateOrAt100() {
        assertNull(ChargeEta.minutesToFull(50, null))
        assertNull(ChargeEta.minutesToFull(50, SessionRate(50, 50, 0.2)))
        assertNull(ChargeEta.minutesToFull(100, SessionRate(20, 100, 1.0)))
    }

    @Test fun systemEstimateWinsWhenItHasOne() {
        val rate = SessionRate(20, 60, 40 / 60.0)
        val at = ChargeEta.fullAtMs(ChargeState.CHARGING, 60, now, 45 * min, rate, 1.0 / 3)
        assertEquals(now + 45 * min, at)
        // -1 (unknown) was filtered by the caller; the model takes over.
        assertEquals(now + 80 * min, ChargeEta.fullAtMs(ChargeState.CHARGING, 60, now, null, rate, 1.0 / 3))
        // Pixel returns 0 ms (not -1) when it does not know: that is "unknown", never "full in 1 minute".
        assertEquals(now + 80 * min, ChargeEta.fullAtMs(ChargeState.CHARGING, 60, now, 0L, rate, 1.0 / 3))
        assertNull(ChargeEta.fullAtMs(ChargeState.CHARGING, 30, now, 0L, null, 1.0 / 3))
        // Before our own rate exists the system estimate still shows; with neither, nothing.
        assertEquals(now + 50 * min, ChargeEta.fullAtMs(ChargeState.CHARGING, 30, now, 50 * min, null, 1.0 / 3))
        assertNull(ChargeEta.fullAtMs(ChargeState.CHARGING, 30, now, null, null, 1.0 / 3))
        // An estimate over a day is not believed.
        assertNull(ChargeEta.fullAtMs(ChargeState.CHARGING, 30, now, 30 * hour, null, 1.0 / 3))
    }

    @Test fun hiddenWhileHoldingNotChargingAndAtFull() {
        val rate = SessionRate(20, 60, 40 / 60.0)
        assertNull(ChargeEta.fullAtMs(ChargeState.NOT_CHARGING, 80, now, 45 * min, rate, 0.3))
        assertNull(ChargeEta.fullAtMs(ChargeState.DISCHARGING, 80, now, 45 * min, rate, 0.3))
        assertNull(ChargeEta.fullAtMs(ChargeState.FULL, 100, now, 0, rate, 0.3))
        assertNull(ChargeEta.fullAtMs(ChargeState.CHARGING, 100, now, 0, rate, 0.3))
    }

    @Test fun tildeUntilThreeFullCharges() {
        assertTrue(ChargeEta.approximate(0))
        assertTrue(ChargeEta.approximate(2))
        assertFalse(ChargeEta.approximate(3))
        assertFalse(ChargeEta.approximate(12))
    }

    @Test fun oneTextRuleClockFromAnHourMinutesUnder() {
        assertEquals("Full ~t125", ChargeEta.fullText(now + 125 * min, now, true, clock))
        assertEquals("full ~t60", ChargeEta.fullText(now + 60 * min, now, true, clock, capital = false))
        assertEquals("Full t125", ChargeEta.fullText(now + 125 * min, now, false, clock))
        assertEquals("Full in ~59 min", ChargeEta.fullText(now + 59 * min, now, true, clock))
        assertEquals("full in 40 min", ChargeEta.fullText(now + 40 * min, now, false, clock, capital = false))
        // Seconds round up; never "0 min".
        assertEquals("Full in 41 min", ChargeEta.fullText(now + 40 * min + 1, now, false, clock))
        assertEquals("Full in 1 min", ChargeEta.fullText(now - min, now, false, clock))
        assertEquals("t125", ChargeEta.chipText(now + 125 * min, now, clock))
        assertEquals("40 min", ChargeEta.chipText(now + 40 * min, now, clock))
    }
}
