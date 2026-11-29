package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthSeriesTest {
    private val day = 86_400_000L
    private val design = 4000.0

    private fun session(i: Int, method: HealthMethod = HealthMethod.CHARGE_COUNTER, mah: Double = 3400.0) =
        ChargeSessionMeasurement(method, 10, 90, mah, 0.0, i * day + 1000)

    @Test fun addPointKeepsOnePerDayLatestWins() {
        var p = HealthSeries.addPoint(emptyList(), 1000, 90.0)
        p = HealthSeries.addPoint(p, 2000, 89.0)
        assertEquals(listOf(HealthPoint(2000, 89.0)), p)
        // An older reading the same day does not replace the newer one.
        assertEquals(p, HealthSeries.addPoint(p, 1500, 50.0))
        p = HealthSeries.addPoint(p, day + 5, 88.0)
        assertEquals(2, p.size)
        assertEquals(listOf(2000L, day + 5), p.map { it.timestampMs })
    }

    @Test fun addPointIgnoresNanAndCaps() {
        assertTrue(HealthSeries.addPoint(emptyList(), 1, Double.NaN).isEmpty())
        var p = emptyList<HealthPoint>()
        for (i in 0 until HealthSeries.MAX_STORED + 10) p = HealthSeries.addPoint(p, i * day, 90.0)
        assertEquals(HealthSeries.MAX_STORED, p.size)
        assertEquals(10 * day, p.first().timestampMs)
    }

    @Test fun addPointDaysFollowTheTimeZoneOffset() {
        val p = HealthSeries.addPoint(HealthSeries.addPoint(emptyList(), day - 1000, 90.0, 0), day + 1000, 89.0, 0)
        assertEquals(2, p.size)
        // With a +1 h offset both land on the same local day.
        val q = HealthSeries.addPoint(HealthSeries.addPoint(emptyList(), day - 1000, 90.0, -3_600_000), day + 1000, 89.0, -3_600_000)
        assertEquals(1, q.size)
    }

    @Test fun encodeDecodeRoundTripAndMalformed() {
        val p = listOf(HealthPoint(1000, 87.5), HealthPoint(2000, 86.25))
        assertEquals(p, HealthSeries.decode(HealthSeries.encode(p)))
        assertEquals(emptyList<HealthPoint>(), HealthSeries.decode(null))
        assertEquals(emptyList<HealthPoint>(), HealthSeries.decode(""))
        assertEquals(listOf(HealthPoint(5, 1.0)), HealthSeries.decode("x,5:1.0,7:abc,1:2:3"))
    }

    @Test fun ownPointsAreRollingEstimatePerQualifyingSession() {
        val sessions = listOf(
            session(1, mah = 3400.0), // 3400 / 0.8 = 4250 -> 106 %
            session(2, mah = 3200.0), // 4000 -> 100 %; mean of the two 103
            session(3, mah = 100.0),  // implausible, skipped
        )
        val p = HealthSeries.ownPoints(HealthMethod.CHARGE_COUNTER, sessions, design)
        assertEquals(2, p.size)
        assertEquals(106.25, p[0].healthPct, 0.01)
        assertEquals((106.25 + 100.0) / 2, p[1].healthPct, 0.01)
        assertTrue(HealthSeries.ownPoints(HealthMethod.CHARGE_COUNTER, sessions, 0.0).isEmpty())
    }

    @Test fun buildKeepsOnlyMethodsWithTwoPointsInLegendOrder() {
        val sessions = listOf(session(1), session(2), session(3, HealthMethod.CURRENT_INTEGRATION))
        val stored = mapOf(
            HealthMethod.PRIVILEGED_LEARNED_CAPACITY to listOf(HealthPoint(day, 88.0), HealthPoint(5 * day, 87.0)),
            HealthMethod.SYSTEM_STATE_OF_HEALTH to listOf(HealthPoint(day, 100.0)),
        )
        val lines = HealthSeries.build(sessions, design, stored)
        assertEquals(listOf(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, HealthMethod.CHARGE_COUNTER), lines.map { it.method })
        assertTrue(lines.all { it.points.size >= HealthSeries.MIN_POINTS })
    }

    @Test fun buildWithoutDesignCapacityDrawsOnlyDeviceLines() {
        val stored = mapOf(HealthMethod.SYSTEM_STATE_OF_HEALTH to listOf(HealthPoint(day, 99.0), HealthPoint(3 * day, 98.0)))
        val lines = HealthSeries.build(listOf(session(1), session(2)), null, stored)
        assertEquals(listOf(HealthMethod.SYSTEM_STATE_OF_HEALTH), lines.map { it.method })
    }

    @Test fun buildDedupesStoredPointsPerDay() {
        val stored = mapOf(HealthMethod.PRIVILEGED_LEARNED_CAPACITY to listOf(HealthPoint(10, 88.0), HealthPoint(20, 87.0)))
        assertTrue(HealthSeries.build(emptyList(), null, stored).isEmpty())
    }

    @Test fun yRangeIsPaddedRoundedAndAtLeastTenTall() {
        assertEquals(80.0 to 100.0, HealthSeries.yRange(emptyList()))
        val flat = HealthLine(HealthMethod.SYSTEM_STATE_OF_HEALTH, listOf(HealthPoint(1, 100.0), HealthPoint(2, 100.0)))
        assertEquals(95.0 to 105.0, HealthSeries.yRange(listOf(flat)))
        val spread = HealthLine(HealthMethod.CHARGE_COUNTER, listOf(HealthPoint(1, 83.0), HealthPoint(2, 91.0)))
        assertEquals(80.0 to 95.0, HealthSeries.yRange(listOf(spread)))
    }
}
