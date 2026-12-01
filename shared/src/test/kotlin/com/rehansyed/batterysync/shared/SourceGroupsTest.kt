package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceGroupsTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val mbp = SourceGroups.MacHead("mbp", "MacBook Pro", lastSyncMs = now - 1 * min)
    private val mini = SourceGroups.MacHead("mini", "Mac mini", desktop = true, lastSyncMs = now - 3 * min)

    private fun st(
        id: String, name: String, kind: DeviceKind = DeviceKind.OTHER, ago: Long = 2 * min, via: String? = null, viaName: String? = null,
        also: Map<String, String>? = null, sources: Map<String, String>? = null, desktop: Boolean? = null, level: Int = 60,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = now - ago, readingAtMs = now - ago,
        fromMac = via != null && sources == null, viaMacId = via, viaMacName = viaName, viaMacDesktop = desktop, alsoMacs = also, valueSources = sources,
    )

    private val phone = st("phone", "Pixel 8", DeviceKind.PHONE)
    private val watch = st("watch", "Pixel Watch", DeviceKind.WATCH)
    private val buds = st("02:00:5E:10:00:01", "Buds", DeviceKind.EARBUDS)
    private val mbpRow = st("mac:mbp", "MacBook Pro", DeviceKind.LAPTOP, via = "mbp", viaName = "MacBook Pro")
    private val keychron = st("02:00:5E:10:00:0A", "Keychron K6", via = "mbp", viaName = "MacBook Pro")
    private val trackpad = st("02:00:5E:10:00:0B", "Magic Trackpad", via = "mini", viaName = "Mac mini", desktop = true)
    private val doorbell = st("ha:sensor.doorbell", "Reolink Doorbell")

    private fun ids(g: SourceGroups.Group) = g.rows.map { it.id }
    private fun clock(ms: Long) = "18:10"

    @Test fun phoneOnlyIsOneGroupWithoutTheHero() {
        val g = SourceGroups.group(listOf(phone, watch, buds), now)
        assertEquals(1, g.size)
        val p = g.single()
        assertEquals(SourceGroups.Kind.PHONE, p.kind); assertEquals("This phone", p.title); assertEquals("Bluetooth · watch app", p.detail)
        assertEquals(listOf("watch", buds.deviceId), ids(p))
        assertEquals(SourceGlyph.SYNC, p.rows[0].glyph); assertEquals(SourceGlyph.BLUETOOTH, p.rows[1].glyph)
        assertEquals("phone", p.opensDeviceId)
        assertTrue(p.rows.none { it.nested || it.note != null })
    }

    @Test fun anEmptyPhoneGroupIsLeftOut() {
        assertTrue(SourceGroups.group(listOf(phone), now).isEmpty())
        assertTrue(SourceGroups.group(emptyList(), now).isEmpty())
    }

    @Test fun oneMacHasItsRowAndTheDevicesOnlyItSeesNested() {
        val g = SourceGroups.group(listOf(phone, buds, mbpRow, keychron), now, listOf(mbp))
        assertEquals(listOf(SourceGroups.Kind.PHONE, SourceGroups.Kind.MAC), g.map { it.kind })
        val m = g[1]
        assertEquals("MacBook Pro", m.title); assertEquals("via Bluetooth · 1 min ago", m.detail); assertEquals(SourceGlyph.LAPTOP, m.glyph)
        assertEquals(listOf("mac:mbp", keychron.deviceId), ids(m))
        assertEquals(SourceGroups.RowRole.MAC, m.rows[0].role); assertEquals(SourceGlyph.SYNC, m.rows[0].glyph); assertFalse(m.rows[0].nested)
        val k = m.rows[1]
        assertTrue(k.nested); assertEquals("via MacBook Pro", k.sourceLine); assertEquals(SourceGlyph.LAPTOP, k.glyph)
        assertEquals("mac:mbp", m.opensDeviceId)
    }

    @Test fun twoMacsAreTwoGroupsAndAMacWithoutABatteryHasAnEmptyRow() {
        val g = SourceGroups.group(listOf(phone, buds, mbpRow, keychron, trackpad), now, listOf(mbp, mini))
        assertEquals(listOf("phone", "mac:mbp", "mac:mini"), g.map { it.id })
        val m = g[2]
        assertEquals("Mac mini", m.title); assertEquals("via Bluetooth · 3 min ago", m.detail); assertEquals(SourceGlyph.DESKTOP, m.glyph)
        val head = m.rows[0]
        assertEquals(SourceGroups.RowRole.MAC_NO_BATTERY, head.role); assertNull(head.state)
        assertEquals("No battery · reports 1 device", head.emptyText)
        assertEquals("via Mac mini", m.rows[1].sourceLine); assertEquals(SourceGlyph.DESKTOP, m.rows[1].glyph)
        assertNull(m.opensDeviceId)
    }

    @Test fun aMacWithoutABatteryReportsItsDeviceCount() {
        val a = trackpad
        val b = st("02:00:5E:10:00:0D", "Mouse", via = "mini", viaName = "Mac mini", desktop = true)
        val g = SourceGroups.group(listOf(a, b), now, listOf(mini)).single { it.kind == SourceGroups.Kind.MAC }
        assertEquals("No battery · reports 2 devices", g.rows.first().emptyText)
        assertEquals(listOf(SourceGroups.RowRole.MAC_NO_BATTERY, SourceGroups.RowRole.NESTED, SourceGroups.RowRole.NESTED), g.rows.map { it.role })
    }

    @Test fun aMacNotSyncedYetHasAHeaderAndNoRows() {
        val g = SourceGroups.group(listOf(phone), now, listOf(SourceGroups.MacHead("mbp", "MacBook Pro")))
        assertEquals(1, g.size)
        assertEquals("via Bluetooth · not synced yet", g.single().detail); assertTrue(g.single().rows.isEmpty())
    }

    @Test fun theTransportLabelIsWhatTheMacHeadSays() {
        val g = SourceGroups.group(listOf(mbpRow), now, listOf(mbp.copy(transport = "Wi-Fi")))
        assertEquals("via Wi-Fi · 1 min ago", g.single().detail)
    }

    @Test fun aDeviceInBothMacsAndThePhoneIsListedOnceInTheFreshestSource() {
        // Seen by the phone (level source phone), the MacBook and the mini, freshest by the mini.
        val mouse = st("02:00:5E:10:00:0C", "MX Master", via = "mini", viaName = "Mac mini", also = mapOf("mbp" to "MacBook Pro"), sources = mapOf("level" to "mac:mini"), desktop = true)
        val g = SourceGroups.group(listOf(phone, mbpRow, mouse), now, listOf(mbp, mini))
        val all = g.flatMap { it.rows }.filter { it.id == mouse.deviceId }
        assertEquals(1, all.size)
        val group = g.single { r -> r.rows.any { it.id == mouse.deviceId } }
        assertEquals("mac:mini", group.id)
        assertEquals("also seen by your phone and MacBook Pro", all.single().note)
        // Freshest by the phone instead: it sits under This phone, noting both Macs.
        val phoneWins = mouse.copy(valueSources = null, viaMacId = null, viaMacName = null, fromMac = false, alsoMacs = mapOf("mbp" to "MacBook Pro", "mini" to "Mac mini"))
        val g2 = SourceGroups.group(listOf(phone, mbpRow, phoneWins), now, listOf(mbp, mini))
        val p = g2.single { it.kind == SourceGroups.Kind.PHONE }
        assertEquals("also seen by MacBook Pro and Mac mini", p.rows.single().note)
        assertTrue(g2.single { it.id == "mac:mini" }.rows.none { it.id == mouse.deviceId })
    }

    @Test fun aPhoneDeviceTheMacAlsoSeesNotesIt() {
        val seen = buds.copy(alsoMacs = mapOf("mbp" to "MacBook Pro"))
        val g = SourceGroups.group(listOf(phone, seen, mbpRow), now, listOf(mbp))
        assertEquals("also seen by MacBook Pro", g[0].rows.single().note)
    }

    @Test fun homeAssistantReachableAndUnreachable() {
        val ok = SourceGroups.group(listOf(phone, buds, doorbell), now, ha = SourceGroups.HaHead(true, now - 4 * min), clock = ::clock)
        val h = ok.last()
        assertEquals(SourceGroups.Kind.HOME_ASSISTANT, h.kind); assertEquals("Home Assistant", h.title)
        assertEquals("synced 4 min ago", h.detail); assertFalse(h.error); assertEquals(SourceGlyph.HOME, h.glyph)
        assertNull(h.rows.single().asOfMs); assertNull(h.opensDeviceId)

        val down = SourceGroups.group(listOf(phone, buds, doorbell), now, ha = SourceGroups.HaHead(false, now - 4 * min), clock = ::clock).last()
        assertEquals("unreachable since 18:10", down.detail); assertTrue(down.error)
        assertEquals(now - 2 * min, down.rows.single().asOfMs); assertTrue(down.rows.single().asOfText!!.startsWith("as of "))
        assertEquals(listOf("ha:sensor.doorbell"), ids(down))
    }

    @Test fun homeAssistantNotSetUpAndWithoutSensorsHasNoGroup() {
        assertTrue(SourceGroups.group(listOf(phone, buds), now).none { it.kind == SourceGroups.Kind.HOME_ASSISTANT })
        // Set up but nothing imported yet: the header is there.
        assertEquals("not synced yet", SourceGroups.group(listOf(phone), now, ha = SourceGroups.HaHead(true, null)).single().detail)
    }

    @Test fun aBluetoothDeviceHomeAssistantReadsFresherMovesToItsGroupWithANote() {
        val b = buds.copy(valueSources = mapOf("level" to "ha"))
        val g = SourceGroups.group(listOf(phone, b), now, ha = SourceGroups.HaHead(true, now - min))
        val h = g.single { it.kind == SourceGroups.Kind.HOME_ASSISTANT }
        assertEquals("also seen by your phone", h.rows.single().note)
        assertEquals(1, g.size)
    }

    @Test fun aMacThatIsNoLongerPairedStillGetsItsGroupFromItsRows() {
        val g = SourceGroups.group(listOf(mbpRow, keychron), now, macs = emptyList())
        assertEquals("mac:mbp", g.single().id)
        assertEquals(listOf("mac:mbp", keychron.deviceId), ids(g.single()))
    }

    @Test fun legacyRowsWithoutAMacIdBelongToTheFirstMac() {
        val old = st("02:00:5E:10:00:0E", "Old keyboard").copy(fromMac = true)
        val g = SourceGroups.group(listOf(phone, old), now, listOf(mbp, mini))
        assertEquals(listOf(old.deviceId), ids(g.single { it.id == "mac:mbp" }).filter { it == old.deviceId })
    }

    @Test fun aMacRowThatIsNotConnectedStaysUnderItsMacButSaysWhenItWasLastSeen() {
        val gone = st("02:00:5E:10:00:0C", "MX Master 3", via = "mbp", viaName = "MacBook Pro", ago = 26 * 60 * min).copy(connected = false, level = 40)
        val g = SourceGroups.group(listOf(phone, mbpRow, keychron, gone), now, listOf(mbp))
        val m = g.first { it.kind == SourceGroups.Kind.MAC }
        val live = m.rows.first { it.id == keychron.deviceId }
        assertEquals("via MacBook Pro", live.sourceLine); assertFalse(live.stale)
        val stale = m.rows.first { it.id == gone.deviceId }
        assertTrue(stale.nested); assertTrue(stale.stale)
        assertNull(stale.sourceLine) // no "via": it would read as connected
        assertEquals("MacBook Pro", stale.lastSeenOn); assertNull(live.lastSeenOn)
        // The status line says it once, with the one age.
        assertEquals("Not connected · last seen on MacBook Pro 26 h ago", DeviceStatusText.head(gone, now, stale.lastSeenOn))
        assertEquals("Not connected · 26 h ago", DeviceStatusText.head(gone, now))
    }

    @Test fun aHomeAssistantSensorThatIsNotConnectedIsStaleToo() {
        val unavailable = doorbell.copy(connected = false, timestampMs = now - 3 * 60 * min, readingAtMs = now - 3 * 60 * min)
        val g = SourceGroups.group(listOf(phone, unavailable), now, ha = SourceGroups.HaHead(true, now - 1 * min))
        val row = g.first { it.kind == SourceGroups.Kind.HOME_ASSISTANT }.rows.single()
        assertTrue(row.stale); assertNull(row.sourceLine); assertNull(row.lastSeenOn) // its own line already says "Unavailable in Home Assistant · 3 h ago"
        // Unreachable Home Assistant already says "as of": no second line.
        val down = SourceGroups.group(listOf(phone, unavailable), now, ha = SourceGroups.HaHead(false, now - 3 * 60 * min), clock = ::clock)
        assertNull(down.first { it.kind == SourceGroups.Kind.HOME_ASSISTANT }.rows.single().sourceLine)
    }
}
