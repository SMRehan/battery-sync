package com.rehansyed.batterysync.monitor

import com.rehansyed.batterysync.shared.HistorySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationStripSpecTest {
    private val now = 100 * 3_600_000L
    private fun s(minAgo: Int, level: Int, charging: Boolean = false, screen: Boolean? = null) =
        HistorySample(now - minAgo * 60_000L, level, charging, screen)

    @Test fun chargingRunBecomesAChargingSpanEndingAtNow() {
        val spec = NotificationStrip.spec(listOf(s(120, 40), s(90, 40, true), s(80, 45, true), s(70, 50, true), s(60, 55, true), s(50, 60, true), s(40, 65, true), s(30, 70, true), s(20, 75, true), s(10, 78, true)), now, 80, null, null, false)
        assertEquals(1, spec.charging.size)
        assertEquals(now - 90 * 60_000L, spec.charging[0].startMs)
        assertEquals(now, spec.charging[0].endMs)
        // The line ends at the current level.
        assertEquals(80, spec.points.last().level)
        assertEquals(now, spec.points.last().timestampMs)
    }

    @Test fun screenStripOnlyWhenReadingsCarryScreenData() {
        val none = NotificationStrip.spec(listOf(s(60, 90), s(30, 85)), now, 80, null, null, false)
        assertFalse(none.showScreenStrip)
        val some = NotificationStrip.spec(listOf(s(60, 90, screen = true), s(50, 88, screen = true), s(40, 86, screen = true), s(10, 83, screen = false)), now, 80, null, null, false)
        assertTrue(some.showScreenStrip)
        assertEquals(1, some.screenOn.size)
        assertEquals(now - 60 * 60_000L, some.screenOn[0].startMs)
    }

    @Test fun windowCoversHistoryAndTheForecastWithinLimits() {
        val spec = NotificationStrip.spec(listOf(s(600, 90), s(200, 80), s(10, 70)), now, 70, 45, 30, false)
        // The oldest reading outside 6 h is dropped; the window starts at the first one inside it.
        assertEquals(now - 200 * 60_000L, spec.startMs)
        // At least one hour of future even when the forecast is closer.
        assertEquals(now + 60 * 60_000L, spec.endMs)
        val f = spec.forecast
        assertNotNull(f)
        assertEquals(now + 45 * 60_000L, f!!.toMs)
        assertEquals(30, f.toLevel)
        assertNull(spec.markerMs)
    }

    @Test fun alarmMarkerSitsAtTheForecastEndAndLongForecastsAreCut() {
        val near = NotificationStrip.spec(listOf(s(30, 50, true)), now, 55, 90, 80, true)
        assertEquals(now + 90 * 60_000L, near.markerMs)
        val far = NotificationStrip.spec(listOf(s(30, 50, true)), now, 55, 24 * 60, 80, true)
        assertEquals(now + 6 * 3_600_000L, far.endMs)
        assertNull(far.markerMs)
    }

    @Test fun noHistoryStillGivesTheCurrentPoint() {
        val spec = NotificationStrip.spec(emptyList(), now, 64, null, null, false)
        assertEquals(1, spec.points.size)
        assertEquals(64, spec.points[0].level)
        assertTrue(spec.charging.isEmpty())
        assertFalse(spec.chips)
    }

    @Test fun theNotificationKeepsTheScreenStripButDrawsNoScreenBandInThePlot() {
        val spec = NotificationStrip.spec(listOf(s(60, 90, screen = true), s(50, 88, screen = true), s(40, 86, screen = true), s(10, 83, screen = false)), now, 80, null, null, false)
        // The "Screen" strip stays, with its spans; the plot gets no band.
        assertTrue(spec.showScreenStrip)
        assertEquals(1, spec.screenOn.size)
        assertFalse(spec.layout.plotScreenBand)
        assertFalse(NotificationStrip.layout(true).plotScreenBand)
        assertFalse(com.rehansyed.batterysync.ui.LevelChartLayout.HISTORY.plotScreenBand)
        // The strip's room under the plot stays.
        assertTrue(spec.layout.bottomDp > NotificationStrip.layout(false).bottomDp - 1f)
    }

    @Test fun theTallStripGivesThePlotAbout24dpAndTheCompactOneAbout13() {
        // Under 1.15 text: 51 dp less 4 above and 23 for the "Charge" and "Screen" strips.
        assertEquals(51f, NotificationStrip.HEIGHT_DP, 0f)
        assertEquals(24f, NotificationStrip.plotDp(NotificationStrip.HEIGHT_DP, screenStrip = true), 0f)
        // From 1.15 on it stays 40 dp, the plot as it was.
        assertEquals(40f, NotificationStrip.COMPACT_HEIGHT_DP, 0f)
        assertEquals(13f, NotificationStrip.plotDp(NotificationStrip.COMPACT_HEIGHT_DP, screenStrip = true), 0f)
        // The two heights are the budget's.
        assertEquals(com.rehansyed.batterysync.shared.NotifBudget.STRIP_DP, NotificationStrip.HEIGHT_DP.toDouble(), 0.0)
        assertEquals(com.rehansyed.batterysync.shared.NotifBudget.STRIP_COMPACT_DP, NotificationStrip.COMPACT_HEIGHT_DP.toDouble(), 0.0)
        // Without a screen strip the plot takes the room of the missing one, and is never under the compact plot.
        assertTrue(NotificationStrip.plotDp(NotificationStrip.HEIGHT_DP, screenStrip = false) > 24f)
    }
}
