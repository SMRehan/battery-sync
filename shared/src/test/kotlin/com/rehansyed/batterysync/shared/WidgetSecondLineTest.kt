package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 5 smart widgets: the second line per class, its rate, where the glyph goes per size, the legend and the spoken description. */
class WidgetSecondLineTest {
    private val now = 10_000_000L
    private val min = 60_000L
    private val ma = DisplayUnits(current = CurrentUnit.MA)
    private val low = DisplayRules.DEFAULT_LOW_LEVEL

    private fun state(
        id: String = "d", kind: DeviceKind = DeviceKind.CONTROLLER, level: Int = 50, cs: ChargeState = ChargeState.DISCHARGING,
        rate: Double? = null, current: Int? = null, estimated: Boolean = true, name: String = id, cap: Double? = null,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = cs, currentMa = current, timestampMs = now,
        drainPctPerHour = rate, rateEstimated = estimated, rateAtMs = if (rate != null) now else null, capacityMah = cap,
    )

    private fun row(s: BatteryState) = WidgetRows.build(listOf(s), now, low).single()

    private fun line(s: BatteryState, rank: DevicePriority.Rank, units: DisplayUnits = ma) = WidgetSecondLine.of(row(s), rank, units, now)

    // ---- the reason, per class ----------------------------------------------------------------------------------------------

    @Test fun justFullSaysFullUnplug() {
        val l = line(state(level = 100, cs = ChargeState.FULL), DevicePriority.Rank.JUST_FULL)
        assertEquals(WidgetSecondLine.Reason.JUST_FULL, l.reason)
        assertEquals("Full · unplug", l.text)
    }

    @Test fun lowSaysHowLongIsLeftAtTheCurrentDrain() {
        val l = line(state(level = 12, rate = -8.0), DevicePriority.Rank.LOW)
        assertEquals(WidgetSecondLine.Reason.LOW, l.reason)
        assertEquals("Low · ~1 h 30 min", l.text)
        // 8 %/h of 4 %: half an hour.
        assertEquals("Low · ~30 min", line(state(level = 4, rate = -8.0), DevicePriority.Rank.LOW).text)
    }

    @Test fun lowWithoutADrainRateIsJustLow() {
        assertEquals("Low", line(state(level = 12), DevicePriority.Rank.LOW).text)
    }

    @Test fun lowOnAWatchUsesItsMeasuredCurrentOverItsCapacity() {
        // 330 mA of 3300 mAh is 10 %/h: 15 % lasts 1 h 30 min.
        val w = state("watch", DeviceKind.WATCH, level = 15, current = -330, cap = 3300.0, estimated = false)
        assertEquals("Low · ~1 h 30 min", line(w, DevicePriority.Rank.LOW).text)
    }

    @Test fun fastDrainShowsTheRateThenFast() {
        val l = line(state(level = 38, rate = -9.0), DevicePriority.Rank.DRAINING_FAST)
        assertEquals(WidgetSecondLine.Reason.FAST_DRAIN, l.reason)
        assertEquals("≈ −9 %/h · fast", l.text)
        assertEquals("≈ −9 %/h", l.rate)
        // A measured current leads with the mA, no "≈".
        val w = state("watch", DeviceKind.WATCH, level = 60, current = -566, estimated = false)
        assertEquals("−566 mA · fast", line(w, DevicePriority.Rank.DRAINING_FAST).text)
        // No rate known: still says why.
        assertEquals("Draining fast", line(state(level = 60), DevicePriority.Rank.DRAINING_FAST).text)
    }

    @Test fun chargingShowsTheRateOrCharging() {
        val l = line(state(level = 64, cs = ChargeState.CHARGING, rate = 18.0), DevicePriority.Rank.CHARGING)
        assertEquals(WidgetSecondLine.Reason.CHARGING, l.reason)
        assertEquals("≈ +18 %/h", l.text)
        assertEquals("+410 mA", line(state("watch", DeviceKind.WATCH, level = 70, cs = ChargeState.CHARGING, current = 410, estimated = false), DevicePriority.Rank.CHARGING).text)
        assertEquals("Charging", line(state(level = 64, cs = ChargeState.CHARGING), DevicePriority.Rank.CHARGING).text)
    }

    @Test fun otherConnectedDevicesShowTheirRateOrNothing() {
        val l = line(state(level = 45, rate = -0.6), DevicePriority.Rank.CONNECTED)
        assertEquals(WidgetSecondLine.Reason.RATE, l.reason)
        assertEquals("≈ −0.6 %/h", l.text)
        // Rate first: with none the line is empty and the cell keeps its own status.
        val none = line(state(level = 45), DevicePriority.Rank.CONNECTED)
        assertEquals(WidgetSecondLine.Reason.NONE, none.reason)
        assertNull(none.text)
    }

    // Changed deliberately: plugged in and holding is the plug state ("Plugged in"), no longer "Holding at N%".
    @Test fun pluggedInButNotChargingSaysPluggedIn() {
        val l = line(state("phone", DeviceKind.PHONE, level = 80, cs = ChargeState.NOT_CHARGING), DevicePriority.Rank.CONNECTED)
        assertEquals(WidgetSecondLine.Reason.HOLDING, l.reason)
        assertEquals("Plugged in", l.text)
    }

    @Test fun theNotConnectedRankHasNoReason() {
        assertNull(line(state(level = 45, rate = -3.0), DevicePriority.Rank.NOT_CONNECTED).text)
    }

    // ---- rate shown or hidden -----------------------------------------------------------------------------------------------

    @Test fun theRateIsHiddenWhenItIsStaleOrUnknown() {
        // A rate whose newest reading is older than the stale window is not shown.
        val old = state(level = 45, rate = -5.0).copy(rateAtMs = now - RateEstimator.STALE_MS - min)
        assertNull(line(old, DevicePriority.Rank.CONNECTED).rate)
        assertNull(line(state(level = 45), DevicePriority.Rank.CONNECTED).rate)
        assertEquals("≈ −5 %/h", line(state(level = 45, rate = -5.0), DevicePriority.Rank.CONNECTED).rate)
    }

    @Test fun theRateFollowsTheUnitsSetting() {
        val phone = state("phone", DeviceKind.PHONE, level = 80, current = -412, estimated = false)
        assertEquals("−412 mA", line(phone, DevicePriority.Rank.CONNECTED, ma).text)
        val watts = DisplayUnits(current = CurrentUnit.WATT)
        assertTrue(line(phone.copy(voltageMv = 3900), DevicePriority.Rank.CONNECTED, watts).text!!.endsWith(" W"))
    }

    // ---- the plan carries the rank ------------------------------------------------------------------------------------------

    @Test fun everyPlannedCellKnowsWhyItIsThere() {
        val states = listOf(
            state("phone", DeviceKind.PHONE, level = 80),
            state("fullpad", level = 100, cs = ChargeState.FULL), state("lowdev", level = 9), state("chg", level = 40, cs = ChargeState.CHARGING),
            state("fast", DeviceKind.WATCH, level = 80, rate = -30.0), state("plain", level = 60),
        )
        val signals = DevicePriority.Signals(fullSinceMs = mapOf("fullpad" to now - 5 * min))
        val plan = WidgetSlots.plan(states, now, low, WidgetSizeClass.TALL, signals = signals)
        val ranks = plan.cells.filterIsInstance<WidgetCell.Single>().associate { it.row.deviceId to it.rank }
        assertEquals(DevicePriority.Rank.JUST_FULL, ranks["fullpad"])
        assertEquals(DevicePriority.Rank.LOW, ranks["lowdev"])
        assertEquals(DevicePriority.Rank.DRAINING_FAST, ranks["fast"])
        assertEquals(DevicePriority.Rank.CHARGING, ranks["chg"])
        assertEquals(DevicePriority.Rank.CONNECTED, ranks["plain"])
        assertEquals(listOf("fullpad", "lowdev", "fast", "chg", "plain", "phone"), plan.cells.map { (it as WidgetCell.Single).row.deviceId })
        // The line each says.
        val lines = plan.cells.filterIsInstance<WidgetCell.Single>().associate { it.row.deviceId to WidgetSecondLine.of(it.row, it.rank, ma, now).text }
        assertEquals("Full · unplug", lines["fullpad"])
        assertTrue(lines["lowdev"]!!.startsWith("Low"))
        assertTrue(lines["fast"]!!.endsWith("· fast"))
    }

    // ---- where the glyph goes ---------------------------------------------------------------------------------------------

    @Test fun theGlyphLeadsTheSecondLineOnTheCardsAndSitsInTheCornerOnTheCells() {
        for (s in listOf(WidgetSizeClass.WIDE, WidgetSizeClass.TALL, WidgetSizeClass.HERO)) assertEquals(s.name, GlyphPlacement.LEADS_LINE, WidgetSourceFit.placement(s))
        for (s in listOf(WidgetSizeClass.ROW, WidgetSizeClass.GRID, WidgetSizeClass.SMALL, WidgetSizeClass.ONE, WidgetSizeClass.PAIR)) {
            assertEquals(s.name, GlyphPlacement.TOP_END, WidgetSourceFit.placement(s))
        }
        assertEquals(11f, WidgetSourceFit.GLYPH_DP, 0f)
    }

    @Test fun theCornerGlyphGoesBeforeThePercentShrinks() {
        val src = ConnectionSource.DirectBluetooth
        val need = WidgetPercentFit.textWidthDp(100, WidgetPercentFit.NORMAL_SP, 1f)
        assertTrue(WidgetSourceFit.showsInCorner(src, 100, need, 1f))
        assertFalse(WidgetSourceFit.showsInCorner(src, 100, need - 0.5f, 1f))
        assertTrue(WidgetSourceFit.showsInCorner(src, 100, null, 1f))
        assertFalse(WidgetSourceFit.showsInCorner(src, 100, need + 20f, 2f))
    }

    // ---- glyph per path and the legend ------------------------------------------------------------------------------------

    @Test fun eachPathHasItsGlyph() {
        assertEquals(SourceGlyph.SYNC, SourceGlyph.of(ConnectionSource.PhoneItself))
        assertEquals(SourceGlyph.SYNC, SourceGlyph.of(ConnectionSource.WatchApp))
        assertEquals(SourceGlyph.BLUETOOTH, SourceGlyph.of(ConnectionSource.DirectBluetooth))
        assertEquals(SourceGlyph.LAPTOP, SourceGlyph.of(ConnectionSource.ViaMac("MacBook Pro")))
        assertEquals(SourceGlyph.HOME, SourceGlyph.of(ConnectionSource.HomeAssistantSource))
        assertEquals(SourceGlyph.DESKTOP, SourceGlyph.fromName("DESKTOP"))
        assertEquals(SourceGlyph.PHONE, SourceGlyph.fromName("phone"))
        assertNull(SourceGlyph.fromName("nonsense"))
        assertEquals(listOf("sync", "bluetooth", "laptop", "desktop", "home", "phone"), SourceGlyph.entries.map { it.key })
    }

    @Test fun theLegendListsEveryPathOnce() {
        assertEquals("Where readings come from", SourceLegend.TITLE)
        assertEquals(SourceGlyph.entries.toList(), SourceLegend.rows.map { it.glyph })
        assertTrue(SourceLegend.rows.all { it.label.isNotBlank() })
        assertEquals("via a MacBook", SourceLegend.rows.first { it.glyph == SourceGlyph.LAPTOP }.label)
        assertEquals("via a Mac mini", SourceLegend.rows.first { it.glyph == SourceGlyph.DESKTOP }.label)
    }

    // ---- what a screen reader hears ---------------------------------------------------------------------------------------

    @Test fun descriptionsSpellOutThePath() {
        assertEquals(
            "SMR's Watch 100%, full, unplug, via watch app",
            WidgetSecondLine.description("SMR's Watch", 100, "Full · unplug", WidgetSecondLine.sourceLabel(ConnectionSource.WatchApp)),
        )
        assertEquals(
            "MacBook Pro 76%, about −8.4 W, via MacBook Pro",
            WidgetSecondLine.description("MacBook Pro", 76, "≈ −8.4 W", ConnectionSource.ViaMac("MacBook Pro").label),
        )
        assertEquals(
            "Wireless controller 12%, low, about 1 h 45 min, via Bluetooth",
            WidgetSecondLine.description("Wireless controller", 12, "Low · ~1 h 45 min", ConnectionSource.DirectBluetooth.label),
        )
        assertEquals("Pixel 8 82%, −412 mA, on this phone", WidgetSecondLine.description("Pixel 8", 82, "−412 mA", WidgetSecondLine.sourceLabel(ConnectionSource.PhoneItself)))
        // Nothing to say: just the name and level.
        assertEquals("Keychron K6 64%", WidgetSecondLine.description("Keychron K6", 64, null, null))
    }
}
