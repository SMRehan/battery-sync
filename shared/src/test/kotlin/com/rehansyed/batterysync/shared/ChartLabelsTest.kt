package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartLabelsTest {
    private val area = LabelArea(left = 0f, top = 0f, right = 300f, bottom = 200f, gap = 6f)
    private fun req(id: String, x: Float, y: Float, above: Boolean) = LabelRequest(id, x, y, 30f, 14f, above)

    @Test fun maxGoesAboveAndMinBelowTheirPoints() {
        val line = listOf(Pt(100f, 100f), Pt(150f, 40f), Pt(200f, 100f), Pt(250f, 160f))
        val out = ChartLabels.place(listOf(req("max", 150f, 40f, true), req("min", 250f, 160f, false)), area.copy(polylines = listOf(line)))
        assertTrue(out[0]!!.bottom <= 40f - 6f + 0.01f)
        assertTrue(out[1]!!.y >= 160f + 6f - 0.01f)
    }

    @Test fun labelsStayInsideTheArea() {
        val out = ChartLabels.place(listOf(req("a", 2f, 2f, true), req("b", 299f, 199f, false)), area)
        out.forEach { b ->
            assertNotNull(b)
            assertTrue(b!!.x >= 0f && b.y >= 0f && b.right <= 300f && b.bottom <= 200f)
        }
    }

    @Test fun nudgesAwayFromTheNowLine() {
        val out = ChartLabels.place(listOf(req("last", 200f, 100f, true)), area.copy(nowX = 200f))[0]!!
        assertFalse("box ${out.x}..${out.right} straddles now-line", 200f in out.x..out.right)
    }

    @Test fun neverDrawnOverTheLine() {
        val line = listOf(Pt(0f, 100f), Pt(300f, 100f))
        val out = ChartLabels.place(listOf(req("p", 150f, 100f, true)), area.copy(polylines = listOf(line)))[0]!!
        assertFalse(ChartLabels.segmentHits(line[0], line[1], out, 0f))
    }

    @Test fun nearBottomEdgeTheMinLabelMovesAboveInsteadOfClipping() {
        val line = listOf(Pt(0f, 198f), Pt(300f, 198f))
        val out = ChartLabels.place(listOf(req("min", 150f, 198f, false)), area.copy(polylines = listOf(line)))[0]!!
        assertTrue(out.bottom <= 198f - 6f + 0.01f)
    }

    @Test fun labelWithNoClearSpotIsDropped() {
        val out = ChartLabels.place(listOf(req("a", 150f, 100f, true)), area.copy(obstacles = listOf(LabelBox(0f, 0f, 300f, 200f))))
        assertNull(out[0])
    }

    @Test fun overlappingLabelsAreNotBothKept() {
        val out = ChartLabels.place(listOf(req("a", 150f, 100f, true), req("b", 152f, 100f, true)), area)
        val a = out[0]!!; val b = out[1]
        if (b != null) assertFalse(a.overlaps(b))
    }

    @Test fun obstacleIsAvoided() {
        val obstacle = LabelBox(130f, 70f, 50f, 24f)
        val out = ChartLabels.place(listOf(req("a", 150f, 100f, true)), area.copy(obstacles = listOf(obstacle)))[0]!!
        assertFalse(out.overlaps(obstacle))
    }

    @Test fun pickLatestAndBothEndsWhenTheyDiffer() {
        assertEquals(listOf(4, 0, 2), ChartLabels.pickIndices(listOf(100, 60, 20, 40, 88)))
        assertEquals(listOf(4, 0), ChartLabels.pickIndices(listOf(100, 99, 98, 99, 88)).take(2))
    }

    @Test fun buds100AndFallToNinetyFiveLabelsTheLatest() {
        // Buds: 100 then 95 (used 5): the label shows the latest, 95, plus the start, 100.
        val picked = ChartLabels.pickIndices(listOf(100, 99, 97, 95), minDiff = 3)
        assertEquals(3, picked[0])
        assertTrue(0 in picked)
    }

    @Test fun flatSeriesLabelsOnlyTheLatest() {
        assertEquals(listOf(2), ChartLabels.pickIndices(listOf(80, 81, 80)))
    }

    @Test fun singlePointIsLabelled() {
        assertEquals(listOf(0), ChartLabels.pickIndices(listOf(50)))
    }
}
