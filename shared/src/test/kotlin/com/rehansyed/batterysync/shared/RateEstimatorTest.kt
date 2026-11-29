package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RateEstimatorTest {
    private val min = 60_000L
    private val now = 10 * 3_600_000L

    /** Points [atMin] minutes before [now] at [levels], oldest first. */
    private fun run(vararg pairs: Pair<Int, Int>, charging: Boolean = false) =
        pairs.map { (minAgo, level) -> RatePoint(now - minAgo * min, level, charging) }

    @Test fun drainingGivesNegativeRate() {
        val e = RateEstimator.estimate(run(60 to 80, 40 to 78, 20 to 76, 0 to 74), now)!!
        assertEquals(-6.0, e.pctPerHour, 0.01)
        assertEquals(now, e.atMs)
        assertEquals(4, e.points)
    }

    @Test fun chargingGivesPositiveRate() {
        val e = RateEstimator.estimate(run(30 to 40, 15 to 50, 0 to 60, charging = true), now)!!
        assertEquals(40.0, e.pctPerHour, 0.01)
    }

    @Test fun pointsInAnyOrder() {
        val pts = run(60 to 80, 40 to 78, 20 to 76, 0 to 74).reversed()
        assertEquals(-6.0, RateEstimator.estimate(pts, now)!!.pctPerHour, 0.01)
    }

    @Test fun windowUnderTwentyMinutesIsNotEnough() {
        assertNull(RateEstimator.estimate(run(15 to 80, 0 to 76), now))
        assertNotNull(RateEstimator.estimate(run(20 to 80, 0 to 76), now))
    }

    @Test fun oneStepIsNotEnough() {
        assertNull(RateEstimator.estimate(run(60 to 80, 0 to 79), now))
        assertNotNull(RateEstimator.estimate(run(60 to 80, 0 to 78), now))
    }

    @Test fun customMinimumWindowAndSteps() {
        assertNotNull(RateEstimator.estimate(run(10 to 80, 0 to 78), now, minWindowMs = 10 * min))
        assertNull(RateEstimator.estimate(run(60 to 80, 0 to 78), now, minSteps = 3))
    }

    @Test fun noiseAveragesOut() {
        // Steps up and down while discharging, but the trend is down.
        val e = RateEstimator.estimate(run(90 to 80, 75 to 79, 60 to 80, 45 to 78, 30 to 78, 15 to 76, 0 to 77), now)!!
        assertTrue(e.pctPerHour < 0)
        assertTrue(e.pctPerHour > -4.0)
    }

    @Test fun slopeOnTheWrongSideOfTheChargeStateIsNothing() {
        // Marked discharging but the level rises: no rate.
        assertNull(RateEstimator.estimate(run(60 to 70, 30 to 73, 0 to 76), now))
        // Marked charging but the level falls.
        assertNull(RateEstimator.estimate(run(60 to 76, 30 to 73, 0 to 70, charging = true), now))
    }

    @Test fun flatLevelIsNothing() {
        assertNull(RateEstimator.estimate(run(60 to 80, 30 to 80, 0 to 80), now))
    }

    @Test fun chargingStateChangeEndsTheRun() {
        // Draining 80 -> 70, then charging 70 -> 76 in the last 25 minutes: only the charging run counts.
        val pts = run(120 to 80, 90 to 74, 60 to 70) +
            run(25 to 70, 10 to 74, 0 to 76, charging = true)
        val e = RateEstimator.estimate(pts, now)!!
        assertTrue(e.pctPerHour > 0)
        assertEquals(3, e.points)
        // The same points but too short a charging run: the drain before the change is never used.
        assertNull(RateEstimator.estimate(run(120 to 80, 90 to 74, 60 to 70) + run(10 to 70, 0 to 76, charging = true), now))
    }

    @Test fun gapOverNinetyMinutesEndsTheRun() {
        val pts = run(200 to 90, 190 to 88) + run(30 to 70, 15 to 68, 0 to 66)
        val e = RateEstimator.estimate(pts, now)!!
        assertEquals(3, e.points)
        assertEquals(-8.0, e.pctPerHour, 0.01)
        // A gap of exactly 90 minutes still joins.
        assertEquals(4, RateEstimator.estimate(run(120 to 80, 30 to 70, 15 to 68, 0 to 66), now)!!.points)
    }

    @Test fun staleAfterTwoHours() {
        val pts = run(180 to 80, 150 to 78, 125 to 76)
        assertNull(RateEstimator.estimate(pts, now))
        assertNotNull(RateEstimator.estimate(run(180 to 80, 150 to 78, 119 to 76), now))
        assertFalse(RateEstimator.isStale(now - RateEstimator.STALE_MS, now))
        assertTrue(RateEstimator.isStale(now - RateEstimator.STALE_MS - 1, now))
    }

    @Test fun absurdRatesAreClamped() {
        val e = RateEstimator.estimate(run(20 to 90, 0 to 10), now)!!
        assertEquals(-RateEstimator.MAX_ABS_PCT_PER_HOUR, e.pctPerHour, 0.0)
        val up = RateEstimator.estimate(run(20 to 10, 0 to 90, charging = true), now)!!
        assertEquals(RateEstimator.MAX_ABS_PCT_PER_HOUR, up.pctPerHour, 0.0)
    }

    @Test fun emptyAndSinglePointGiveNothing() {
        assertNull(RateEstimator.estimate(emptyList(), now))
        assertNull(RateEstimator.estimate(run(0 to 50), now))
    }

    @Test fun futurePointsAreIgnored() {
        assertNull(RateEstimator.estimate(listOf(RatePoint(now + 5 * min, 50, false), RatePoint(now + 60 * min, 40, false)), now))
    }

    @Test fun storedChargeStateNamesMapToCharging() {
        assertTrue(RateEstimator.pointOf(0, 50, "CHARGING").charging)
        assertTrue(RateEstimator.pointOf(0, 100, "FULL").charging)
        assertFalse(RateEstimator.pointOf(0, 50, "DISCHARGING").charging)
        assertFalse(RateEstimator.pointOf(0, 50, "UNKNOWN").charging)
    }
}
