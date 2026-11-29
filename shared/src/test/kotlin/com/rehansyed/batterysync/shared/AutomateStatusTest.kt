package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomateStatusTest {
    private val now = 10_000_000L
    private val min = 60_000L
    private val clock: (Long) -> String = { "14:20" }

    private fun of(
        valid: Long = now - 2 * min, mismatch: Long = 0, interval: Int = 900, privileged: Boolean = true,
        grantMissing: Boolean = false, checking: Long = 0, error: String? = null,
    ) = AutomateStatus.of(valid, mismatch, interval, privileged, grantMissing, now, checking, error)

    @Test fun connected() {
        val s = of()
        assertEquals(AutomateState.CONNECTED, s.state)
        assertEquals("Connected", AutomateStatus.headline(s))
        assertEquals("Last data 2 min ago · every 15 min · privileged · permission granted", AutomateStatus.detail(s, now, clock))
        assertEquals("Automate connected · 2 min ago", AutomateStatus.settingsLine(s, now, clock))
    }

    @Test fun facts() {
        assertEquals(
            listOf("Last good data" to "14:20 (2 min ago)", "Interval" to "every 15 min", "Privileged mode" to "on", "Permission" to "granted"),
            AutomateStatus.facts(of(), now, clock),
        )
        val f = AutomateStatus.facts(of(valid = 1L, privileged = false, grantMissing = true), now, clock)
        assertEquals("14:20", f[0].second); assertEquals("off", f[2].second); assertEquals("missing", f[3].second)
        assertEquals("None yet", AutomateStatus.facts(of(valid = 0), now, clock)[0].second)
    }

    @Test fun notSetUp() {
        val s = of(valid = 0)
        assertEquals(AutomateState.NOT_SET_UP, s.state)
        assertEquals("Not set up", AutomateStatus.headline(s))
        assertEquals("Paste the token below into the battery-info flow", AutomateStatus.detail(s, now, clock))
        assertEquals("Automate not set up", AutomateStatus.settingsLine(s, now, clock))
    }

    @Test fun wrongToken() {
        val s = of(valid = now - 20 * min, mismatch = now - min)
        assertEquals(AutomateState.WRONG_TOKEN, s.state)
        assertEquals("Wrong token", AutomateStatus.headline(s))
        assertEquals("Paste the token below into the flow again", AutomateStatus.detail(s, now, clock))
        assertEquals("Last good data 14:20 · every 15 min", AutomateStatus.lastGoodLine(s, clock))
        val never = of(valid = 0, mismatch = now - min)
        assertEquals(AutomateState.WRONG_TOKEN, never.state)
        assertEquals("No good data yet", AutomateStatus.lastGoodLine(never, clock))
        assertNull(AutomateStatus.lastGoodLine(of(), clock))
        assertNull(AutomateStatus.lastGoodLine(of(valid = 0), clock))
        // A valid broadcast after the mismatch clears it.
        assertEquals(AutomateState.CONNECTED, of(valid = now - min, mismatch = now - 5 * min).state)
    }

    @Test fun quietAfterSixIntervals() {
        assertEquals(AutomateState.CONNECTED, of(valid = now - 90 * min).state)
        val s = of(valid = now - 91 * min)
        assertEquals(AutomateState.QUIET, s.state)
        assertEquals("No data from Automate", AutomateStatus.headline(s))
        assertEquals("Check that the flow is still running", AutomateStatus.detail(s, now, clock))
        assertEquals("Last good data 14:20 · every 15 min", AutomateStatus.lastGoodLine(s, clock))
        assertEquals("Automate quiet since 14:20", AutomateStatus.settingsLine(s, now, clock))
        // Quiet outranks privileged off.
        assertEquals(AutomateState.QUIET, of(valid = now - 91 * min, privileged = false).state)
    }

    @Test fun privilegedOff() {
        val s = of(privileged = false)
        assertEquals(AutomateState.PRIVILEGED_OFF, s.state)
        assertEquals("Privileged mode off", AutomateStatus.headline(s))
        assertEquals("Connect to your trusted Wi-Fi or start the flow again", AutomateStatus.detail(s, now, clock))
        assertEquals("Last good data 14:20 · every 15 min", AutomateStatus.lastGoodLine(s, clock))
        assertEquals("Automate: privileged mode off", AutomateStatus.settingsLine(s, now, clock))
    }

    @Test fun permissionMissing() {
        val s = of(grantMissing = true)
        assertEquals(AutomateState.PERMISSION_MISSING, s.state)
        assertEquals("Permission missing", AutomateStatus.headline(s))
        assertEquals("Run the flow once, or grant it with Shizuku or adb", AutomateStatus.detail(s, now, clock))
        assertEquals("Automate: permission missing", AutomateStatus.settingsLine(s, now, clock))
        assertEquals(AutomateState.PRIVILEGED_OFF, of(grantMissing = true, privileged = false).state)
    }

    @Test fun checkingUntilReplyOrTimeout() {
        val req = now - 5_000
        val s = of(valid = req - min, checking = req)
        assertEquals(AutomateState.CHECKING, s.state)
        assertEquals("Checking…", AutomateStatus.headline(s))
        assertEquals("Asking the flow for data", AutomateStatus.detail(s, now, clock))
        assertEquals(AutomateState.CHECKING, of(valid = 0, checking = req).state)
        // Reply newer than the request ends the check.
        assertEquals(AutomateState.CONNECTED, of(valid = req + 3_000, checking = req).state)
        // A wrong token newer than the request ends it too.
        assertEquals(AutomateState.WRONG_TOKEN, of(valid = req - min, mismatch = req + 1_000, checking = req).state)
        // Timeout.
        val old = now - 15_000
        assertEquals(AutomateState.CONNECTED, of(valid = old - min, checking = old).state)
        assertEquals(AutomateState.NOT_SET_UP, of(valid = 0, checking = old).state)
    }

    @Test fun checkResultText() {
        val req = now - 20_000
        assertNull(AutomateStatus.checkResult(0, now, now))
        assertNull(AutomateStatus.checkResult(now - 5_000, now - 10_000, now))
        assertEquals("No reply", AutomateStatus.checkResult(req, req - 1_000, now))
        assertEquals("Replied in 3 s", AutomateStatus.checkResult(req, req + 3_000, now))
        assertEquals("Replied in 1 s", AutomateStatus.checkResult(req, req + 100, now))
        val s = of()
        assertEquals(
            "Replied in 3 s · last data 2 min ago · every 15 min · privileged · permission granted",
            AutomateStatus.detail(s, now, clock, "Replied in 3 s"),
        )
    }

    @Test fun lastErrorAndFormatting() {
        assertEquals(
            "Last data just now · every 1 h · privileged · permission granted · last error: boom",
            AutomateStatus.detail(of(valid = now, interval = 3600, error = "boom"), now, clock),
        )
        assertEquals("3 h ago", AutomateStatus.age(3 * 60 * min))
        assertEquals("2 d ago", AutomateStatus.age(49 * 60 * min))
        assertEquals("90 s", AutomateStatus.interval(90))
        assertEquals("15 min", AutomateStatus.interval(900))
    }

    @Test fun newTokenAsksOnlyWhenConnected() {
        for (state in AutomateState.entries) {
            assertEquals(state.name, state == AutomateState.CONNECTED, AutomateStatus.needsConfirm(state))
        }
        assertEquals(true, AutomateStatus.needsConfirm(of()))
        assertEquals(false, AutomateStatus.needsConfirm(of(valid = 0, mismatch = 0)))
        assertEquals(false, AutomateStatus.needsConfirm(of(valid = now - 2 * min, mismatch = now - min)))
        assertEquals(false, AutomateStatus.needsConfirm(of(privileged = false)))
        assertEquals(false, AutomateStatus.needsConfirm(of(grantMissing = true)))
        assertEquals(false, AutomateStatus.needsConfirm(of(valid = now - 3 * 3600_000L)))
        assertEquals(false, AutomateStatus.needsConfirm(of(valid = now - 20_000L, checking = now - 5_000L)))
    }
}
