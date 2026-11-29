package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsTabLogicTest {
    private val now = 1_000_000_000_000L
    private val h = 3_600_000L
    private val m = 60_000L

    @Test fun rowLineWithScreenTime() {
        assertEquals("26 min on screen · 15% of screen time", AppsTabLogic.rowLine(26 * m, 3.7, 24.6))
    }

    @Test fun rowLineInTheBackground() {
        assertEquals("in the background", AppsTabLogic.rowLine(0, 2.07, 23.0))
    }

    @Test fun rowLineLongAndShort() {
        assertEquals("1 h 5 min on screen · 50% of screen time", AppsTabLogic.rowLine(65 * m, 5.0, 10.0))
        assertEquals("under 1 min on screen · 0% of screen time", AppsTabLogic.rowLine(40_000, 0.0, 0.0))
    }

    @Test fun barsAreRelativeToTheTopApp() {
        assertEquals(1f, AppsTabLogic.barFraction(3.7, 3.7), 0f)
        assertEquals(0.5f, AppsTabLogic.barFraction(1.85, 3.7), 0.001f)
        assertEquals(0.02f, AppsTabLogic.barFraction(0.0, 3.7), 0f)
        assertEquals(0f, AppsTabLogic.barFraction(1.0, 0.0), 0f)
        assertEquals(1f, AppsTabLogic.barFraction(5.0, 3.7), 0f)
    }

    @Test fun formatsPercent() {
        assertEquals("3.7%", AppsTabLogic.pct(3.66))
        assertEquals("23%", AppsTabLogic.pct(22.6))
        assertEquals("15.1%", AppsTabLogic.pct1(15.1))
        assertEquals("apps 15.1% · screen off and system 7.9%", AppsTabLogic.splitLine(15.1, 7.9))
    }

    @Test fun phoneStates() {
        val s = AppsTabLogic::phoneState
        assertEquals(AppsListState.NO_ACCESS, s(false, false, 0, null, now))
        assertEquals(AppsListState.NOT_ENOUGH_DATA, s(true, false, 3, now - 30 * m, now))
        assertEquals(AppsListState.NOT_ENOUGH_DATA, s(true, false, 0, now - 5 * h, now))
        assertEquals(AppsListState.DATA, s(true, false, 3, now - 5 * h, now))
        assertEquals(AppsListState.DATA, s(false, true, 3, null, now))
        assertEquals(AppsListState.NOT_ENOUGH_DATA, s(false, true, 0, null, now))
    }

    private fun sum(hours: Int, status: WatchAppsStatus, n: Int) = WatchAppsSummary(
        status = status, periodHours = hours, generatedAtMs = now,
        apps = (1..n).map { WatchAppUsage("p$it", "App $it", it * m, it.toDouble()) },
    )

    @Test fun watchStates() {
        assertEquals(AppsListState.WATCH_NOT_SET_UP, AppsTabLogic.watchState(emptyList(), 24))
        val notGranted = listOf(sum(24, WatchAppsStatus.NOT_GRANTED, 0), sum(168, WatchAppsStatus.NOT_GRANTED, 0))
        assertEquals(AppsListState.WATCH_NOT_SET_UP, AppsTabLogic.watchState(notGranted, 24))
        val ok = listOf(sum(24, WatchAppsStatus.ESTIMATE, 3), sum(168, WatchAppsStatus.ESTIMATE, 0))
        assertEquals(AppsListState.DATA, AppsTabLogic.watchState(ok, 24))
        assertEquals(AppsListState.WATCH_EMPTY, AppsTabLogic.watchState(ok, 168))
        assertEquals(AppsListState.WATCH_NOT_SET_UP, AppsTabLogic.watchState(ok, 48))
    }

    @Test fun firstEightThenAll() {
        val rows = (1..31).toList()
        assertEquals(8, AppsTabLogic.visible(rows, false).size)
        assertEquals(31, AppsTabLogic.visible(rows, true).size)
        assertTrue(AppsTabLogic.canShowMore(31, false))
        assertFalse(AppsTabLogic.canShowMore(31, true))
        assertFalse(AppsTabLogic.canShowMore(8, false))
        assertEquals("Show all 31 apps", AppsTabLogic.showAllLabel(31))
    }

    @Test fun commandAndIcons() {
        assertEquals("adb -s <watch> shell appops set com.rehansyed.batterysync GET_USAGE_STATS allow", AppsTabLogic.watchGrantCommand())
        assertTrue(AppsTabLogic.hideIcons(1.7f))
        assertFalse(AppsTabLogic.hideIcons(1.3f))
    }

    @Test fun totalPctSurvivesTheRoundTrip() {
        val s = sum(24, WatchAppsStatus.ESTIMATE, 2).copy(totalPct = 31.0)
        assertEquals(31.0, Protocol.decodeWatchApps(Protocol.encodeWatchApps(listOf(s))).first().totalPct, 0.0)
    }

    @org.junit.Test fun splitLineSaysWhenTheSplitIsUnknown() {
        assertEquals("apps 22.0% · screen off and system 22.0%", AppsTabLogic.splitLine(22.0, 22.0))
        assertEquals("Split between apps and system not available yet", AppsTabLogic.splitLine(22.0, 22.0, splitKnown = false))
    }

    @org.junit.Test fun estimateSaysWhenThereIsNoScreenSplit() {
        val fg = mapOf("a" to 600_000L)
        val noScreen = DrainTotals(10.0, 0.0, 0.0, 3_600_000, 0, 0, hasScreenData = false)
        assertFalse(AppUsageMath.estimate(fg, noScreen, null).splitKnown)
        val withScreen = DrainTotals(10.0, 6.0, 4.0, 3_600_000, 1_800_000, 1_800_000, hasScreenData = true)
        assertTrue(AppUsageMath.estimate(fg, withScreen, null).splitKnown)
    }
}
