package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where each kind of state reaches the phone from, and that a widget cell carries it. */
class ConnectionSourceTest {
    private val now = 10_000_000L

    private fun state(id: String, kind: DeviceKind = DeviceKind.CONTROLLER, name: String = id, level: Int = 60) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = now,
    )

    @Test fun thePhoneItselfHasNoGlyph() {
        val s = sourceOf(state("phone", DeviceKind.PHONE))
        assertEquals(ConnectionSource.PhoneItself, s)
        assertNull(s.glyph); assertNull(s.label)
    }

    @Test fun theWatchAndWhatItReportsAreTheWatchApp() {
        assertEquals(ConnectionSource.WatchApp, sourceOf(state("watch", DeviceKind.WATCH)))
        assertEquals(ConnectionSource.WatchApp, sourceOf(state("watchbt:AA:BB:CC:DD:EE:FF", DeviceKind.EARBUDS)))
        assertEquals(ConnectionSource.Glyph.WATCH, ConnectionSource.WatchApp.glyph)
    }

    @Test fun theMacItselfAndDevicesOnlyItSeesAreViaTheMac() {
        val mac = state("mac:abc", DeviceKind.LAPTOP, name = "MacBook Pro")
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), sourceOf(mac))
        assertEquals("via MacBook Pro", sourceOf(mac).label)
        // Devices only the Mac sees: by flag, or by a Mac-only id, named after the Mac found among the states.
        val macName = ConnectionSource.macNameOf(listOf(state("phone", DeviceKind.PHONE), mac))
        assertEquals("MacBook Pro", macName)
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), sourceOf(state("AA:BB:CC:DD:EE:FF").copy(fromMac = true), macName))
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), sourceOf(state("macdev:keyboard|OTHER"), macName))
        // Without a Mac among the states the neutral name is used.
        assertEquals(ConnectionSource.ViaMac("Mac"), sourceOf(state("macdev:keyboard|OTHER")))
        assertEquals(ConnectionSource.Glyph.LAPTOP, sourceOf(mac).glyph)
    }

    @Test fun aSharedDeviceIsViaTheMacOnlyWhenTheMacSuppliedItsLevel() {
        val fromMac = state("AA:BB:CC:DD:EE:FF").copy(valueSources = mapOf("level" to MacMerge.SRC_MAC))
        val fromPhone = state("AA:BB:CC:DD:EE:FF").copy(valueSources = mapOf("level" to MacMerge.SRC_PHONE, "case" to MacMerge.SRC_MAC))
        assertEquals(ConnectionSource.ViaMac("Studio"), sourceOf(fromMac, "Studio"))
        assertEquals(ConnectionSource.DirectBluetooth, sourceOf(fromPhone, "Studio"))
    }

    @Test fun homeAssistantRowsAreHomeAssistant() {
        assertEquals(ConnectionSource.HomeAssistantSource, sourceOf(state("ha:sensor.doorbell_battery")))
        assertEquals(ConnectionSource.HomeAssistantSource, sourceOf(state("AA:BB:CC:DD:EE:FF").copy(valueSources = mapOf("level" to MacMerge.SRC_HOME_ASSISTANT))))
        assertEquals(ConnectionSource.Glyph.HOME, ConnectionSource.HomeAssistantSource.glyph)
    }

    @Test fun everythingElseIsDirectBluetooth() {
        for (kind in listOf(DeviceKind.EARBUDS, DeviceKind.HEADPHONES, DeviceKind.CONTROLLER, DeviceKind.OTHER)) {
            val s = sourceOf(state("AA:BB:CC:DD:EE:FF", kind))
            assertEquals(ConnectionSource.DirectBluetooth, s)
            assertEquals(ConnectionSource.Glyph.BLUETOOTH, s.glyph)
            assertEquals("via Bluetooth", s.label)
        }
    }

    // ---- widget cells --------------------------------------------------------------------------------------------------

    private fun rows(vararg s: BatteryState, mode: EarbudsMode = EarbudsMode.COMBINED) = WidgetRows.build(s.toList(), now, earbuds = mode).associateBy { it.rowId }

    @Test fun everyWidgetRowCarriesItsSource() {
        val r = rows(
            state("phone", DeviceKind.PHONE), state("watch", DeviceKind.WATCH), state("mac:1", DeviceKind.LAPTOP, name = "MacBook Pro"),
            state("pad"), state("ha:sensor.x"), state("AA:BB:CC:DD:EE:01").copy(fromMac = true),
        )
        assertEquals(ConnectionSource.PhoneItself, r.getValue("phone").source)
        assertEquals(ConnectionSource.WatchApp, r.getValue("watch").source)
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), r.getValue("mac:1").source)
        assertEquals(ConnectionSource.DirectBluetooth, r.getValue("pad").source)
        assertEquals(ConnectionSource.HomeAssistantSource, r.getValue("ha:sensor.x").source)
        // A device only the Mac sees is named after the Mac that is in the same list.
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), r.getValue("AA:BB:CC:DD:EE:01").source)
    }

    @Test fun everySplitPartCarriesItsDevicesSource() {
        val buds = BatteryState(
            deviceId = "AA:BB:CC:DD:EE:02", name = "Buds", kind = DeviceKind.EARBUDS, level = 55, chargeState = ChargeState.DISCHARGING,
            timestampMs = now, leftLevel = 60, rightLevel = 55, caseLevel = 90, partsAtMs = now, fromMac = true,
        )
        val r = WidgetRows.build(listOf(state("mac:1", DeviceKind.LAPTOP, name = "Studio"), buds), now, earbuds = EarbudsMode.SPLIT).filter { it.grouped }
        assertEquals(3, r.size)
        assertTrue(r.all { it.source == ConnectionSource.ViaMac("Studio") })
    }

    @Test fun theSourceReachesThePlannedCells() {
        val plan = WidgetSlots.plan(listOf(state("phone", DeviceKind.PHONE), state("mac:1", DeviceKind.LAPTOP, name = "Air"), state("pad")), now, 15, WidgetSizeClass.WIDE)
        val bySource = plan.cells.filterIsInstance<WidgetCell.Single>().associate { it.row.deviceId to it.row.source }
        assertEquals(ConnectionSource.ViaMac("Air"), bySource["mac:1"])
        assertEquals(ConnectionSource.DirectBluetooth, bySource["pad"])
    }

    // ---- when the glyph is drawn -----------------------------------------------------------------------------------------------

    @Test fun theGlyphIsTheFirstThingToGoBeforeThePercentShrinksOrTheIconGoes() {
        val src = ConnectionSource.DirectBluetooth
        val need = WidgetPercentFit.textWidthDp(100, WidgetPercentFit.NORMAL_SP, 1f)
        // Room for the text at its normal size and the glyph: drawn. A hair less: dropped, with the text still at its normal size.
        assertTrue(WidgetSourceFit.shows(src, 100, need + WidgetSourceFit.GLYPH_DP + WidgetSourceFit.GAP_DP, 1f))
        val tight = need + WidgetSourceFit.GLYPH_DP + WidgetSourceFit.GAP_DP - 0.5f
        assertEquals(false, WidgetSourceFit.shows(src, 100, tight, 1f))
        val fit = WidgetPercentFit.fit(100, tight, 28f, 1f)
        assertEquals(WidgetPercentFit.NORMAL_SP, fit.sizeSp, 0f); assertEquals(false, fit.dropIcon)
        // No measured room: drawn.
        assertTrue(WidgetSourceFit.shows(src, 100, null, 1f))
        // The phone's own row carries the sync glyph too (the battery-sync app on the device itself).
        assertTrue(WidgetSourceFit.shows(ConnectionSource.PhoneItself, 50, null, 1f))
        // Larger text needs more room.
        assertEquals(false, WidgetSourceFit.shows(src, 100, need + 14f, 1.5f))
    }
}
