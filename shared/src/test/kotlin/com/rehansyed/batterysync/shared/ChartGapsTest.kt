package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartGapsTest {
    private val m = 60_000L
    private val hole = 30 * m
    private fun p(min: Long, level: Int, charging: Boolean = false) = ReadingPoint(min * m, level, charging, null)

    @Test fun closePointsAreNormal() =
        assertEquals(listOf(GapKind.NORMAL, GapKind.NORMAL), ChartGaps.classify(listOf(p(0, 80), p(15, 79), p(45, 70)), hole))

    @Test fun exactlyTheThresholdIsStillNormal() =
        assertEquals(listOf(GapKind.NORMAL), ChartGaps.classify(listOf(p(0, 80), p(30, 70)), hole))

    @Test fun aGapWithTheSameLevelAndChargeStateIsFlat() =
        assertEquals(listOf(GapKind.FLAT), ChartGaps.classify(listOf(p(0, 100, true), p(31, 100, true)), hole))

    @Test fun aGapWithinOnePointCountsAsTheSameLevel() =
        assertEquals(listOf(GapKind.FLAT), ChartGaps.classify(listOf(p(0, 100), p(120, 99)), hole))

    @Test fun aGapWithALevelChangeIsUnknown() =
        assertEquals(listOf(GapKind.UNKNOWN), ChartGaps.classify(listOf(p(0, 100), p(120, 97)), hole))

    @Test fun aGapWithAChargeStateChangeIsUnknown() =
        assertEquals(listOf(GapKind.UNKNOWN), ChartGaps.classify(listOf(p(0, 100, true), p(120, 100, false)), hole))

    @Test fun lessThanTwoPointsHaveNoIntervals() {
        assertTrue(ChartGaps.classify(emptyList(), hole).isEmpty())
        assertTrue(ChartGaps.classify(listOf(p(0, 50)), hole).isEmpty())
        assertTrue(ChartGaps.segments(listOf(p(0, 50)), hole).isEmpty())
    }

    @Test fun solidIntervalsJoinAndEachUnknownGapIsItsOwnDashedSegment() {
        val pts = listOf(p(0, 90), p(10, 89), p(20, 88), p(200, 60), p(210, 59), p(500, 59), p(510, 40))
        // 20 -> 200 changed (unknown); 210 -> 500 flat (stays in the solid run); the rest normal.
        assertEquals(
            listOf(ChartSegment(0, 2, false), ChartSegment(2, 3, true), ChartSegment(3, 6, false)),
            ChartGaps.segments(pts, hole),
        )
    }

    @Test fun twoUnknownGapsInARowGiveTwoDashedSegments() {
        val pts = listOf(p(0, 90), p(100, 70), p(200, 50))
        assertEquals(listOf(ChartSegment(0, 1, true), ChartSegment(1, 2, true)), ChartGaps.segments(pts, hole))
    }

    @Test fun anAllSolidSeriesIsOneSegment() =
        assertEquals(listOf(ChartSegment(0, 2, false)), ChartGaps.segments(listOf(p(0, 100), p(300, 100), p(310, 100)), hole))
}
