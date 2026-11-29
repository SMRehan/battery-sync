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

    // ---- per-part charging spans ----
    private fun rc(t: Long, l: Int? = null, ri: Int? = null, c: Int? = null, lc: Boolean? = null, rcg: Boolean? = null, cc: Boolean? = null) =
        StoredReading(t * m, 50, l, ri, c, lc, rcg, cc)
    private fun spans(plot: BudsPlot, part: BudPart) = plot.series.first { it.part == part }.charging
    private fun sp(a: Long, b: Long) = Span(a * m, b * m)

    @Test fun budsInTheCaseChargeOnlyTheirOwnParts() {
        val plot = BudsSeries.build(listOf(
            rc(0, 50, 50, 80, lc = false, rcg = false, cc = false),
            rc(10, 55, 56, 80, lc = true, rcg = true, cc = false),
            rc(20, 60, 61, 79, lc = false, rcg = false, cc = false),
        ))
        assertEquals(listOf(sp(10, 20)), spans(plot, BudPart.LEFT))
        assertEquals(listOf(sp(10, 20)), spans(plot, BudPart.RIGHT))
        assertTrue(spans(plot, BudPart.CASE).isEmpty())
        assertEquals(listOf(BudPart.LEFT, BudPart.RIGHT), plot.chargingParts)
    }

    @Test fun theCaseOnItsChargerIsItsOwnSpan() {
        val plot = BudsSeries.build(listOf(rc(0, 80, 80, 40, cc = false), rc(5, 81, 81, 41, cc = true), rc(15, 82, 82, 45, cc = true), rc(25, 82, 82, 50, cc = false)))
        assertEquals(listOf(sp(5, 25)), spans(plot, BudPart.CASE))
        assertTrue(spans(plot, BudPart.LEFT).isEmpty()); assertTrue(spans(plot, BudPart.RIGHT).isEmpty())
        assertEquals(listOf(BudPart.CASE), plot.chargingParts)
    }

    @Test fun budsAndCaseChargingTogetherGiveSpansOnBoth() {
        val plot = BudsSeries.build(listOf(rc(0, 50, 50, 60, lc = true, rcg = false, cc = true), rc(10, 55, 50, 62, lc = false, rcg = false, cc = true), rc(20, 55, 50, 64, cc = false)))
        assertEquals(listOf(sp(0, 10)), spans(plot, BudPart.LEFT))
        assertEquals(listOf(sp(0, 20)), spans(plot, BudPart.CASE))
        assertEquals(listOf(BudPart.LEFT, BudPart.CASE), plot.chargingParts)
    }

    @Test fun noFlagsMeansNoSpans() {
        val plot = BudsSeries.build(listOf(rc(0, 50, 50, 60), rc(10, 49, 49, 60, lc = false, rcg = false, cc = false)))
        assertTrue(plot.series.all { it.charging.isEmpty() })
        assertTrue(plot.chargingParts.isEmpty())
    }

    @Test fun consecutiveChargingReadingsMergeIntoOneSpan() {
        val plot = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = true), rc(20, l = 30, lc = true), rc(30, l = 40, lc = false)))
        assertEquals(listOf(sp(0, 30)), spans(plot, BudPart.LEFT))
    }

    @Test fun aSpanEndsAtTheFirstReadingWhereTheFlagIsFalseOrMissing() {
        val false1 = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = false), rc(20, l = 30, lc = true), rc(30, l = 31, lc = false)))
        assertEquals(listOf(sp(0, 10), sp(20, 30)), spans(false1, BudPart.LEFT))
        // a null flag at a reading is no evidence of charging: it also ends the span
        val null1 = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = null), rc(20, l = 30, lc = null)))
        assertEquals(listOf(sp(0, 10)), spans(null1, BudPart.LEFT))
    }

    @Test fun aFlagOnlyCountsWhenThePartHasALevelThere() {
        // left reports charging at t=10 but with no level: no evidence; its line has points at 0 and 20 only
        val plot = BudsSeries.build(listOf(rc(0, l = 10, lc = false), rc(10, l = null, ri = 50, lc = true), rc(20, l = 12, lc = false)))
        assertTrue(spans(plot, BudPart.LEFT).isEmpty())
        // the right part is seen only at t=10 and never flagged
        assertTrue(spans(plot, BudPart.RIGHT).isEmpty())
    }

    @Test fun aChargingSpanNeverBridgesAGapLongerThanTheHole() {
        val gap = BudsSeries.DEFAULT_HOLE_MS / m
        val plot = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = true), rc(10 + gap + 1, l = 30, lc = true), rc(20 + gap + 1, l = 40, lc = true), rc(30 + gap + 1, l = 41, lc = false)))
        assertEquals(listOf(sp(0, 10), sp(10 + gap + 1, 30 + gap + 1)), spans(plot, BudPart.LEFT))
        // exactly the hole still joins
        val ok = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(gap, l = 20, lc = true), rc(gap + 5, l = 21, lc = false)))
        assertEquals(listOf(sp(0, gap + 5)), spans(ok, BudPart.LEFT))
    }

    @Test fun aLoneFlaggedReadingFollowedByAGapHasNoSpan() {
        val gap = BudsSeries.DEFAULT_HOLE_MS / m
        val plot = BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(gap + 1, l = 20, lc = false)))
        assertTrue(spans(plot, BudPart.LEFT).isEmpty())
    }

    @Test fun aChargeInProgressRunsUpToNowButNeverPastTheHole() {
        val readings = listOf(rc(0, l = 10, lc = false), rc(10, l = 20, lc = true))
        assertEquals(listOf(sp(10, 25)), spans(BudsSeries.build(readings, nowMs = 25 * m), BudPart.LEFT))
        val gap = BudsSeries.DEFAULT_HOLE_MS / m
        assertEquals(listOf(sp(10, 10 + gap)), spans(BudsSeries.build(readings, nowMs = 500 * m), BudPart.LEFT))
        // without now, a trailing lone flagged reading has no span, as in DrainMath.spans
        assertTrue(spans(BudsSeries.build(readings), BudPart.LEFT).isEmpty())
        // a run of several flagged readings is extended too
        val run = listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = true))
        assertEquals(listOf(sp(0, 15)), spans(BudsSeries.build(run, nowMs = 15 * m), BudPart.LEFT))
        // the latest reading is not charging: nothing is extended
        assertEquals(listOf(sp(0, 10)), spans(BudsSeries.build(listOf(rc(0, l = 10, lc = true), rc(10, l = 20, lc = false)), nowMs = 30 * m), BudPart.LEFT))
    }

    @Test fun unionMergesOverlappingAndTouchingSpans() {
        assertEquals(listOf(sp(0, 30), sp(40, 50)), BudsSeries.union(listOf(sp(20, 30), sp(0, 10), sp(10, 25), sp(40, 50))))
        assertTrue(BudsSeries.union(emptyList()).isEmpty())
    }
}
