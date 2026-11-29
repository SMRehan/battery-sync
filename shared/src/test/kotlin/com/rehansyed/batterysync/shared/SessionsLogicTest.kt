package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SessionsLogicTest {
    private val min = 60_000L
    private val day = 24 * 60 * min
    private val utc = ZoneId.of("UTC")

    private fun p(m: Long, level: Int, charging: Boolean = false, screen: Boolean? = null, temp: Float? = null) =
        ReadingPoint(m * min, level, charging, screen, temp)

    @Test
    fun `a long non-charging run with a drop is a discharge`() {
        val pts = listOf(p(0, 90), p(15, 88), p(30, 85), p(45, 84))
        val d = SessionsLogic.discharges(pts, nowMs = 10 * day, capacityMah = 5000.0)
        assertEquals(1, d.size)
        assertEquals(SessionKind.DISCHARGE, d[0].kind)
        assertEquals(90, d[0].startLevel)
        assertEquals(84, d[0].endLevel)
        assertEquals(6, d[0].pct)
        assertEquals(300.0, d[0].mah!!, 0.001)
    }

    @Test
    fun `runs under 20 minutes or without a drop are not discharges`() {
        assertTrue(SessionsLogic.discharges(listOf(p(0, 90), p(10, 88), p(19, 87)), 10 * day).isEmpty())
        assertTrue(SessionsLogic.discharges(listOf(p(0, 90), p(15, 90), p(30, 90)), 10 * day).isEmpty())
    }

    @Test
    fun `charging splits discharges and a long gap ends a run`() {
        val pts = listOf(
            p(0, 90), p(30, 80), p(60, 70),
            p(61, 70, charging = true), p(90, 80, charging = true),
            p(91, 80), p(130, 75),
            p(300, 70), p(340, 60),
        )
        val d = SessionsLogic.discharges(pts, 10 * day)
        // 0-60 (drop 20), 91-130 (drop 5), 300-340 (drop 10; the 170 min hole ends the run before it)
        assertEquals(3, d.size)
        assertEquals(listOf(300L * min, 91L * min, 0L), d.map { it.startMs })
        assertNull(d[0].mah)
    }

    @Test
    fun `items merges charges and discharges newest first`() {
        val pts = listOf(p(0, 90), p(30, 80), p(60, 70), p(61, 70, true), p(70, 75, true), p(80, 80, true), p(90, 85, true))
        val items = SessionsLogic.items(emptyList(), pts, 10 * day, null)
        assertEquals(listOf(SessionKind.CHARGE, SessionKind.DISCHARGE), items.map { it.kind })
        assertEquals("c${61 * min}", items[0].id)
    }

    @Test
    fun `week bars add charged and used points per day`() {
        val now = ZonedDateTime.of(2026, 11, 28, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        fun at(daysAgo: Int, hour: Int) = ZonedDateTime.of(2026, 11, 28, hour, 0, 0, 0, utc).minusDays(daysAgo.toLong()).toInstant().toEpochMilli()
        val items = listOf(
            SessionItem(SessionKind.CHARGE, at(0, 8), at(0, 9), 50, 80, null),
            SessionItem(SessionKind.DISCHARGE, at(0, 10), at(0, 11), 80, 70, null),
            SessionItem(SessionKind.CHARGE, at(0, 6), at(0, 7), 20, 30, null),
            SessionItem(SessionKind.DISCHARGE, at(6, 10), at(6, 12), 90, 60, null),
            SessionItem(SessionKind.DISCHARGE, at(7, 10), at(7, 12), 90, 10, null), // outside the week
        )
        val w = SessionsLogic.week(items, now, utc)
        assertEquals(7, w.bars.size)
        assertEquals(at(6, 0).let { it - it % day }, w.bars.first().dayStartMs)
        assertEquals(40, w.bars.last().chargedPct)
        assertEquals(10, w.bars.last().usedPct)
        assertEquals(30, w.bars.first().usedPct)
        assertEquals(40, w.chargedPct)
        assertEquals(40, w.usedPct)
        assertEquals(WearModel.wear(50, 80) + WearModel.wear(20, 30), w.wearCycles, 1e-9)
    }

    @Test
    fun `groupByDay puts newest day first`() {
        val a = SessionItem(SessionKind.CHARGE, 10 * day + 5, 10 * day + 9, 10, 20, null)
        val b = SessionItem(SessionKind.DISCHARGE, 9 * day + 5, 9 * day + 9, 30, 20, null)
        val c = SessionItem(SessionKind.DISCHARGE, 10 * day + 1, 10 * day + 3, 50, 40, null)
        val g = SessionsLogic.groupByDay(listOf(b, c, a), utc)
        assertEquals(2, g.size)
        assertEquals(listOf(a, c), g[0].items)
        assertEquals(listOf(b), g[1].items)
    }

    @Test
    fun `screen split separates on and off time and points`() {
        val pts = listOf(p(0, 90, screen = true), p(20, 86, screen = true), p(40, 84, screen = false), p(60, 80, screen = false))
        val s = SessionsLogic.split(pts, 0, 60 * min, charge = false)
        assertTrue(s.known)
        // Each interval takes the screen state of the reading that starts it.
        assertEquals(40 * min, s.onMs)
        assertEquals(20 * min, s.offMs)
        assertEquals(6.0, s.onPct, 1e-9)
        assertEquals(4.0, s.offPct, 1e-9)
        assertEquals(9.0, SessionsLogic.ratePerHour(s.onPct, s.onMs)!!, 1e-9)
        assertEquals(2.0 / 3, s.onShare, 1e-9)
        assertFalse(SessionsLogic.split(listOf(p(0, 90), p(30, 80)), 0, 30 * min, false).known)
    }

    @Test
    fun `charge split counts gained points`() {
        val pts = listOf(p(0, 50, true, true), p(10, 53, true, true), p(20, 60, true, false))
        val s = SessionsLogic.split(pts, 0, 20 * min, charge = true)
        assertEquals(10.0, s.onPct, 1e-9)
        assertEquals(0.0, s.offPct, 1e-9)
    }

    @Test
    fun `stats take current and temperature from the window`() {
        val pts = listOf(
            SessionPoint(0, 50, true, true, 30f, 400),
            SessionPoint(10 * min, 52, true, false, 31f, 1400),
            SessionPoint(99 * min, 60, true, false, 45f, 9000),
        )
        val s = SessionsLogic.stats(pts, 0, 20 * min, charge = true)
        assertEquals(900, s.avgCurrentMa)
        assertEquals(1400, s.peakCurrentMa)
        assertEquals(400, s.screenOnAvgCurrentMa)
        assertEquals(31f, s.peakTempC)
        val d = SessionsLogic.stats(listOf(SessionPoint(0, 80, false, true, null, -500), SessionPoint(min, 79, false, true, null, -300)), 0, min, charge = false)
        assertEquals(-500, d.peakCurrentMa)
    }

    @Test
    fun `text lines match the design`() {
        val c = SessionItem(SessionKind.CHARGE, 0, 9 * min, 90, 93, 69.0)
        assertEquals("Charged for 9 min · 90% → 93%", SessionsLogic.title(c))
        assertEquals("+3%", SessionsLogic.deltaText(c))
        assertEquals("+69 mAh · wear ${"%.2f".format(java.util.Locale.ENGLISH, c.wear)} cycles · up to 31.0\u00A0°C", SessionsLogic.subLine(c, null, 31f))
        val d = SessionItem(SessionKind.DISCHARGE, 0, 104 * min, 98, 84, 492.0)
        assertEquals("Used for 1 h 44 min · 98% → 84%", SessionsLogic.title(d))
        assertEquals("−14%", SessionsLogic.deltaText(d))
        val split = ScreenSplit(37 * min, 67 * min, 5.0, 9.0, true)
        assertEquals("Screen on 37 min (35%) · −492 mAh", SessionsLogic.subLine(d, split, null))
    }

    private fun assertFalse(b: Boolean) = assertTrue(!b)

    // ---- wear ----

    private fun ws(startDaysAgo: Double, from: Int, to: Int, mah: Double? = null, now: Long = 100 * day): WearSession {
        val s = now - (startDaysAgo * day).toLong()
        return WearSession(s, s + 30 * min, from, to, mah)
    }

    @Test
    fun `wear per day divides by the days covered`() {
        val now = 100 * day
        val sessions = listOf(ws(3.0, 0, 100), ws(2.0, 0, 100), ws(40.0, 0, 100))
        // Past 7 days: two full cycles over 7 days.
        assertEquals(2.0 / 7, WearStats.perDay(sessions, 7, now), 0.01)
        // First use 40 days ago: the 30-day window is 30 days, the year window is 40.
        val tiles = WearStats.tiles(sessions, now)
        assertEquals(4, tiles.size)
        assertEquals(2.0, tiles[1].cycles, 0.01)
        assertEquals(3.0, tiles[2].cycles, 0.01)
        assertEquals(3.0 / 40, tiles[2].perDay, 0.01)
        assertEquals(3.0, tiles[3].cycles, 0.01)
    }

    @Test
    fun `a new user's wear per day uses the days of data`() {
        val now = 100 * day
        val sessions = listOf(ws(1.0, 0, 100))
        assertEquals(1.0, WearStats.perDay(sessions, 7, now), 0.02)
        assertEquals(1, WearStats.daysOfData(sessions, now))
        assertEquals(0.0, WearStats.perDay(emptyList(), 7, now), 0.0)
    }

    @Test
    fun `capacity points keep long charges and drop implausible ones`() {
        val sessions = listOf(
            ws(5.0, 24, 100, 3200.0), // 4210 mAh
            ws(4.0, 50, 90, 1600.0), // gain 40: too short
            ws(3.0, 10, 80, null), // no charge amount
            ws(2.0, 10, 80, 100.0), // 143 mAh: implausible
            ws(1.0, 20, 100, 3400.0), // 4250
        )
        val pts = WearStats.capacityPoints(sessions, 4575.0)
        assertEquals(2, pts.size)
        assertEquals(3200.0 / 0.76, pts[0].capacityMah, 0.01)
        assertEquals(3200.0 / 0.76 / 4575.0 * 100, pts[0].healthPct!!, 0.01)
        assertTrue(pts[0].endMs < pts[1].endMs)
        // Without a design capacity the implausible one is kept.
        assertEquals(3, WearStats.capacityPoints(sessions, null).size)
        assertNull(WearStats.capacityPoints(sessions, null)[0].healthPct)
    }

    @Test
    fun `trend is a least squares line`() {
        val t0 = 100 * day
        val pts = (0..4).map { CapacityPoint(t0 + it * 10 * day, 4500.0 - 10.0 * it * 10, 0.0, 0, 100, null) }
        val tr = WearStats.trend(pts)!!
        assertEquals(-10.0, tr.slopeMahPerDay, 1e-6)
        assertEquals(4500.0, tr.valueAt(t0), 1e-6)
        assertEquals(4400.0, tr.valueAt(t0 + 10 * day), 1e-6)
        assertNull(WearStats.trend(pts.take(2)))
        assertNull(WearStats.trend(List(4) { CapacityPoint(t0, 4000.0, 0.0, 0, 100, null) }))
        assertNotNull(WearStats.trend(pts.take(3)))
    }

    @Test
    fun `cumulative wear starts at zero and only grows`() {
        val now = 100 * day
        val s = listOf(ws(10.0, 0, 50), ws(5.0, 50, 100), ws(80.0, 0, 100))
        val c = WearStats.cumulative(s, now - 30 * day)
        assertEquals(3, c.size)
        assertEquals(0.0, c[0].cycles, 0.0)
        assertEquals(WearModel.wear(0, 50), c[1].cycles, 1e-9)
        assertEquals(1.0, c[2].cycles, 1e-9)
        assertEquals(2, WearStats.inRange(s, WearRange.QUARTER, now).size.coerceAtMost(2))
        assertEquals(3, WearStats.inRange(s, WearRange.ALL, now).size)
    }
}
