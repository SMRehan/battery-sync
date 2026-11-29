package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchAppsTest {
    private val now = 1_000_000_000_000L
    private val h = 3_600_000L

    private fun app(i: Int, pct: Double = i / 10.0) =
        WatchAppUsage("com.example.app$i", "App number $i with a rather long label", i * 60_000L, pct, measured = i % 2 == 0)

    private fun summary(hours: Int, n: Int, status: WatchAppsStatus = WatchAppsStatus.ESTIMATE) =
        WatchAppsSummary(status = status, periodHours = hours, generatedAtMs = now, apps = (1..n).map { app(it) })

    @Test fun roundTrip() {
        val list = listOf(summary(24, 5, WatchAppsStatus.MEASURED), summary(168, 3), WatchAppsSummary(status = WatchAppsStatus.NOT_GRANTED, periodHours = 24, generatedAtMs = now))
        val back = Protocol.decodeWatchApps(Protocol.encodeWatchApps(list))
        // Small lists are sent as they are, only ordered by battery.
        assertEquals(list.map { it.copy(apps = it.apps.sortedByDescending { a -> a.estimatedPct }) }, back)
    }

    @Test fun corruptDataDecodesToEmpty() {
        assertTrue(Protocol.decodeWatchApps("nope".toByteArray()).isEmpty())
    }

    @Test fun truncatesToTwentyApps() {
        val s = WatchAppsLogic.truncate(summary(24, 100))
        assertEquals(20, s.apps.size)
        assertEquals(10.0, s.apps.first().estimatedPct, 0.0)
    }

    @Test fun staysUnder100Kb() {
        val huge = (1..500).map { WatchAppUsage("p".repeat(5_000) + it, "L".repeat(5_000), it.toLong(), it.toDouble()) }
        val list = listOf(
            WatchAppsSummary(status = WatchAppsStatus.ESTIMATE, periodHours = 24, generatedAtMs = now, apps = huge),
            WatchAppsSummary(status = WatchAppsStatus.ESTIMATE, periodHours = 168, generatedAtMs = now, apps = huge),
        )
        val bytes = Protocol.encodeWatchApps(list)
        assertTrue(bytes.size <= 100_000)
        val back = Protocol.decodeWatchApps(bytes)
        assertEquals(2, back.size)
        assertTrue(back.all { it.apps.size <= 20 && it.apps.isNotEmpty() })
        // Strings are cut, the biggest app survives.
        assertEquals(60, back[0].apps[0].label.length)
        assertEquals(500.0, back[0].apps[0].estimatedPct, 0.0)
    }

    @Test fun dropsAppsWhenStillTooBig() {
        val list = listOf(summary(24, 20), summary(168, 20))
        val bytes = Protocol.encodeWatchApps(list)
        assertTrue(WatchAppsLogic.encodedSize(WatchAppsLogic.fit(list, maxBytes = 1_500)) <= 1_500)
        assertTrue(bytes.size < 100_000)
    }

    /** A watch's readings every 15 minutes: 60 % to 40 % in 4 h, half of it with the screen on. */
    private fun watchPoints(): List<ReadingPoint> = (0..16).map { i ->
        ReadingPoint(now - 4 * h + i * 15 * 60_000L, 60 - (i * 20 / 16), charging = false, screenOn = i % 2 == 0)
    }

    @Test fun attributionWithWatchShapedData() {
        val fg = mapOf("com.maps" to 20 * 60_000L, "com.fit" to 10 * 60_000L, "com.tiny" to 5_000L)
        val rows = WatchAppsLogic.estimated(fg, watchPoints(), now, 24) { WatchAppsLogic.prettyPackage(it) }
        // Below 30 s of foreground time is left out.
        assertEquals(listOf("com.maps", "com.fit"), rows.map { it.pkg })
        assertEquals("Maps", rows[0].label)
        assertTrue(rows.all { !it.measured && it.estimatedPct > 0 })
        assertEquals(2.0, rows[0].estimatedPct / rows[1].estimatedPct, 0.01)
        // Never more than the battery that was actually lost (scaled to the 24 h window).
        val total = WatchAppsLogic.totalsFor(watchPoints(), now, 24).totalPct
        assertTrue(rows.sumOf { it.estimatedPct } <= total + 1e-9)
    }

    @Test fun historyIsScaledToTheWindowButNotTheRate() {
        val day = WatchAppsLogic.totalsFor(watchPoints(), now, 24)
        val week = WatchAppsLogic.totalsFor(watchPoints(), now, 168)
        assertEquals(20.0, DrainMath.totals(watchPoints()).totalPct, 0.0)
        assertEquals(20.0 * 24 / 4, day.totalPct, 0.001)
        assertEquals(20.0 * 168 / 4, week.totalPct, 0.001)
        assertEquals(day.screenOnPct / day.screenOnDischargeMs, week.screenOnPct / week.screenOnDischargeMs, 1e-12)
    }

    @Test fun tooLittleHistoryIsNotScaled() {
        val short = watchPoints().take(3)
        assertEquals(DrainMath.totals(short).totalPct, WatchAppsLogic.totalsFor(short, now, 24).totalPct, 0.0)
    }

    @Test fun summariesPerStatus() {
        val fg = mapOf(24 to mapOf("com.maps" to 600_000L), 168 to mapOf("com.maps" to 3_600_000L))
        val label = { p: String -> p }
        val none = WatchAppsLogic.summaries(false, fg, watchPoints(), null, now, label)
        assertEquals(listOf(WatchAppsStatus.NOT_GRANTED, WatchAppsStatus.NOT_GRANTED), none.map { it.status })
        assertTrue(none.all { it.apps.isEmpty() })
        assertEquals(listOf(24, 168), none.map { it.periodHours })

        val est = WatchAppsLogic.summaries(true, fg, watchPoints(), null, now, label)
        assertEquals(listOf(WatchAppsStatus.ESTIMATE, WatchAppsStatus.ESTIMATE), est.map { it.status })

        val stats = MeasuredStats(mapOf(10_100 to 12.0, 1000 to 50.0), mapOf(10_100 to "com.maps", 1000 to "android"), 100.0, 300.0, null)
        val m = WatchAppsLogic.summaries(true, fg, watchPoints(), stats, now, label)
        assertEquals(listOf(WatchAppsStatus.MEASURED, WatchAppsStatus.ESTIMATE), m.map { it.status })
        assertEquals(1, m[0].apps.size)
        assertTrue(m[0].apps[0].measured)
        assertEquals(4.0, m[0].apps[0].estimatedPct, 0.001)
        assertEquals(600_000L, m[0].apps[0].foregroundMs)
    }

    @Test fun ringBufferKeepsTwoDaysAndSkipsRepeats() {
        var ring = emptyList<ReadingPoint>()
        fun add(t: Long, level: Int = 80) { ring = WatchAppsLogic.appendPoint(ring, ReadingPoint(t, level, false, true)) }
        add(now); add(now + 60_000)                     // same reading a minute later: skipped
        assertEquals(1, ring.size)
        add(now + 60_000, level = 79)                   // level changed: kept
        add(now + 10 * 60_000)                          // a while later: kept
        assertEquals(3, ring.size)
        add(now + 49 * h)
        assertEquals(1, ring.size)                      // all older than 48 h are gone
        add(now)                                        // out of order: ignored
        assertEquals(1, ring.size)
    }

    @Test fun ringBufferRoundTrips() {
        val pts = listOf(ReadingPoint(1, 50, true, null), ReadingPoint(2, 49, false, true), ReadingPoint(3, 48, false, false))
        assertEquals(pts, WatchAppsLogic.decodePoints(WatchAppsLogic.encodePoints(pts)))
        assertTrue(WatchAppsLogic.decodePoints(null).isEmpty())
        assertTrue(WatchAppsLogic.decodePoints("").isEmpty())
    }
}
