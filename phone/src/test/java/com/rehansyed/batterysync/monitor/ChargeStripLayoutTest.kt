package com.rehansyed.batterysync.monitor

import androidx.compose.ui.graphics.Color
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.Span
import com.rehansyed.batterysync.ui.LevelChartSpec
import com.rehansyed.batterysync.ui.LevelSeries
import com.rehansyed.batterysync.ui.chargeStripLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargeStripLayoutTest {
    private val pts = listOf(ReadingPoint(0, 50, false, null), ReadingPoint(60_000, 52, false, null))
    private fun part(label: String, vararg spans: Span) = LevelSeries(pts, Color.Red, false, spans.toList(), label)
    private fun spec(vararg series: LevelSeries, charging: List<Span> = emptyList()) = LevelChartSpec(series.toList(), 0, 1, charging)

    @Test fun deviceChartKeepsOneChargeStrip() {
        val l = chargeStripLayout(LevelChartSpec(listOf(LevelSeries(pts)), 0, 1, listOf(Span(0, 5))), 27f)
        assertEquals(listOf("Charge"), l.rows.map { it.label }); assertNull(l.rows.single().series)
        assertEquals(listOf(Span(0, 5)), l.rows.single().spans)
        assertEquals(6f, l.heightDp); assertEquals(5f, l.gapDp)
    }

    @Test fun partsChartWithoutAnyChargingKeepsOneChargeStrip() {
        val l = chargeStripLayout(spec(part("Left"), part("Case"), charging = listOf(Span(1, 2))), 27f)
        assertEquals(listOf("Charge"), l.rows.map { it.label })
        assertEquals(listOf(Span(1, 2)), l.rows.single().spans)
    }

    @Test fun threePartsGetOneLabelledStripEachAndFitTheHistoryBottomMargin() {
        val l = chargeStripLayout(spec(part("Left", Span(0, 5)), part("Right"), part("Case", Span(2, 8))), 25f)
        assertEquals(listOf("Left", "Right", "Case"), l.rows.map { it.label })
        assertEquals(listOf(0, 1, 2), l.rows.map { it.series })
        assertEquals(5f, l.heightDp); assertEquals(4f, l.gapDp)
        assertEquals(true, 3 * l.heightDp + 2 * l.gapDp <= 25f)
    }

    @Test fun roomyChartKeepsTheDefaultStripSize() {
        val l = chargeStripLayout(spec(part("Left", Span(0, 5)), part("Right"), part("Case")), 40f)
        assertEquals(6f, l.heightDp); assertEquals(5f, l.gapDp)
    }

    @Test fun tooLittleRoomFallsBackToOneCombinedStrip() {
        val l = chargeStripLayout(spec(part("Left", Span(0, 5)), part("Right", Span(4, 9)), part("Case", Span(20, 30))), 12f)
        assertEquals(listOf("Charge"), l.rows.map { it.label })
        assertEquals(listOf(Span(0, 9), Span(20, 30)), l.rows.single().spans)
    }
}
