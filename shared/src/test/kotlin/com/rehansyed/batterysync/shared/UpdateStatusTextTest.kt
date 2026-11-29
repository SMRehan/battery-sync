package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateStatusTextTest {
    private val assets = listOf(
        UpdateRules.Asset("battery-sync-phone-1041.apk", "https://github.com/x/y/releases/download/v0.1.1/battery-sync-phone-1041.apk"),
        UpdateRules.Asset("battery-sync-watch-1041.apk", "https://github.com/x/y/releases/download/v0.1.1/battery-sync-watch-1041.apk"),
    )
    private val release = UpdateRules.release("v0.1.1", "", "", assets)
    private fun time(ms: Long) = "09:12"

    @Test fun watchOlderShowsSendToWatch() = assertTrue(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 1040))
    @Test fun watchSameOrNewerHidesIt() {
        assertFalse(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 1041))
        assertFalse(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 1042))
    }
    @Test fun watchUnknownShowsItWithUnknownLabel() {
        assertTrue(UpdateRules.offerWatch(release, watchKnown = true, watchCode = null))
        assertEquals("Watch version unknown", UpdateStatusText.watchLabel(null, null))
    }
    @Test fun watchLabelNamesTheVersion() {
        assertEquals("Watch app · watch has 0.1.0", UpdateStatusText.watchLabel("0.1.0", 1040))
        assertEquals("Watch app · watch has build 7", UpdateStatusText.watchLabel(null, 7))
    }

    @Test fun upToDate() {
        val r = UpdateStatusText.result(UpdateStatusText.Check(release, 5L), installedCode = 1041, watchKnown = true, watchCode = 1041)
        assertEquals("Up to date · checked 09:12", UpdateStatusText.line(r, ::time))
    }
    @Test fun availableWhenPhoneBehind() {
        val r = UpdateStatusText.result(UpdateStatusText.Check(release, 5L), installedCode = 1040, watchKnown = false, watchCode = null)
        assertEquals("Version 0.1.1 available", UpdateStatusText.line(r, ::time))
    }
    @Test fun availableWhenOnlyWatchBehind() {
        val r = UpdateStatusText.result(UpdateStatusText.Check(release, 5L), installedCode = 1041, watchKnown = true, watchCode = 1000)
        assertEquals(UpdateStatusText.Result.Available("0.1.1"), r)
    }
    @Test fun failures() {
        val err = UpdateStatusText.result(UpdateStatusText.Check(null, 5L, "no connection"), 1, false, null)
        assertEquals("Couldn't check: no connection", UpdateStatusText.line(err, ::time))
        val unparsed = UpdateStatusText.result(UpdateStatusText.Check(null, 5L), 1, false, null)
        assertEquals("Couldn't check: unexpected reply from GitHub", UpdateStatusText.line(unparsed, ::time))
        val none = UpdateStatusText.result(UpdateStatusText.Check(null, 5L, noRelease = true), 1, false, null)
        assertEquals(UpdateStatusText.Result.NoRelease, none)
        assertEquals("No release published yet", UpdateStatusText.line(none, ::time))
        assertEquals("no release published yet", UpdateStatusText.httpReason(404))
        assertEquals("GitHub is limiting requests, try again later", UpdateStatusText.httpReason(403))
        assertEquals("GitHub answered 418", UpdateStatusText.httpReason(418))
    }
}
