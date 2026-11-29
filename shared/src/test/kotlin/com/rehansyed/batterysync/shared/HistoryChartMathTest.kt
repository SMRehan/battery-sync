package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HistoryChartMathTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val utc = ZoneId.of("UTC")
    private fun p(t: Long, level: Int, chg: Boolean = false) = ReadingPoint(t, level, chg, null)

    @Test
    fun `short strip periods keep four dp and stay inside the track`() {
        // 24 h over 300 px: a 2-minute period is 0.4 px wide.
        val r = HistoryChartMath.stripRects(listOf(Span(6 * hour, 6 * hour + 2 * min)), 0, 24 * hour, 46f, 300f)
        assertEquals(1, r.size)
        assertEquals(4f, r[0].width, 0.001f)
        assertEquals(46f + 75f, r[0].x, 0.001f)
        // At the very end the rectangle slides left instead of running off the track.
        val end = HistoryChartMath.stripRects(listOf(Span(24 * hour - min, 24 * hour)), 0, 24 * hour, 46f, 300f)
        assertEquals(46f + 300f, end[0].x + end[0].width, 0.001f)
        assertEquals(4f, end[0].width, 0.001f)
    }

    @Test
    fun `long strip periods keep their real width and outside periods are dropped`() {
        val r = HistoryChartMath.stripRects(
            listOf(Span(0, 12 * hour), Span(-5 * hour, -2 * hour), Span(20 * hour, 30 * hour)), 0, 24 * hour, 0f, 240f,
        )
        assertEquals(2, r.size)
        assertEquals(120f, r[0].width, 0.001f)
        assertEquals(40f, r[1].width, 0.001f) // 20 h..24 h of 24 h over 240 px
    }

    @Test
    fun `charging periods report the gain and chip only from one hour`() {
        val pts = listOf(p(0, 20), p(30 * min, 50, true), p(50 * min, 70, true), p(70 * min, 80, true), p(90 * min, 90, true), p(5 * hour, 70), p(5 * hour + 10 * min, 60, true), p(5 * hour + 20 * min, 64, true))
        val spans = DrainMath.spans(pts) { it.charging }
        val periods = HistoryChartMath.chargePeriods(pts, spans)
        assertEquals(2, periods.size)
        assertEquals(40, periods[0].gain)
        assertEquals(60 * min, periods[0].durationMs)
        assertTrue(periods[0].labelled)
        assertEquals(4, periods[1].gain)
        assertFalse(periods[1].labelled)
    }

    @Test
    fun `a long period that did not gain gets no chip`() {
        val pts = (0..12).map { p(it * 10 * min, 80, true) }
        val periods = HistoryChartMath.chargePeriods(pts, DrainMath.spans(pts) { it.charging })
        assertEquals(1, periods.size)
        assertFalse(periods[0].labelled)
    }

    @Test
    fun `level is interpolated between readings`() {
        val pts = listOf(p(0, 40), p(100 * min, 60))
        assertEquals(50f, HistoryChartMath.levelAt(pts, 50 * min), 0.001f)
        assertEquals(40f, HistoryChartMath.levelAt(pts, -5), 0.001f)
        assertEquals(60f, HistoryChartMath.levelAt(pts, 5 * hour), 0.001f)
    }

    @Test
    fun `daily totals split charged and used points per day`() {
        val day = 24 * hour
        val pts = listOf(
            p(2 * hour, 100), p(2 * hour + 10 * min, 90), p(2 * hour + 20 * min, 80), // day 0: used 20
            p(18 * hour, 40), p(18 * hour + 10 * min, 50, true), p(18 * hour + 20 * min, 60, true), // day 0: charged 20
            p(day + hour, 70), p(day + hour + 10 * min, 66),                     // long gaps skipped, then used 4 on day 1
        )
        val t = HistoryChartMath.dailyTotals(pts, 0, 2, utc)
        assertEquals(2, t.size)
        assertEquals(0L, t[0].dayStartMs)
        assertEquals(day, t[1].dayStartMs)
        assertEquals(20.0, t[0].chargedPct, 0.001)
        assertEquals(20.0, t[0].usedPct, 0.001)
        assertEquals(0.0, t[1].chargedPct, 0.001)
        assertEquals(4.0, t[1].usedPct, 0.001)
    }

    @Test
    fun `daily totals ignore readings outside the window`() {
        val t = HistoryChartMath.dailyTotals(listOf(p(-2 * hour, 90), p(-2 * hour + 10 * min, 80)), 0, 3, utc)
        assertTrue(t.all { it.chargedPct == 0.0 && it.usedPct == 0.0 })
    }

    @Test
    fun `wear adds up the corrected model over sessions`() {
        val rows = listOf(SessionRow(0, 1, 20, 80, null, false), SessionRow(2, 3, 50, 100, null, false), SessionRow(4, 5, 60, 40, null, false))
        val expected = WearModel.wear(20, 80) + WearModel.wear(50, 100)
        assertEquals(expected, HistoryChartMath.wearCycles(rows), 1e-9)
    }

    @Test
    fun `bluetooth dots are one per reading inside the window`() {
        val pts = listOf(p(5 * hour, 61), p(hour, 64), p(hour, 63), p(30 * hour, 50), p(12 * hour, 60))
        val dots = HistoryChartMath.bluetoothDots(pts, 0, 24 * hour)
        assertEquals(listOf(hour, 5 * hour, 12 * hour), dots.map { it.timestampMs })
        assertEquals(listOf(63, 61, 60), dots.map { it.level })
    }

    @Test
    fun `only phones and watches are not bluetooth`() {
        assertFalse(HistoryChartMath.isBluetooth(DeviceKind.PHONE))
        assertFalse(HistoryChartMath.isBluetooth(DeviceKind.WATCH))
        assertTrue(HistoryChartMath.isBluetooth(DeviceKind.EARBUDS))
        assertTrue(HistoryChartMath.isBluetooth(DeviceKind.CONTROLLER))
    }

    @Test
    fun `bar axis rounds up to fifty with a floor of one hundred`() {
        assertEquals(100, HistoryChartMath.barAxisMax(30.0))
        assertEquals(200, HistoryChartMath.barAxisMax(180.0))
        assertEquals(150, HistoryChartMath.barAxisMax(101.0))
    }
}
