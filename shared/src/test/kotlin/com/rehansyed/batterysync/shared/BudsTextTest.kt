package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsTextTest {
    private fun buds(
        l: Int? = null, r: Int? = null, c: Int? = null,
        lc: Boolean? = null, rc: Boolean? = null, connected: Boolean = true,
    ) = BatteryState(
        deviceId = "aa", name = "Buds", kind = DeviceKind.EARBUDS, level = 50, chargeState = ChargeState.UNKNOWN,
        connected = connected, timestampMs = 0, leftLevel = l, rightLevel = r, caseLevel = c, leftCharging = lc, rightCharging = rc,
    )

    @Test fun leftAndCase() = assertEquals("L 100% · R not seen · Case 95%", BudsText.line(buds(l = 100, c = 95)))
    @Test fun all() = assertEquals("L 64% · R 58% · Case 41%", BudsText.line(buds(64, 58, 41)))
    @Test fun compact() = assertEquals("L 64 · R 58 · C 41", BudsText.line(buds(64, 58, 41), compact = true))
    @Test fun rightChargingWithoutLevelIsNotSeen() = assertEquals("L 80% · R not seen", BudsText.line(buds(l = 80, rc = true)))
    @Test fun leftChargingWithoutLevelIsNotSeen() = assertEquals("L not seen · R 70%", BudsText.line(buds(r = 70, lc = true)))
    @Test fun unknownBudWithoutChargingFlagIsAlsoNotSeen() = assertEquals("L 80% · R not seen", BudsText.line(buds(l = 80, rc = false)))
    @Test fun lostRightBudWithCase() = assertEquals("L 100% · R not seen · Case 91%", BudsText.line(buds(l = 100, c = 91, rc = true)))
    @Test fun compactNotSeen() = assertEquals("L 80 · R -", BudsText.line(buds(l = 80), compact = true))
    @Test fun chargingFlagAloneSaysNothing() = assertNull(BudsText.line(buds(rc = true)))
    @Test fun nothing() = assertNull(BudsText.line(buds()))
    @Test fun outOfRangeIgnored() = assertNull(BudsText.line(buds(l = -1, r = 101)))
    @Test fun hasParts() { assertFalse(BudsText.hasParts(buds(rc = true))); assertTrue(BudsText.hasParts(buds(c = 91))); assertFalse(BudsText.hasParts(buds())) }

    @Test fun sideValue() {
        assertEquals("64%", BudsText.sideValue(64))
        assertEquals("Not seen", BudsText.sideValue(null))
        assertEquals("Not seen", BudsText.sideValue(-1))
    }

    @Test fun carryOverWhileConnected() {
        val out = BudsText.carryOver(buds(l = 90, r = 80, c = 70, rc = true), buds())
        assertEquals(90, out.leftLevel); assertEquals(true, out.rightCharging); assertEquals(70, out.caseLevel)
    }

    @Test fun noCarryAfterReconnect() {
        val out = BudsText.carryOver(buds(l = 90, connected = false), buds())
        assertNull(out.leftLevel)
    }

    @Test fun reconnectedClears() {
        val out = BudsText.reconnected(buds(l = 90, r = 80, c = 70, lc = true, connected = false))
        assertTrue(out.connected); assertNull(out.leftLevel); assertNull(out.caseLevel); assertNull(out.leftCharging)
    }

    @Test fun debounce() {
        val d = RequestDebounce(30_000)
        assertTrue(d.allow("a", 1_000))
        assertFalse(d.allow("a", 20_000))
        assertTrue(d.allow("b", 20_000))
        assertTrue(d.allow("a", 31_000))
        assertFalse(d.allow("a", 40_000))
    }

    @Test fun notificationRowForOneBudAndCase() {
        val rows = NotificationRows.build(listOf(buds(l = 100, c = 95).copy(timestampMs = 1_000)), 1_000)
        assertEquals("L 100% · R not seen · case 95%", rows.single().line)
        assertTrue(rows.single().parts)
    }

    @Test fun notificationRowForBudInCase() {
        val rows = NotificationRows.build(listOf(buds(rc = true).copy(timestampMs = 1_000)), 1_000)
        assertEquals("", rows.single().line)
    }

    @Test fun notificationRowForLostRightBudNeverSaysCharging() {
        val rows = NotificationRows.build(listOf(buds(l = 100, c = 91, rc = true).copy(timestampMs = 1_000)), 1_000)
        assertEquals("L 100% · R not seen · case 91%", rows.single().line)
        assertFalse(rows.single().line.contains("charging"))
    }

    @Test fun lastSeenDetailSaysAgeAndLevel() {
        val s = buds(l = 100).copy(lastRightLevel = 64, rightSeenMs = 0)
        assertEquals("2h ago, last 64%", BudsText.lastSeenDetail(s, BudPart.RIGHT, 125 * 60_000L))
        assertEquals("last 64%", BudsText.lastSeenDetail(s.copy(rightSeenMs = null), BudPart.RIGHT, 1))
        assertNull(BudsText.lastSeenDetail(s, BudPart.CASE, 0))
        assertTrue(BudsText.hasBudHistory(buds().copy(lastRightLevel = 64)))
        assertFalse(BudsText.hasBudHistory(buds(c = 50)))
    }

    @Test fun lastKnownCarriesOverAReconnectAndBluetoothReading() {
        val old = buds(l = 90, connected = false).copy(lastLeftLevel = 90, leftSeenMs = 5, lastRightLevel = 64, rightSeenMs = 3)
        val out = BudsText.carryOver(old, buds())
        assertNull(out.leftLevel); assertEquals(64, out.lastRightLevel); assertEquals(3L, out.rightSeenMs)
        val re = BudsText.reconnected(old)
        assertNull(re.leftLevel); assertEquals(90, re.lastLeftLevel)
    }

    @Test fun statusListsTheOtherPartsWithPercent() {
        // Both buds known: the row level is the lower one, the status the other bud and the case.
        assertEquals("L 64% · case 41%", BudsText.status(buds(64, 58, 41)))
        assertEquals("R 70% · case 41%", BudsText.status(buds(64, 70, 41)))
        assertEquals("R 64% · case 41%", BudsText.status(buds(64, 64, 41)))
        assertEquals("L 100% · R not seen · case 95%", BudsText.status(buds(l = 100, c = 95)))
        assertEquals("L 100% · R not seen", BudsText.status(buds(l = 100, rc = true)))
        assertEquals("L 100% · R not seen", BudsText.status(buds(l = 100, rc = false)))
        assertEquals("L 100% · R not seen · case 91%", BudsText.status(buds(l = 100, c = 91, rc = true)))
        assertEquals("L not seen · R 70%", BudsText.status(buds(r = 70)))
        assertNull(BudsText.status(buds(rc = true)))
        assertEquals("case 95%", BudsText.status(buds(c = 95)))
        assertNull(BudsText.status(buds()))
    }

    @Test fun mergedBudsRowLevelIsTheLowerBud() {
        val row = NotificationRows.build(listOf(buds(64, 58, 41).copy(level = 58, timestampMs = 1_000)), 1_000).single()
        assertEquals(58, row.level)
        assertEquals("L 64% · case 41%", row.line)
        assertEquals("L 64% · case 41%", NotificationText.statusText(row))
    }
}
