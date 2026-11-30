package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HaFillTest {
    private val min = 60_000L
    private val now = 1_800_000_000_000L
    private val utc = ZoneId.of("UTC")

    private fun phone(level: Int = 80, at: Long = now) =
        BatteryState(deviceId = "phone", name = "Pixel", kind = DeviceKind.PHONE, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = at)

    private fun watch(level: Int = 60, at: Long = now) =
        BatteryState(deviceId = "watch", name = "Watch", kind = DeviceKind.WATCH, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = at)

    // ---- Live value ----

    @Test fun theDeviceWinsUnlessItsReadingIsMoreThan15MinutesOlder() {
        val own = phone(at = now - 20 * min)
        // Home Assistant is 15 min newer: still the device's value; 15 min and 1 ms newer: Home Assistant's.
        assertNull(HaFill.fill(own, 70, ChargeState.DISCHARGING, now - 5 * min, now))
        assertNotNull(HaFill.fill(own, 70, ChargeState.DISCHARGING, now - 5 * min + 1, now))
        // Older Home Assistant reading than the device's: never.
        assertNull(HaFill.fill(own, 70, ChargeState.DISCHARGING, now - 60 * min, now))
    }

    @Test fun aFilledValueCarriesTheSourceAndFreshness() {
        val own = watch(at = now - 3 * 3_600_000L)
        val filled = HaFill.fill(own, 55, ChargeState.CHARGING, now - 4 * min, now - min)!!
        assertEquals(55, filled.level)
        assertEquals(ChargeState.CHARGING, filled.chargeState)
        assertEquals("ha", filled.valueSources?.get("level"))
        assertEquals(now - min, filled.haCheckedAtMs)
        assertEquals(now - 4 * min, filled.readingAtMs)
        // The sync was a minute ago, so the row is not stale even though the watch itself reported hours ago.
        assertFalse(DisplayRules.isStale(filled, now))
        assertTrue(DisplayRules.isStale(own, now))
    }

    @Test fun unknownChargeKeepsTheDevicesOwn() {
        val own = phone(at = now - 40 * min).copy(chargeState = ChargeState.CHARGING)
        assertEquals(ChargeState.CHARGING, HaFill.fill(own, 70, ChargeState.UNKNOWN, now, now)!!.chargeState)
    }

    @Test fun aLaterHomeAssistantReadingReplacesAnEarlierFilledOne() {
        val first = HaFill.fill(phone(at = now - 90 * min), 70, ChargeState.DISCHARGING, now - 30 * min, now - 30 * min)!!
        val second = HaFill.fill(first, 66, ChargeState.DISCHARGING, now - 5 * min, now)!!
        assertEquals(66, second.level)
        assertEquals(now, second.haCheckedAtMs)
    }

    @Test fun staleWhenTheSyncIsOldNotWhenTheReadingIsOld() {
        val s = BatteryState(deviceId = "ha:sensor.x", name = "X", kind = DeviceKind.OTHER, level = 64, chargeState = ChargeState.UNKNOWN,
            timestampMs = now - 6 * 3_600_000L, haCheckedAtMs = now - 6 * min)
        assertFalse(DisplayRules.isStale(s, now))
        assertTrue(DisplayRules.isStale(s.copy(haCheckedAtMs = now - 31 * min), now))
        // Unavailable in Home Assistant is stale however fresh the sync.
        assertTrue(DisplayRules.isStale(s.copy(connected = false), now))
    }

    // ---- History ----

    private fun row(t: Long) = HomeAssistant.Row(t, 50, ChargeState.DISCHARGING)

    @Test fun historyIsStoredOnlyWhereTheDeviceHasNoReadingWithin15Minutes() {
        val own = listOf(now, now + 1 * min, now + 10 * min)
        val rows = listOf(row(now + 5 * min), row(now + 25 * min), row(now + 26 * min), row(now + 40 * min), row(now - 14 * min), row(now - 16 * min))
        // +5 min is near the own readings; +25 min is exactly 15 min after the one at +10, still near; -14 min is near; the rest are real gaps.
        assertEquals(listOf(now - 16 * min, now + 26 * min, now + 40 * min), HaFill.gapRows(rows, own).map { it.atMs })
    }

    @Test fun withoutOwnReadingsEveryPointFillsTheGap() {
        val rows = listOf(row(now + 3 * min), row(now))
        assertEquals(listOf(now, now + 3 * min), HaFill.gapRows(rows, emptyList()).map { it.atMs })
    }

    private data class P(val at: Long, val ha: Boolean)

    @Test fun chartHidesHomeAssistantPointsNearOwnOnesAndFindsTheFilledStretches() {
        val items = listOf(P(0, false), P(5 * min, true), P(60 * min, true), P(70 * min, true), P(120 * min, false), P(125 * min, true), P(130 * min, false))
        val drawn = HaFill.visible(items, { it.at }, { it.ha })
        // 5 min is within 15 of the own point at 0; 125 min within 15 of 120 and 130; 60 and 70 are real gap points.
        assertEquals(listOf(0L, 60 * min, 70 * min, 120 * min, 130 * min), drawn.map { it.at })
        assertEquals(listOf(Span(0, 120 * min)), HaFill.filledSpans(drawn, { it.at }, { it.ha }))
    }

    @Test fun twoSeparateFilledStretches() {
        val items = listOf(P(0, false), P(60 * min, true), P(120 * min, false), P(180 * min, true), P(240 * min, false))
        val drawn = HaFill.visible(items, { it.at }, { it.ha })
        assertEquals(listOf(Span(0, 120 * min), Span(120 * min, 240 * min)), HaFill.filledSpans(drawn, { it.at }, { it.ha }))
    }

    // ---- Wording ----

    @Test fun checkedAgainstChangedWording() {
        val reading = now - 2 * 3_600_000L - 5 * min // 2 h 5 min ago
        // Fresh sync, old reading.
        assertEquals("Checked 6 min ago · unchanged since ${HaFill.clock(reading, now, utc)}", HaFill.text(reading, now - 6 * min, now, utc))
        assertEquals("Checked just now · unchanged since ${HaFill.clock(reading, now, utc)}", HaFill.text(reading, now, now, utc))
        // The reading is about as new as the sync: just the age.
        assertEquals("Updated 4 min ago", HaFill.text(now - 4 * min, now - 3 * min, now, utc))
        // No sync time (a row from before): the old wording.
        assertEquals("Updated 2 h ago", HaFill.text(reading, null, now, utc))
        // The sync itself is old.
        assertEquals("Last checked 45 min ago · unchanged since ${HaFill.clock(reading, now, utc)}", HaFill.text(reading, now - 45 * min, now, utc))
    }

    @Test fun clockNamesTheDayWhenItIsNotToday() {
        val noon = 1_800_000_000_000L - (1_800_000_000_000L % 86_400_000L) + 12 * 3_600_000L
        assertEquals("12:00", HaFill.clock(noon, noon + 3_600_000L, utc))
        assertTrue(HaFill.clock(noon, noon + 30 * 3_600_000L, utc).endsWith(" 12:00"))
        assertTrue(HaFill.clock(noon, noon + 30 * 3_600_000L, utc).length > 5)
    }

    @Test fun statusLineUsesTheWording() {
        val reading = now - 2 * 3_600_000L
        val s = BatteryState(deviceId = "ha:sensor.x", name = "X", kind = DeviceKind.OTHER, level = 64, chargeState = ChargeState.UNKNOWN,
            timestampMs = reading, haCheckedAtMs = now - 6 * min)
        val line = DeviceStatusText.homeAssistant(s, now)
        assertTrue(line, line.startsWith("Checked 6 min ago · unchanged since "))
        val low = DeviceStatusText.homeAssistant(s.copy(level = 10), now)
        assertTrue(low, low.startsWith("Low · checked 6 min ago · unchanged since "))
        assertEquals("Unavailable in Home Assistant · 6 min ago", DeviceStatusText.homeAssistant(s.copy(connected = false), now))
    }
}
