package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargeDisplay.Kind
import com.rehansyed.batterysync.shared.ComplicationLook.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** On power but not charging ([ChargeState.NOT_CHARGING]) is the plug state at any level: "Plugged in" below 100 %, "Full · on charger" at 100 %. */
class PluggedDisplayTest {
    private val now = 10_000_000_000L

    private fun state(
        level: Int, charge: ChargeState = ChargeState.NOT_CHARGING, kind: DeviceKind = DeviceKind.PHONE,
        connected: Boolean = true, ageMs: Long = 0,
    ) = BatteryState(
        deviceId = if (kind == DeviceKind.PHONE) "phone" else "x", name = "Pixel 8", kind = kind, level = level,
        chargeState = charge, connected = connected, timestampMs = now - ageMs,
    )

    @Test fun pluggedAtAnyLevelBelowFullIsPlugged() {
        for (level in listOf(1, 5, 15, 50, 88, 99)) assertEquals("level $level", Kind.PLUGGED, ChargeDisplay.of(state(level), now))
    }

    @Test fun pluggedAtOneHundredIsFullOnCharger() = assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(state(100), now))

    @Test fun offPowerAndChargingAreUnchanged() {
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(state(88, ChargeState.DISCHARGING), now))
        assertEquals(Kind.CHARGING, ChargeDisplay.of(state(88, ChargeState.CHARGING), now))
        assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(state(88, ChargeState.FULL), now))
    }

    @Test fun aStaleOrUnlinkedReadingIsNeverPlugged() {
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(state(88, connected = false), now))
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(state(88, ageMs = 24 * 3_600_000L, kind = DeviceKind.CONTROLLER), now))
    }

    @Test fun wordsBadgeAndSpeech() {
        assertEquals("Plugged in", ChargeDisplay.text(Kind.PLUGGED))
        assertEquals("plugged in", ChargeDisplay.lowerText(Kind.PLUGGED))
        assertEquals(", plugged in", ChargeDisplay.spoken(Kind.PLUGGED))
        assertEquals(StateBadge.FULL, StateBadges.forCharge(Kind.PLUGGED))
        assertFalse(ChargeDisplay.stripes(Kind.PLUGGED))
        assertTrue(ChargeDisplay.plug(Kind.PLUGGED) && ChargeDisplay.plug(Kind.FULL_ON_CHARGER) && !ChargeDisplay.plug(Kind.CHARGING))
    }

    @Test fun pluggedAtOrBelowTheLowLevelIsCriticalRedWithThePlug() {
        for (level in listOf(1, 9, 15)) {
            assertEquals("level $level", DisplayRules.Family.LOW, DisplayRules.family(state(level), now))
            assertEquals("level $level", Kind.PLUGGED, ChargeDisplay.of(state(level), now))
            assertEquals(StateBadge.FULL, StateBadges.of(ChargeDisplay.of(state(level), now), low = true))
        }
        assertEquals(DisplayRules.Family.SELF, DisplayRules.family(state(16), now))
        assertEquals(DisplayRules.Family.LOW, DisplayRules.family(state(5, ChargeState.DISCHARGING), now))
        // Charging rows stay as they are: never critical.
        assertEquals(DisplayRules.Family.SELF, DisplayRules.family(state(5, ChargeState.CHARGING), now))
        // Not connected stays grey.
        assertEquals(DisplayRules.Family.STALE, DisplayRules.family(state(5, connected = false), now))
    }

    @Test fun complicationPluggedAtOrBelowTheLowLevelIsTheCriticalLook() {
        for (level in listOf(2, 9, 15)) {
            val look = ComplicationLook.of(state(level), now)
            assertEquals("level $level", State.CRITICAL, look)
            assertTrue(ComplicationLook.ownsColour(look))
        }
        // Charging stays the charging look (green); above the threshold the plug keeps the face's colours.
        assertEquals(State.CHARGING, ComplicationLook.of(state(9, ChargeState.CHARGING), now))
        assertEquals(State.FULL, ComplicationLook.of(state(16), now))
    }

    @Test fun complicationUsesThePlugStateAboveTheLowLevelInTheFacesColours() {
        for (level in listOf(16, 50, 99)) {
            val look = ComplicationLook.of(state(level), now)
            assertEquals(State.FULL, look)
            assertFalse(ComplicationLook.ownsColour(look))
            assertEquals("PLUG", ComplicationLook.title(look, level))
            assertEquals(", plugged in", ComplicationLook.spoken(look, level))
        }
        assertEquals("FULL", ComplicationLook.title(State.FULL, 100))
        assertEquals(", full, on charger", ComplicationLook.spoken(State.FULL, 100))
    }

    @Test fun notificationTextSaysPluggedIn() {
        assertEquals("Pixel 8 · 88% · plugged in", NotificationText.title("Pixel 8", 88, false, null, plugged = true))
        assertEquals("88% · plugged in", NotificationText.shortTitle("Pixel 8", 88, false, null, plugged = true))
        val block = NotificationText.block(88, false, false, null, null, null, null, now, { "19:55" }, plugged = true)
        assertEquals("plugged in", block.label)
        assertEquals("88% plugged in", NotificationText.minimizedTitle(88, false, false, null, null, null, null, now, { "19:55" }, plugged = true))
    }

    @Test fun notificationRowAndCellDrawThePlugWithPluggedWords() {
        val row = NotificationRows.deviceRow(state(88, kind = DeviceKind.CONTROLLER), now)
        assertTrue(row.full && row.charging && row.plugged)
        assertEquals("Plugged in", row.line)
        assertFalse(row.showsStripes)
        val cell = NotificationCells.build(listOf(state(40, kind = DeviceKind.CONTROLLER)), now, { "19:55" }).cells.single()
        assertEquals("plugged in", cell.stat)
        assertEquals(StateBadge.FULL, StateBadges.of(cell.charging, cell.full, cell.low))
        assertFalse(cell.low)
        // At 100 % the old words stay.
        val full = NotificationCells.build(listOf(state(100, kind = DeviceKind.CONTROLLER)), now, { "19:55" }).cells.single()
        assertEquals("full · on charger", full.stat)
    }

    @Test fun widgetRowDrawsThePlugAndNeverNudgesUnplug() {
        val row = WidgetRows.build(listOf(state(88)), now).single()
        assertEquals(WidgetStatus.CHARGING, row.status)
        assertTrue(row.full && row.plugged)
        assertFalse(row.stripes)
        assertEquals(StateBadge.FULL, StateBadges.of(row))
        assertNull(WidgetChargeLine.of(row, DisplayUnits()))
        assertEquals("Plugged in", WidgetSecondLine.of(row, DevicePriority.Rank.CONNECTED, DisplayUnits(), now).text)
        assertFalse(FullSince.fullIds(listOf(state(88)), now).isNotEmpty())
    }

    @Test fun macExternalPowerNotChargingMapsToNotCharging() {
        val info = MacInfo(id = "m1", name = "MacBook", model = "Mac14,9", battery = MacBattery(level = 80, charging = false, external = true))
        val s = MacMerge.macState(info, now, now)!!
        assertEquals(ChargeState.NOT_CHARGING, s.chargeState)
        assertEquals(Kind.PLUGGED, ChargeDisplay.of(s, now))
        val full = MacMerge.macState(info.copy(battery = MacBattery(level = 100, charging = false, external = true)), now, now)!!
        assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(full, now))
    }
}
