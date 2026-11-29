package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusCheckTest {
    private val now = 10_000_000_000L
    private val clock: (Long) -> String = { "12:00" }

    private fun inputs(
        lastReadingMs: Long? = now - 60_000,
        notifications: Boolean = true,
        battery: Boolean = true,
        nearby: Boolean = true,
        usage: Boolean = true,
        automate: AutomateState? = AutomateState.CONNECTED,
        watchReportMs: Long? = now - 60_000,
        watchReachable: Boolean = true,
    ) = StatusInputs(now, lastReadingMs, notifications, battery, nearby, usage, automate, now - 120_000, "Pixel Watch 2", watchReportMs, watchReachable)

    private fun row(rows: List<CheckRow>, id: String) = rows.first { it.id == id }

    @Test fun allGood() {
        val rows = StatusCheck.rows(inputs(), clock)
        assertEquals(7, rows.size)
        assertTrue(rows.all { it.ok })
        assertEquals(0, StatusCheck.failing(rows))
        assertEquals("Everything needed is working", StatusCheck.headline(0))
        assertEquals("Last reading 1 min ago", row(rows, "reading").title)
    }

    @Test fun readingOlderThanTenMinutesFails() {
        assertTrue(row(StatusCheck.rows(inputs(lastReadingMs = now - 10 * 60_000), clock), "reading").ok)
        val stale = row(StatusCheck.rows(inputs(lastReadingMs = now - 11 * 60_000), clock), "reading")
        assertFalse(stale.ok)
        assertEquals(CheckFix.START_RECORDING, stale.fix)
        val none = row(StatusCheck.rows(inputs(lastReadingMs = null), clock), "reading")
        assertEquals("No reading yet", none.title)
    }

    @Test fun neededFailuresCountButOptionalOnesDoNot() {
        val rows = StatusCheck.rows(inputs(notifications = false, battery = false, usage = false, automate = AutomateState.NOT_SET_UP, watchReachable = false, watchReportMs = null), clock)
        assertEquals(2, StatusCheck.failing(rows))
        assertEquals("2 things need attention", StatusCheck.headline(2))
        assertEquals("1 thing needs attention", StatusCheck.headline(1))
        assertEquals(CheckFix.ALLOW_NOTIFICATIONS, row(rows, "notifications").fix)
        assertEquals(CheckFix.BATTERY_SETTINGS, row(rows, "battery").fix)
        assertEquals(CheckFix.USAGE_DISCLOSURE, row(rows, "usage").fix)
        assertEquals(CheckFix.DATA_SOURCE, row(rows, "automate").fix)
        assertEquals(CheckFix.INSTALL_WATCH, row(rows, "watch").fix)
        assertTrue(rows.filter { !it.needed }.none { it.ok })
    }

    @Test fun nearbyFix() {
        val r = row(StatusCheck.rows(inputs(nearby = false), clock), "nearby")
        assertFalse(r.ok)
        assertEquals(CheckFix.ALLOW_NEARBY, r.fix)
    }

    @Test fun watchOkWhenReachableOrRecent() {
        assertTrue(row(StatusCheck.rows(inputs(watchReachable = true, watchReportMs = null), clock), "watch").ok)
        assertTrue(row(StatusCheck.rows(inputs(watchReachable = false, watchReportMs = now - 5 * 3_600_000L), clock), "watch").ok)
        assertFalse(row(StatusCheck.rows(inputs(watchReachable = false, watchReportMs = now - 7 * 3_600_000L), clock), "watch").ok)
    }

    @Test fun automateStatesAreOptionalAndOpenDataSource() {
        for (s in AutomateState.entries) {
            val r = row(StatusCheck.rows(inputs(automate = s), clock), "automate")
            assertFalse(r.needed)
            assertEquals(s == AutomateState.CONNECTED || s == AutomateState.CHECKING, r.ok)
            if (!r.ok) assertEquals(CheckFix.DATA_SOURCE, r.fix)
        }
    }

    @Test fun settingsLine() {
        assertNull(StatusCheck.settingsLine(-1))
        assertEquals("All good", StatusCheck.settingsLine(0))
        assertEquals("1 needs attention", StatusCheck.settingsLine(1))
        assertEquals("2 need attention", StatusCheck.settingsLine(2))
    }

    @Test fun shownCountPrefersTheLiveEvaluation() {
        // Stored count says 1 (battery optimised before a reinstall); the live check passes: nothing shows.
        assertEquals(0, StatusCheck.shownCount(live = 0, stored = 1))
        assertEquals(2, StatusCheck.shownCount(live = 2, stored = 0))
        // While the live check runs, the stored count stands in.
        assertEquals(1, StatusCheck.shownCount(live = null, stored = 1))
        assertEquals(-1, StatusCheck.shownCount(live = null, stored = -1))
    }

    @Test fun batteryRowFollowsTheLiveExemption() {
        val off = StatusCheck.rows(inputs(battery = false), clock)
        assertEquals(1, StatusCheck.failing(off))
        assertEquals(CheckFix.BATTERY_SETTINGS, row(off, "battery").fix)
        val on = StatusCheck.rows(inputs(battery = true), clock)
        assertEquals(0, StatusCheck.failing(on))
    }
}
