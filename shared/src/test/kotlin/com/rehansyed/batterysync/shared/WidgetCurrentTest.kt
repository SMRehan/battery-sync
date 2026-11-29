package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetCurrentTest {
    private val now = 10_000_000L
    private val ma = DisplayUnits(current = CurrentUnit.MA)
    private val watt = DisplayUnits(current = CurrentUnit.WATT)

    private fun phone(currentMa: Int?, voltageMv: Int? = 4_000, ageMs: Long = 0, connected: Boolean = true) = BatteryState(
        deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 58,
        chargeState = if ((currentMa ?: 0) > 0) ChargeState.CHARGING else ChargeState.DISCHARGING,
        connected = connected, timestampMs = now - ageMs, currentMa = currentMa, voltageMv = voltageMv,
    )

    private fun phoneRow(currentMa: Int?, voltageMv: Int? = 4_000, ageMs: Long = 0): WidgetRow =
        WidgetRows.build(listOf(phone(currentMa, voltageMv, ageMs)), now).single()

    @Test fun formatsPositiveAndNegativeInMa() {
        assertEquals(WidgetCurrentText("+1,450 mA", true), WidgetCurrent.of(phoneRow(1450), ma))
        assertEquals(WidgetCurrentText("−566 mA", false), WidgetCurrent.of(phoneRow(-566), ma))
    }

    @Test fun formatsPositiveAndNegativeInWatts() {
        // 1,800 mA at 4.0 V is 7.2 W.
        assertEquals("+7.2 W", WidgetCurrent.of(phoneRow(1800, 4_000), watt)?.text)
        assertEquals("−2.3 W", WidgetCurrent.of(phoneRow(-566, 4_000), watt)?.text)
    }

    @Test fun usesTheSharedFormatterVerbatim() {
        for (v in listOf(1450, -566, 1200, -3000)) for (u in listOf(ma, watt)) {
            assertEquals(u.current(v, 4_000), WidgetCurrent.of(phoneRow(v), u)?.text)
        }
    }

    @Test fun wattsFallBackToTheNominalVoltage() {
        // 1,000 mA at the nominal 3.85 V is 3.9 W (3.85 rounds to 3.9).
        assertEquals("+3.9 W", WidgetCurrent.of(phoneRow(1000, voltageMv = null), watt)?.text)
    }

    @Test fun hiddenWhenNullZeroOrStale() {
        assertNull(WidgetCurrent.of(phoneRow(null), ma))
        assertNull(WidgetCurrent.of(phoneRow(0), ma))
        // Older than the phone card's freshness limit: the same isStale rule hides it.
        val staleAge = DisplayRules.STALE_AFTER_MS + 1_000
        assertTrue(DisplayRules.isStale(phone(1450, ageMs = staleAge), now))
        // Widgets leave a stale device out altogether, so there is no row and no current to draw.
        assertTrue(WidgetRows.build(listOf(phone(1450, ageMs = staleAge)), now).isEmpty())
        // Just inside the window it is still live and carries the current.
        assertEquals(1450, phoneRow(1450, ageMs = DisplayRules.STALE_AFTER_MS - 1_000).currentMa)
    }

    @Test fun aSignedZeroInWattsIsHidden() {
        assertNull(WidgetCurrent.of(phoneRow(5, 4_000), watt))
        assertEquals("+5 mA", WidgetCurrent.of(phoneRow(5, 4_000), ma)?.text)
    }

    @Test fun onlyThePhoneRowCarriesACurrent() {
        val watch = BatteryState(deviceId = "w", name = "Watch", kind = DeviceKind.WATCH, level = 40, chargeState = ChargeState.DISCHARGING,
            connected = true, timestampMs = now, currentMa = -90, voltageMv = 4_000)
        val rows = WidgetRows.build(listOf(phone(-566), watch), now)
        assertEquals(-566, rows.first { it.kind == DeviceKind.PHONE }.currentMa)
        assertNull(rows.first { it.kind == DeviceKind.WATCH }.currentMa)
        assertNull(WidgetCurrent.of(rows.first { it.kind == DeviceKind.WATCH }, ma))
    }

    @Test fun dropOrderPerSizeClass() {
        val s = WidgetCurrentRule
        // One-row sizes never draw it.
        for (k in listOf(WidgetSizeClass.ONE, WidgetSizeClass.SMALL, WidgetSizeClass.PAIR, WidgetSizeClass.ROW)) {
            assertFalse(k.name, s.shows(k, 1.0f))
        }
        // The roomier sizes draw it at the default size ...
        for (k in listOf(WidgetSizeClass.GRID, WidgetSizeClass.TALL, WidgetSizeClass.HERO, WidgetSizeClass.WIDE)) assertTrue(k.name, s.shows(k, 1.0f))
        // ... and give it up in order as the text grows: grid, then tall, then hero, all before the labels go.
        assertFalse(s.shows(WidgetSizeClass.GRID, 1.15f)); assertTrue(s.shows(WidgetSizeClass.TALL, 1.15f)); assertTrue(s.shows(WidgetSizeClass.HERO, 1.15f))
        assertFalse(s.shows(WidgetSizeClass.TALL, 1.3f)); assertTrue(s.shows(WidgetSizeClass.HERO, 1.3f))
        assertFalse(s.shows(WidgetSizeClass.HERO, 1.5f))
        assertTrue(s.dropsFromFontScale(WidgetSizeClass.HERO) < WidgetCurrentRule.LABELS_DROP_FONT_SCALE)
    }

    @Test fun placementAndTypePerSize() {
        val r = WidgetCurrentRule
        for (k in listOf(WidgetSizeClass.ONE, WidgetSizeClass.SMALL, WidgetSizeClass.PAIR, WidgetSizeClass.ROW)) {
            assertEquals(k.name, CurrentPlacement.NONE, r.placement(k))
        }
        assertEquals(CurrentPlacement.TWO_LINE, r.placement(WidgetSizeClass.GRID))
        for (k in listOf(WidgetSizeClass.WIDE, WidgetSizeClass.TALL, WidgetSizeClass.HERO)) assertEquals(k.name, CurrentPlacement.UNDER_NAME, r.placement(k))
        // Every size that places a current also shows it at normal text; every size without one never shows it.
        for (k in WidgetSizeClass.entries) assertEquals(k.name, r.placement(k) != CurrentPlacement.NONE, r.shows(k, 1.0f))
        assertEquals(12, r.textSp(WidgetSizeClass.HERO))
        assertEquals(11, r.textSp(WidgetSizeClass.WIDE))
        assertEquals(11, r.textSp(WidgetSizeClass.GRID))
    }

    @Test fun theCurrentNeverCostsADeviceItsSlot() {
        // Dropping the current is free: the allocator gives the same cells whether the size draws it or not.
        val s = listOf(phone(-400)) + (1..5).map {
            BatteryState(deviceId = "d$it", name = "d$it", kind = DeviceKind.CONTROLLER, level = 20 + it * 10, chargeState = ChargeState.DISCHARGING, timestampMs = now)
        }
        val wide = WidgetSlots.plan(s, now, 15, WidgetSizeClass.WIDE)
        val tall = WidgetSlots.plan(s, now, 15, WidgetSizeClass.TALL)
        assertEquals(wide.cells.size, tall.cells.size)
        // 4x1 (no current) still shows icon and level for the phone when it fits.
        val row = WidgetSlots.plan(s.take(3), now, 15, WidgetSizeClass.ROW)
        assertTrue(row.phoneShown)
        assertNull(WidgetCurrent.of((row.cells.first() as WidgetCell.Single).row.copy(currentMa = null), ma))
    }

    // --- refresh cap ---

    private fun drawn(level: Int = 58, currentMa: Int? = 1450, at: Long = now, units: DisplayUnits = ma): WidgetRefreshRule.Drawn {
        val s = phone(currentMa).copy(level = level)
        return WidgetRefreshRule.drawn(WidgetRows.build(listOf(s), at), units, at)
    }

    @Test fun firstDrawIsImmediate() = assertEquals(0L, WidgetRefreshRule.waitMs(null, drawn()))

    @Test fun aLevelChangeAlwaysRedraws() {
        val last = drawn(level = 58, at = now)
        assertEquals(0L, WidgetRefreshRule.waitMs(last, drawn(level = 59, at = now + 1_000)))
    }

    @Test fun aUnitChangeRedrawsAtOnce() {
        val last = drawn(at = now)
        assertEquals(0L, WidgetRefreshRule.waitMs(last, drawn(at = now + 1_000, units = watt)))
    }

    @Test fun aCurrentOnlyChangeWaitsOutTheMinute() {
        val last = drawn(currentMa = 1450, at = now)
        val next = drawn(currentMa = 1210, at = now + 20_000)
        assertEquals("+1,210 mA", next.currentText)
        assertEquals(40_000L, WidgetRefreshRule.waitMs(last, next))
        assertEquals(0L, WidgetRefreshRule.waitMs(last, drawn(currentMa = 1210, at = now + 60_000)))
        assertEquals(0L, WidgetRefreshRule.waitMs(last, drawn(currentMa = 1210, at = now + 90_000)))
    }

    @Test fun aChargeStateFlipRedrawsAtOnce() {
        val last = drawn(currentMa = 1450, at = now)
        // Charge state differs, so this one is a content change and draws at once.
        assertEquals(0L, WidgetRefreshRule.waitMs(last, drawn(currentMa = -300, at = now + 5_000)))
    }

    @Test fun anIdenticalDrawIsAlsoCapped() {
        val last = drawn(at = now)
        assertEquals(30_000L, WidgetRefreshRule.waitMs(last, drawn(at = now + 30_000)))
    }

    @Test fun aClockThatWentBackRedraws() {
        assertEquals(0L, WidgetRefreshRule.waitMs(drawn(at = now), drawn(at = now - 5_000)))
    }
}
