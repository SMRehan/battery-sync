package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrainMathTest {
    private fun s(min: Int, level: Int, charging: Boolean = false, screen: Boolean? = null) =
        ReadingPoint(min * 60_000L, level, charging, screen)

    @Test fun totalsSplitByScreen() {
        val samples = listOf(s(0, 90, screen = true), s(10, 86, screen = true), s(20, 84, screen = false), s(30, 83, screen = false))
        val t = DrainMath.totals(samples)
        assertEquals(7.0, t.totalPct, 0.0)
        assertEquals(6.0, t.screenOnPct, 0.0) // first two pairs start with screen on
        assertEquals(1.0, t.screenOffPct, 0.0)
        assertEquals(30 * 60_000L, t.dischargeMs)
        assertEquals(20 * 60_000L, t.screenOnDischargeMs)
        assertTrue(t.hasScreenData)
    }

    @Test fun chargingAndHolesAreSkipped() {
        val samples = listOf(s(0, 50), s(10, 48), s(20, 60, charging = true), s(30, 70, charging = true), s(200, 40))
        val t = DrainMath.totals(samples)
        assertEquals(2.0, t.totalPct, 0.0)
        assertFalse(t.hasScreenData)
    }

    @Test fun chargingSpans() {
        val samples = listOf(s(0, 50), s(10, 52, charging = true), s(20, 60, charging = true), s(30, 59), s(40, 58))
        val spans = DrainMath.spans(samples) { it.charging }
        assertEquals(listOf(Span(10 * 60_000L, 30 * 60_000L)), spans)
    }

    @Test fun spansBreakOnHoles() {
        val samples = listOf(s(0, 50, screen = true), s(5, 49, screen = true), s(120, 40, screen = true), s(125, 39, screen = false))
        val spans = DrainMath.spans(samples) { it.screenOn == true }
        assertEquals(2, spans.size)
    }

    @Test fun sessionsMergeStoredAndDerived() {
        val samples = listOf(s(0, 50), s(10, 52, charging = true), s(20, 60, charging = true), s(30, 59), s(100, 59), s(110, 60, charging = true), s(120, 66, charging = true))
        val stored = listOf(SessionRow(10 * 60_000L, 30 * 60_000L, 51, 60, 1500.0, false))
        val rows = DrainMath.mergeSessions(stored, samples, nowMs = 121 * 60_000L)
        assertEquals(2, rows.size)
        // Newest first: the derived one is still charging.
        assertTrue(rows[0].ongoing)
        assertEquals(60, rows[0].startLevel)
        assertEquals(66, rows[0].endLevel)
        assertNull(rows[0].mah)
        assertEquals(1500.0, rows[1].mah!!, 0.0)
    }

    @Test fun flickerIsNotASession() {
        val samples = listOf(s(0, 90), s(10, 90, charging = true), s(12, 90, charging = true), s(13, 90), s(60, 89))
        assertEquals(0, DrainMath.mergeSessions(emptyList(), samples, nowMs = 90 * 60_000L).size)
    }

    @Test fun downsampleKeepsEndsAndLimits() {
        val samples = (0..999).map { s(it, 100 - it / 20) }
        val d = DrainMath.downsample(samples, 100)
        assertTrue(d.size <= 101)
        assertEquals(samples.last(), d.last())
        assertEquals(samples, DrainMath.downsample(samples, 5000))
    }
}

class AppUsageMathTest {
    private fun ev(pkg: String, act: String, type: Int, min: Int) = AppEvent(pkg, act, type, min * 60_000L)

    @Test fun foregroundFromEvents() {
        val events = listOf(
            ev("a", "A1", AppEvent.START, 0), ev("a", "A2", AppEvent.START, 5), ev("a", "A1", AppEvent.STOP, 5), ev("a", "A2", AppEvent.STOP, 10),
            ev("b", "B1", AppEvent.START, 20), // still open at the end of the window
            ev("b", "B1", AppEvent.STOP, 90), // after the window
        )
        val fg = AppUsageMath.foregroundMs(events, 0, 60 * 60_000L)
        assertEquals(10 * 60_000L, fg["a"])
        assertEquals(40 * 60_000L, fg["b"])
    }

    @Test fun appOpenAtWindowStartAndDuplicateStops() {
        val events = listOf(
            ev("a", "A1", AppEvent.STOP, 5), // open since the window began
            ev("b", "B1", AppEvent.START, 10), ev("b", "B1", AppEvent.STOP, 20), ev("b", "B1", AppEvent.STOP, 20), // paused then stopped
        )
        val fg = AppUsageMath.foregroundMs(events, 0, 60 * 60_000L)
        assertEquals(5 * 60_000L, fg["a"])
        assertEquals(10 * 60_000L, fg["b"])
    }

    @Test fun estimateSharesScreenOnDrain() {
        // 20 points lost in 100 screen-on minutes on battery ⇒ 0.2 points a minute.
        val totals = DrainTotals(30.0, 20.0, 10.0, 600 * 60_000L, 100 * 60_000L, 100 * 60_000L, true)
        val e = AppUsageMath.estimate(mapOf("a" to 60 * 60_000L, "b" to 40 * 60_000L, "c" to 5_000L), totals, 4000.0)
        assertEquals(listOf("a", "b"), e.apps.map { it.pkg })
        assertEquals(12.0, e.apps[0].pct, 1e-9)
        assertEquals(8.0, e.apps[1].pct, 1e-9)
        assertEquals(480.0, e.apps[0].mah!!, 1e-6)
        assertEquals(10.0, e.otherPct, 1e-9)
        assertEquals(1200.0, e.totalMah!!, 1e-6)
    }

    @Test fun estimateIsCappedAndScaledForCharging() {
        // Half of the screen-on time happened on the charger, so foreground counts half.
        val totals = DrainTotals(10.0, 5.0, 5.0, 100 * 60_000L, 25 * 60_000L, 50 * 60_000L, true)
        val e = AppUsageMath.estimate(mapOf("a" to 50 * 60_000L), totals, null)
        assertEquals(5.0, e.apps[0].pct, 1e-9)
        assertNull(e.apps[0].mah)
        // Foreground larger than the whole window: never above what was drained.
        val big = AppUsageMath.estimate(mapOf("a" to 9_000 * 60_000L), totals, null)
        assertEquals(10.0, big.apps[0].pct, 1e-9)
        assertEquals(0.0, big.otherPct, 1e-9)
    }

    @Test fun noScreenDataFallsBackToAllDischarge() {
        val totals = DrainTotals(12.0, 0.0, 0.0, 120 * 60_000L, 0, 0, false)
        val e = AppUsageMath.estimate(mapOf("a" to 60 * 60_000L), totals, null)
        assertEquals(6.0, e.apps[0].pct, 1e-9)
    }

    private val checkin = """
        9,0,i,uid,10131,com.example.chat
        9,0,i,uid,10131,com.example.chat.extra
        9,0,i,uid,1000,android
        9,0,i,uid,10200,com.example.maps
        9,0,l,bt,0,6263665,6032225,8028537,7797097,1795840950800,2083669,1852231,3950,3944000,3950000,0
        9,0,l,pws,4000,100,100,100
        9,0,l,pwi,scrn,47.4,1,0,0
        9,1000,l,pwi,uid,40.0,1,0,0
        9,10131,l,pwi,uid,30.0,0,0,1.0
        9,10200,l,pwi,uid,10.0,0,0,1.0
        9,10200,l,pwi,uid,0.0,0,0,1.0
    """.trimIndent()

    @Test fun parsesCheckin() {
        val m = AppUsageMath.parseCheckin(checkin)!!
        assertEquals(4000.0, m.capacityMah, 0.0)
        assertEquals(100.0, m.totalMah, 0.0)
        assertEquals(1795840950800L, m.sinceMs)
        assertEquals("com.example.chat", m.packagesByUid[10131])
        val e = AppUsageMath.measured(m)
        assertEquals(listOf("com.example.chat", "com.example.maps"), e.apps.map { it.pkg })
        assertEquals(0.75, e.apps[0].pct, 1e-9) // 30 mAh of 4000
        assertTrue(e.apps[0].measured)
        assertEquals(2.5, e.totalPct, 1e-9)
        assertEquals(1.5, e.otherPct, 1e-9)
        assertNotNull(e.totalMah)
        assertNull(AppUsageMath.parseCheckin("nothing useful"))
    }
}
