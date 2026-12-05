package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Connected" is the audio link, "seen" is the newest reading from any source. */
class DeviceStatusTextTest {
    private val now = 10_000_000_000L
    private val min = 60_000L
    private val hour = 3_600_000L

    /** Buds whose link dropped 6 h ago ([linkAgeMs]); the latest Fast Pair reading arrived [readingAgeMs] ago, if any. */
    private fun buds(
        connected: Boolean = false, linkAgeMs: Long = 6 * hour, readingAgeMs: Long? = null,
        l: Int? = null, r: Int? = null, c: Int? = null, lc: Boolean? = null, rc: Boolean? = null,
        charge: ChargeState = ChargeState.UNKNOWN,
    ) = BatteryState(
        deviceId = "aa", name = "Pixel Buds Pro 2", kind = DeviceKind.EARBUDS, level = 50, chargeState = charge,
        connected = connected, timestampMs = now - linkAgeMs, readingAtMs = readingAgeMs?.let { now - it },
        leftLevel = l, rightLevel = r, caseLevel = c, leftCharging = lc, rightCharging = rc,
    )

    @Test fun fastPairReadingWithBudInCaseSaysInCase() {
        val s = buds(readingAgeMs = 8 * min, l = 100, c = 86, lc = true)
        assertEquals("In case · updated 8 min ago", DeviceStatusText.head(s, now))
        assertEquals(DeviceStatusText.Link.IN_CASE, DeviceStatusText.link(s, now))
        assertFalse(DisplayRules.isStale(s, now))
        assertNotStale(s)
        assertEquals("In case · 8m ago", DeviceStatusText.compact(s, now))
    }

    private fun assertNotStale(s: BatteryState) {
        assertTrue(DisplayRules.family(s, now) != DisplayRules.Family.STALE)
        assertEquals(8 * min, DisplayRules.ageMs(s, now))
    }

    @Test fun caseLevelAloneWithLinkDownIsInCase() {
        val s = buds(readingAgeMs = 8 * min, c = 86)
        assertEquals("In case · updated 8 min ago", DeviceStatusText.head(s, now))
    }

    @Test fun freshReadingWithoutCaseOrChargingIsNearby() {
        val s = buds(readingAgeMs = 8 * min, l = 64, r = 58)
        assertEquals("Nearby · not connected · updated 8 min ago", DeviceStatusText.head(s, now))
        assertEquals("Nearby · 8m ago", DeviceStatusText.compact(s, now))
        assertNotStale(s)
    }

    @Test fun freshReadingUnderAMinuteSaysJustNow() {
        val s = buds(readingAgeMs = 20_000L, c = 86)
        assertEquals("In case · updated just now", DeviceStatusText.head(s, now))
    }

    @Test fun oldReadingIsStaleAndSaysNotConnected() {
        val s = buds(readingAgeMs = 2 * hour, l = 100, c = 86)
        assertTrue(DisplayRules.isStale(s, now))
        assertEquals(DisplayRules.Family.STALE, DisplayRules.family(s, now))
        assertEquals("Not connected · 2 h ago", DeviceStatusText.head(s, now))
        assertNull(DeviceStatusText.compact(s, now))
    }

    @Test fun noReadingSinceTheLinkDroppedFallsBackToTheLinkTime() {
        val s = buds(linkAgeMs = 6 * hour)
        assertTrue(DisplayRules.isStale(s, now))
        assertEquals("Not connected · 6 h ago", DeviceStatusText.head(s, now))
        // A reading from before the link dropped is not "since".
        val earlier = s.copy(readingAtMs = s.timestampMs - 10 * min)
        assertTrue(DisplayRules.isStale(earlier, now))
        assertEquals("Not connected · 6 h ago", DeviceStatusText.head(earlier, now))
    }

    @Test fun justDroppedLinkWithoutReadingStaysStale() {
        val s = buds(linkAgeMs = 3 * min)
        assertTrue(DisplayRules.isStale(s, now))
        assertEquals("Not connected · 3 min ago", DeviceStatusText.head(s, now))
    }

    @Test fun connectedHasNoLinkText() {
        val s = buds(connected = true, linkAgeMs = 30_000L, l = 64, r = 58)
        assertNull(DeviceStatusText.head(s, now))
        assertEquals(DeviceStatusText.Link.CONNECTED, DeviceStatusText.link(s, now))
        assertFalse(DisplayRules.isStale(s, now))
        assertFalse(DisplayRules.showsAge(s, now))
    }

    @Test fun connectedButOldIsStillStale() {
        assertTrue(DisplayRules.isStale(buds(connected = true, linkAgeMs = 45 * min), now))
    }

    @Test fun readingNewerThanLinkReadingKeepsConnectedDeviceFresh() {
        val s = buds(connected = true, linkAgeMs = 45 * min, readingAgeMs = 3 * min, l = 64, r = 58)
        assertFalse(DisplayRules.isStale(s, now))
        assertEquals(3 * min, DisplayRules.ageMs(s, now))
    }

    @Test fun phoneIsUnaffectedByReadingAt() {
        val phone = BatteryState(
            deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 80, chargeState = ChargeState.DISCHARGING,
            timestampMs = now - 10 * min, readingAtMs = now,
        )
        assertEquals(10 * min, DisplayRules.ageMs(phone, now))
        assertTrue(DisplayRules.isStale(phone.copy(connected = false), now))
        assertEquals("Not connected · 10 min ago", DeviceStatusText.head(phone.copy(connected = false), now))
        assertFalse(DisplayRules.isStale(phone, now))
    }

    @Test fun chargingIsNeverDrawnForTheDeviceWithoutALink() {
        val s = buds(readingAgeMs = 8 * min, l = 100, lc = true, charge = ChargeState.CHARGING)
        assertFalse(DisplayRules.displayCharging(s, now))
        // The part box still shows the bolt: the flag is live and the bud has a level.
        val left = BudsRow.model(s, now).boxes.first { it.part == BudPart.LEFT }
        assertTrue(left.charging)
        assertEquals(DisplayRules.Family.ACCESSORY, left.family)
    }

    @Test fun widgetRowShowsInCaseNotNotConnected() {
        val s = buds(readingAgeMs = 8 * min, l = 100, c = 86, lc = true)
        val row = WidgetRows.build(listOf(s), now).first()
        assertEquals(WidgetStatus.IN_CASE, row.status)
        assertFalse(row.family == DisplayRules.Family.STALE)
        // Two hours old: widgets draw it greyed and not connected, with its age (never missing).
        val old = WidgetRows.build(listOf(buds(readingAgeMs = 2 * hour, l = 100, c = 86)), now).single()
        assertEquals(WidgetStatus.NOT_CONNECTED, old.status)
        assertEquals(DisplayRules.Family.STALE, old.family)
    }

    @Test fun notificationRowSaysInCase() {
        val s = buds(readingAgeMs = 8 * min, l = 100, c = 86, lc = true)
        val row = NotificationRows.build(listOf(s), now).first()
        assertEquals("In case · 8m ago", row.line)
        assertFalse(row.stale)
    }

    @Test fun budsMergeStampsReadingAndUpdatesLevelWithLinkDown() {
        val down = buds(linkAgeMs = 6 * hour)
        val m = BudsMerge.apply(down, 100, null, 86, true, null, false, now - 8 * min)
        assertEquals(now - 8 * min, m.readingAtMs)
        assertEquals(100, m.level)
        assertEquals("In case · updated 8 min ago", DeviceStatusText.head(m, now))
        // A reading with nothing in it, inside the keep window, is not a new reading.
        val kept = BudsMerge.apply(m, null, null, null, null, null, null, now)
        assertEquals(now - 8 * min, kept.readingAtMs)
    }

    @Test fun budsMergeKeepsLevelWhileConnected() {
        val up = buds(connected = true, linkAgeMs = 0)
        assertEquals(50, BudsMerge.apply(up, 100, null, 86, null, null, null, now).level)
    }

    @Test fun freshestReadingKeepsTheNewestReadingAt() {
        val a = buds(connected = true, linkAgeMs = 10 * min, readingAgeMs = 5 * min).copy(deviceId = "watch")
        val b = a.copy(timestampMs = now, readingAtMs = null)
        assertEquals(now - 5 * min, FreshestReading.merge(a, b).readingAtMs)
        val c = a.copy(timestampMs = now - 20 * min, readingAtMs = now - 2 * min)
        assertEquals(now - 2 * min, FreshestReading.merge(a, c).readingAtMs)
    }
}
