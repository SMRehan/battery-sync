package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsSeriesTest {
    private val m = 60_000L
    private fun r(t: Long, level: Int, l: Int? = null, ri: Int? = null, c: Int? = null) = StoredReading(t * m, level, l, ri, c)

    @Test fun noPartsFallsBackToTheDeviceLine() {
        val plot = BudsSeries.build(listOf(r(2, 70), r(1, 71)))
        assertTrue(plot.series.isEmpty())
        assertFalse(plot.hasParts)
        assertEquals(listOf(71, 70), plot.fallback.map { it.level })
        assertEquals(listOf(1 * m, 2 * m), plot.fallback.map { it.timestampMs })
    }

    @Test fun oneTwoAndThreeParts() {
        assertEquals(listOf(BudPart.CASE), BudsSeries.build(listOf(r(1, 50, c = 40))).series.map { it.part })
        assertEquals(listOf(BudPart.LEFT, BudPart.RIGHT), BudsSeries.build(listOf(r(1, 50, l = 50, ri = 52))).series.map { it.part })
        val three = BudsSeries.build(listOf(r(1, 50, 50, 52, 40), r(2, 49, 49, 51, 40)))
        assertEquals(listOf(BudPart.LEFT, BudPart.RIGHT, BudPart.CASE), three.series.map { it.part })
        assertTrue(three.series.all { it.points.size == 2 })
    }

    @Test fun fallbackIsEmptyWheneverAPartSeriesExists() {
        val plot = BudsSeries.build(listOf(r(1, 90), r(2, 88), r(3, 80, l = 80, ri = 78), r(4, 79, l = 79, ri = 77)))
        assertEquals(2, plot.series.size)
        assertTrue(plot.fallback.isEmpty())
        // the plain rows before the first part row are not drawn as parts
        assertEquals(listOf(3 * m, 4 * m), plot.series[0].points.map { it.timestampMs })
    }

    @Test fun aPartNotSeenInAReadingHasNoPointThere() {
        val plot = BudsSeries.build(listOf(r(1, 60, 60, 61, 30), r(2, 60, 60, null, 30), r(3, 59, 59, 60, null)))
        assertEquals(listOf(1 * m, 3 * m), plot.series.first { it.part == BudPart.RIGHT }.points.map { it.timestampMs })
        assertEquals(listOf(1 * m, 2 * m), plot.series.first { it.part == BudPart.CASE }.points.map { it.timestampMs })
        assertEquals(3, plot.series.first { it.part == BudPart.LEFT }.points.size)
    }

    @Test fun outOfRangePartLevelsAreIgnored() {
        val plot = BudsSeries.build(listOf(r(1, 50, l = -1, ri = 101, c = 20)))
        assertEquals(listOf(BudPart.CASE), plot.series.map { it.part })
    }

    @Test fun emptyInputGivesAnEmptyPlot() {
        val plot = BudsSeries.build(emptyList())
        assertTrue(plot.series.isEmpty()); assertTrue(plot.fallback.isEmpty())
        assertTrue(BudsSeries.segments(emptyList()).isEmpty())
    }

    @Test fun segmentsCutWhereThePointsAreFurtherApartThanTheHole() {
        val pts = listOf(0L, 15L, 30L, 120L, 135L, 400L).map { SeriesPoint(it * m, 50) }
        val segs = BudsSeries.segments(pts, 45 * m)
        assertEquals(listOf(3, 2, 1), segs.map { it.size })
        // exactly at the threshold stays connected
        assertEquals(1, BudsSeries.segments(listOf(SeriesPoint(0, 1), SeriesPoint(45 * m, 2)), 45 * m).size)
        assertEquals(2, BudsSeries.segments(listOf(SeriesPoint(0, 1), SeriesPoint(45 * m + 1, 2)), 45 * m).size)
    }
}
