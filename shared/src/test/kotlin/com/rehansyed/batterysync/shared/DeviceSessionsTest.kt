package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSessionsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val now = 100 * hour

    private fun p(m: Long, level: Int, charging: Boolean) = ReadingPoint(m * min, level, charging, null)

    private fun r(
        m: Long, level: Int = 50, charging: Boolean = false,
        l: Int? = null, rt: Int? = null, c: Int? = null, lc: Boolean? = null, rc: Boolean? = null, cc: Boolean? = null,
    ) = SessionReading(m * min, level, charging, l, rt, c, lc, rc, cc)

    @Test
    fun `a watch charge from readings gives gain duration rate and wear`() {
        val pts = listOf(p(0, 20, false), p(10, 22, true), p(40, 45, true), p(70, 70, true), p(100, 92, true), p(110, 100, false))
        val items = DeviceSessions.charges(pts, now)
        assertEquals(1, items.size)
        val c = items[0]
        assertEquals(10 * min, c.startMs)
        assertEquals(110 * min, c.endMs)
        assertEquals(22, c.startLevel)
        assertEquals(100, c.endLevel)
        assertEquals(78, c.pct)
        assertFalse(c.ongoing)
        assertEquals(78.0 / (100.0 / 60.0), DeviceSessions.ratePerHour(c)!!, 0.01)
        assertTrue(c.wear > 0.0)
    }

    @Test
    fun `a charge backfilled with a hole between charging readings is one session`() {
        // Offline backlog: readings at 22:00 and 00:30 are charging, nothing between.
        val pts = listOf(p(0, 30, true), p(15, 35, true), p(165, 90, true), p(180, 100, false))
        val items = DeviceSessions.charges(pts, now)
        assertEquals(1, items.size)
        assertEquals(30, items[0].startLevel)
        assertEquals(100, items[0].endLevel)
        assertEquals(180 * min, items[0].endMs)
    }

    @Test
    fun `a hole over the limit or a fall across it splits the charge`() {
        val longHole = listOf(p(0, 30, true), p(20, 40, true), p(20 + 4 * 60, 60, true), p(20 + 4 * 60 + 30, 80, true))
        assertEquals(2, DeviceSessions.charges(longHole, now).size)
        // A level fall across a shorter hole means a discharge was missed: two charges, not one big one.
        val fall = listOf(p(0, 30, true), p(30, 80, true), p(150, 40, true), p(180, 90, true))
        val items = DeviceSessions.charges(fall, now)
        assertEquals(2, items.size)
        assertEquals(40, items[0].startLevel)
        assertEquals(90, items[0].endLevel)
        assertEquals(80, items[1].endLevel)
    }

    @Test
    fun `minimum length and gain filters drop flicker and flat charges`() {
        // 3 minutes, +1 point: a flicker.
        assertTrue(DeviceSessions.charges(listOf(p(0, 50, true), p(3, 51, true), p(4, 51, false)), now).isEmpty())
        // 20 minutes, no gain.
        assertTrue(DeviceSessions.charges(listOf(p(0, 100, true), p(10, 100, true), p(20, 100, true), p(30, 100, false)), now).isEmpty())
        // A short but real charge (+3 in 4 minutes) stays.
        assertEquals(1, DeviceSessions.charges(listOf(p(0, 50, true), p(4, 53, true), p(5, 53, false)), now).size)
    }

    @Test
    fun `a charge in progress is ongoing only while the last reading is fresh`() {
        val pts = listOf(p(0, 40, false), p(10, 41, true), p(40, 60, true))
        val fresh = DeviceSessions.charges(pts, 50 * min)
        assertEquals(1, fresh.size)
        assertTrue(fresh[0].ongoing)
        assertEquals(60, fresh[0].endLevel)
        assertNull(DeviceSessions.ratePerHour(fresh[0]))
        val stale = DeviceSessions.charges(pts, 40 * min + 2 * hour)
        assertFalse(stale[0].ongoing)
    }

    @Test
    fun `a final reading far later at the same level does not stretch the charge`() {
        val pts = listOf(p(0, 40, true), p(30, 70, true), p(180, 70, false))
        val c = DeviceSessions.charges(pts, now).single()
        assertEquals(30 * min, c.endMs)
        // The same later reading at a higher level is evidence it went on charging.
        val c2 = DeviceSessions.charges(listOf(p(0, 40, true), p(30, 70, true), p(180, 100, false)), now).single()
        assertEquals(180 * min, c2.endMs)
        assertEquals(100, c2.endLevel)
    }

    @Test
    fun `reconnects close together are joined`() {
        val pts = listOf(p(0, 40, true), p(10, 50, true), p(11, 50, false), p(13, 50, true), p(30, 70, true), p(40, 70, false))
        val items = DeviceSessions.charges(pts, now)
        assertEquals(1, items.size)
        assertEquals(40, items[0].startLevel)
    }

    @Test
    fun `earbuds parts get their own sessions from their own levels and flags`() {
        val readings = listOf(
            r(0, l = 20, rt = 30, c = 80, lc = false, rc = false, cc = false),
            r(10, l = 25, rt = 34, c = 80, lc = true, rc = true, cc = false),
            r(40, l = 60, rt = 70, c = 78, lc = true, rc = true, cc = false),
            r(70, l = 100, rt = 100, c = 70, lc = false, rc = false, cc = false),
            // The case goes on its charger later.
            r(200, l = 90, rt = 95, c = 30, lc = false, rc = false, cc = true),
            r(260, l = 90, rt = 95, c = 70, lc = false, rc = false, cc = true),
            r(300, l = 90, rt = 95, c = 100, lc = false, rc = false, cc = false),
        )
        val deviceId = "AA:BB"
        val subjects = DeviceSessions.subjects(deviceId, true, readings)
        assertEquals(listOf(BudPart.LEFT, BudPart.RIGHT, BudPart.CASE), subjects.map { it.part })
        val left = DeviceSessions.charges(subjects[0], readings, now).single()
        assertEquals(25, left.startLevel)
        assertEquals(100, left.endLevel)
        val right = DeviceSessions.charges(subjects[1], readings, now).single()
        assertEquals(34, right.startLevel)
        assertEquals(100, right.endLevel)
        val case = DeviceSessions.charges(subjects[2], readings, now).single()
        assertEquals(30, case.startLevel)
        assertEquals(100, case.endLevel)
        assertEquals(200 * min, case.startMs)
    }

    @Test
    fun `a part without a level is skipped and its flag alone is no evidence`() {
        val readings = listOf(
            r(0, l = 50, lc = false), r(10, l = 55, rt = null, lc = true, rc = true), r(40, l = 80, lc = true), r(60, l = 90, lc = false),
        )
        val subjects = DeviceSessions.subjects("x", true, readings)
        assertEquals(listOf(BudPart.LEFT), subjects.map { it.part })
        assertEquals(1, DeviceSessions.charges(subjects[0], readings, now).size)
    }

    @Test
    fun `earbuds without any part level fall back to the device and other devices are whole`() {
        val readings = listOf(r(0, level = 40, charging = true), r(30, level = 60, charging = true), r(50, level = 65, charging = false))
        val buds = DeviceSessions.subjects("x", true, readings)
        assertEquals(listOf(SessionSubject("x")), buds)
        assertEquals(1, DeviceSessions.charges(buds.single(), readings, now).size)
        assertEquals(listOf(SessionSubject("watch")), DeviceSessions.subjects("watch", false, readings))
    }

    @Test
    fun `subject keys round trip`() {
        listOf(SessionSubject("watch"), SessionSubject("AA:BB:CC", BudPart.CASE), SessionSubject("a#b", BudPart.LEFT)).forEach {
            assertEquals(it, SessionSubject.parse(it.key))
        }
        assertEquals(SessionSubject("x#odd"), SessionSubject.parse("x#odd"))
    }

    @Test
    fun `totals and text`() {
        val pts = listOf(
            p(0, 20, true), p(60, 80, false),
            p(1000, 10, true), p(1030, 40, true), p(1060, 70, false),
        )
        val items = DeviceSessions.charges(pts, now + 100 * hour)
        assertEquals(2, items.size)
        val t = DeviceSessions.totals(items)
        assertEquals(2, t.count)
        assertEquals(60 + 60, t.gainedPct)
        assertEquals(60.0, t.avgRatePerHour!!, 0.01)
        assertTrue(DeviceSessions.totalsText(t).startsWith("2 charges · 120% gained"))
        assertTrue(DeviceSessions.subLine(items.last()).startsWith("+60% · 60% per hour · wear "))
        assertEquals(1, DeviceSessions.totals(items, sinceMs = 500 * min).count)
    }
}
