package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SummariesTest {
    private val min = 60_000L
    private val utc = ZoneId.of("UTC")
    private fun at(y: Int, mo: Int, d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(y, mo, d, h, m, 0, 0, utc).toInstant().toEpochMilli()

    @Test fun totalsCountUseChargesAndScreen() {
        val p = listOf(
            ReadingPoint(0, 90, false, true),
            ReadingPoint(10 * min, 80, false, true),
            ReadingPoint(20 * min, 70, false, false),
            ReadingPoint(30 * min, 40, true, false),
            ReadingPoint(40 * min, 80, true, false),
            ReadingPoint(50 * min, 78, false, false),
        )
        val t = Summaries.totals(p, 0, 60 * min)
        // 20 points used before the charge; the reading after it is the run's last pair.
        assertEquals(20, t.usedPct)
        assertEquals(1, t.charges)
        assertEquals(20 * min, t.screenOnMs)
        assertEquals(WearModel.wear(40, 80), t.wearCycles, 1e-9)
    }

    @Test fun trickleChargeIsNotACharge() {
        val p = listOf(ReadingPoint(0, 50, false, null), ReadingPoint(min, 51, true, null), ReadingPoint(2 * min, 53, true, null))
        assertEquals(0, Summaries.totals(p, 0, 3 * min).charges)
        assertEquals(null, Summaries.totals(p, 0, 3 * min).screenOnMs)
    }

    @Test fun dailyText() {
        assertEquals(
            "Today: used 31 %, charged 2 times, screen on 4 h 12 min, health 87 %",
            Summaries.dailyText(PeriodTotals(31, 2, (4 * 60 + 12) * min, 0.5), 87.4f),
        )
        assertEquals("Today: used 5 %, not charged", Summaries.dailyText(PeriodTotals(5, 0, null, 0.0), null))
        assertEquals("Today: used 5 %, charged once", Summaries.dailyText(PeriodTotals(5, 1, null, 0.0), null))
    }

    @Test fun weeklyText() {
        assertEquals(
            "This week: used 212 %, charged 9 times (last week 8), screen on 26 h 40 min, wear 6.3 cycles",
            Summaries.weeklyText(PeriodTotals(212, 9, (26 * 60 + 40) * min, 6.3), PeriodTotals(0, 8, null, 0.0)),
        )
    }

    @Test fun nextDaily() {
        assertEquals(at(2026, 11, 28, 21), Summaries.nextDaily(at(2026, 11, 28, 9), utc))
        assertEquals(at(2026, 11, 29, 21), Summaries.nextDaily(at(2026, 11, 28, 21), utc))
        assertEquals(at(2026, 11, 29, 21), Summaries.nextDaily(at(2026, 11, 28, 23, 59), utc))
    }

    @Test fun nextWeekly() {
        // 2026-11-27 is a Friday.
        assertEquals(at(2026, 11, 27, 18), Summaries.nextWeekly(at(2026, 11, 26, 10), utc))
        assertEquals(at(2026, 11, 27, 18), Summaries.nextWeekly(at(2026, 11, 27, 17, 59), utc))
        assertEquals(at(2026, 12, 4, 18), Summaries.nextWeekly(at(2026, 11, 27, 18), utc))
        assertEquals(at(2026, 12, 4, 18), Summaries.nextWeekly(at(2026, 11, 28, 9), utc))
    }
}
