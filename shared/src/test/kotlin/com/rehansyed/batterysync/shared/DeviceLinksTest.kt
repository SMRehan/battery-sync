package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Linked devices: the stored map, the collapsed view (freshest wins), the order widgets and the notification give it, and the suggestion. */
class DeviceLinksTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val h = 60 * min

    // Documentation-style Bluetooth addresses (IEEE 802 documentation range).
    private val mxM1 = "00:00:5E:00:53:AB"
    private val mxM2 = "00:00:5E:00:53:AC"
    private val kbAddr = "00:00:5E:00:53:0A"
    private val kbNoAddr = "macdev:keychron k6|OTHER"

    private fun row(
        id: String, name: String = id, level: Int = 60, ago: Long = 2 * min, connected: Boolean = true, kind: DeviceKind = DeviceKind.OTHER,
        vid: Int? = null, pid: Int? = null, via: String? = null, viaName: String? = null, icon: String? = null,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, connected = connected,
        timestampMs = now - ago, readingAtMs = now - ago, vendorId = vid, productId = pid,
        fromMac = via != null, viaMacId = via, viaMacName = viaName, icon = icon,
    )

    // ---- the stored map -------------------------------------------------------------------------------------------------

    @Test fun linkingJoinsTheTargetsGroupAndKeepsItsLead() {
        val l = DeviceLinks.link(emptyMap(), mxM2, mxM1)
        assertEquals(mapOf(mxM2 to mxM1), l)
        assertEquals(mxM1, DeviceLinks.leadOf(mxM2, l)); assertEquals(mxM1, DeviceLinks.leadOf(mxM1, l))
        assertEquals(listOf(mxM1, mxM2), DeviceLinks.membersOf(mxM2, l))
        assertTrue(DeviceLinks.isLinked(mxM1, l)); assertTrue(DeviceLinks.isLinked(mxM2, l)); assertFalse(DeviceLinks.isLinked("x", l))
    }

    @Test fun aThirdRowJoinsTheGroupNotAChain() {
        val l = DeviceLinks.link(DeviceLinks.link(emptyMap(), mxM2, mxM1), "00:00:5E:00:53:AD", mxM2)
        assertEquals(mxM1, DeviceLinks.leadOf("00:00:5E:00:53:AD", l))
        assertEquals(setOf(mxM2, "00:00:5E:00:53:AD"), l.keys)
        assertTrue(l.values.all { it == mxM1 })
    }

    @Test fun linkingTwoGroupsMergesThemAndLinkingTwiceChangesNothing() {
        val a = DeviceLinks.link(emptyMap(), "b", "a")
        val c = DeviceLinks.link(emptyMap(), "d", "c")
        val merged = DeviceLinks.link(a + c, "c", "a")
        assertEquals(listOf("a", "b", "c", "d"), DeviceLinks.membersOf("d", merged))
        assertEquals(merged, DeviceLinks.link(merged, "d", "b"))
        assertEquals(merged, DeviceLinks.link(merged, "a", "a"))
    }

    @Test fun unlinkingAMemberLeavesTheLeadAlone() {
        val l = DeviceLinks.unlink(DeviceLinks.link(emptyMap(), mxM2, mxM1), mxM2)
        assertTrue(l.isEmpty())
        assertEquals(listOf(mxM2), DeviceLinks.membersOf(mxM2, l))
    }

    @Test fun unlinkingTheLeadHandsTheGroupToTheNextRow() {
        val three = DeviceLinks.link(DeviceLinks.link(emptyMap(), "b", "a"), "c", "a")
        val l = DeviceLinks.unlink(three, "a")
        assertEquals(mapOf("c" to "b"), l)
        assertEquals(listOf("b", "c"), DeviceLinks.membersOf("c", l))
        assertEquals(listOf("a"), DeviceLinks.membersOf("a", l))
        // Two rows, lead leaves: nothing is left linked.
        assertTrue(DeviceLinks.unlink(DeviceLinks.link(emptyMap(), "b", "a"), "a").isEmpty())
        // Unlinking a row that is not linked changes nothing.
        assertEquals(three, DeviceLinks.unlink(three, "z"))
    }

    @Test fun theLinkFollowsARowWhoseIdUpdates() {
        val l = DeviceLinks.link(DeviceLinks.link(emptyMap(), "b", "a"), "c", "a")
        val member = DeviceLinks.rename(l, "b", "b2")
        assertEquals(mapOf("b2" to "a", "c" to "a"), member)
        val lead = DeviceLinks.rename(l, "a", "a2")
        assertEquals(mapOf("b" to "a2", "c" to "a2"), lead)
        assertEquals(l, DeviceLinks.rename(l, "zzz", "yyy"))
        // Renaming a member to its lead's id would link a row to itself: dropped.
        assertTrue(DeviceLinks.rename(mapOf("b" to "a"), "b", "a").isEmpty())
    }

    // ---- the merged view -------------------------------------------------------------------------------------------------

    @Test fun linkedRowsAreOneDeviceAndTheFreshestReadingWins() {
        val oldM1 = row(mxM1, "MX Master 3", level = 40, ago = 26 * h, connected = false, via = "m1", viaName = "Mac one")
        val liveM2 = row(mxM2, "MX Master 3", level = 71, ago = 1 * min, via = "m2", viaName = "Mac two")
        val out = DeviceLinks.apply(listOf(oldM1, liveM2), DeviceLinks.link(emptyMap(), mxM2, mxM1))
        assertEquals(1, out.size)
        val d = out.single()
        assertEquals(mxM1, d.deviceId) // the lead's id, so the device's page and settings stay where they were
        assertEquals(71, d.level); assertTrue(d.connected)
        assertEquals("m2", d.viaMacId) // the row shows under the source that has the live reading
        assertEquals(now - 1 * min, DisplayRules.readingMs(d))
    }

    @Test fun aConnectedRowBeatsANewerRowThatIsNotConnected() {
        val live = row(mxM1, level = 50, ago = 10 * min)
        val gone = row(mxM2, level = 80, ago = 1 * min, connected = false)
        assertEquals(50, DeviceLinks.apply(listOf(live, gone), mapOf(mxM2 to mxM1)).single().level)
        // With neither connected the newest reading is the one shown.
        val a = row(mxM1, level = 30, ago = 3 * h, connected = false)
        val b = row(mxM2, level = 35, ago = 1 * h, connected = false)
        assertEquals(35, DeviceLinks.apply(listOf(a, b), mapOf(mxM2 to mxM1)).single().level)
    }

    @Test fun theLeadKeepsItsNameAndKindAndAnOtherKindTakesTheRowsKind() {
        val lead = row(mxM1, "MX Master 3", kind = DeviceKind.OTHER)
        val other = row(mxM2, "Master", kind = DeviceKind.MOUSE, ago = 1 * min)
        val d = DeviceLinks.apply(listOf(lead, other), mapOf(mxM2 to mxM1)).single()
        assertEquals("MX Master 3", d.name); assertEquals(DeviceKind.MOUSE, d.kind)
    }

    @Test fun aGroupWithoutItsLeadShowsAsTheLowestIdAndAGroupOfOneIsTheRowItself() {
        val b = row("b", level = 10); val c = row("c", level = 20, ago = 1 * min)
        val shown = DeviceLinks.apply(listOf(b, c), mapOf("b" to "a", "c" to "a"))
        assertEquals(listOf("b"), shown.map { it.deviceId }); assertEquals(20, shown.single().level)
        val one = DeviceLinks.apply(listOf(b), mapOf("b" to "a"))
        assertEquals(listOf(b), one)
    }

    @Test fun unlinkedRowsAndOrderPassThrough() {
        val rows = listOf(row("x"), row("y"), row("z"))
        assertEquals(rows, DeviceLinks.apply(rows, emptyMap()))
        val out = DeviceLinks.apply(rows, mapOf("z" to "x"))
        assertEquals(listOf("x", "y"), out.map { it.deviceId })
    }

    @Test fun theIconsOfAGroupAndOfSingleRowsAreApplied() {
        val a = row("a"); val b = row("b", ago = 1 * min); val c = row("c")
        val out = DeviceLinks.apply(listOf(a, b, c), mapOf("b" to "a"), mapOf("a" to "doorbell", "c" to "camera"))
        assertEquals("doorbell", out.first { it.deviceId == "a" }.icon)
        assertEquals("camera", out.first { it.deviceId == "c" }.icon)
        // An icon picked on a member survives linking it to another row that has none.
        val m = DeviceLinks.apply(listOf(a, b), mapOf("b" to "a"), mapOf("b" to "lock")).single()
        assertEquals("lock", m.icon)
    }

    // ---- everywhere else sees one device ---------------------------------------------------------------------------------

    @Test fun widgetsShowOneCellAndNotificationOrderHasOneRow() {
        val phone = BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 80, chargeState = ChargeState.DISCHARGING, timestampMs = now)
        // Both rows read live (one Mac and then the other saw the mouse): unlinked, the mouse takes two slots.
        val oldM1 = row(mxM1, "MX Master 3", level = 69, ago = 3 * min)
        val liveM2 = row(mxM2, "MX Master 3", level = 71, ago = 1 * min)
        val raw = listOf(phone, oldM1, liveM2)
        val plainCells = WidgetSlots.plan(raw, now, DisplayRules.DEFAULT_LOW_LEVEL, WidgetSizeClass.TALL, WidgetSettings(), WidgetSlots.MAX_ROW_SLOTS).cells
        assertEquals(3, plainCells.size) // phone and the mouse twice
        val linked = DeviceLinks.apply(raw, mapOf(mxM2 to mxM1))
        val cells = WidgetSlots.plan(linked, now, DisplayRules.DEFAULT_LOW_LEVEL, WidgetSizeClass.TALL, WidgetSettings(), WidgetSlots.MAX_ROW_SLOTS).cells
        val ids = cells.filterIsInstance<WidgetCell.Single>().map { it.row.deviceId }
        assertEquals(1, ids.count { it == mxM1 })
        assertEquals(2, cells.size)
        // The merged row carries the freshest reading, 71 %.
        assertEquals(71, cells.filterIsInstance<WidgetCell.Single>().first { it.row.deviceId == mxM1 }.row.level)
        // Priority: the candidate list has one entry for the mouse and it is not stale.
        val c = linked.filter { it.deviceId == mxM1 }.map { DevicePriority.candidateOf(it, now) }
        assertEquals(1, c.size); assertFalse(c.single().stale); assertEquals(DevicePriority.Rank.CONNECTED, c.single().rank)
    }

    @Test fun theWatchPayloadAndTheMacSnapshotCarryOneRow() {
        val oldM1 = row(mxM1, "MX Master 3", level = 12, ago = 26 * h, connected = false)
        val liveM2 = row(mxM2, "MX Master 3", level = 71, ago = 1 * min)
        val linked = DeviceLinks.apply(listOf(oldM1, liveM2), mapOf(mxM2 to mxM1), mapOf(mxM1 to "doorbell"))
        assertEquals(1, Protocol.decodeDevices(Protocol.encodeDevices(linked)).size)
        val doc = PhoneSnapshot.build(linked, now)
        assertEquals(listOf(mxM1), doc.devices.map { it.id }); assertEquals("doorbell", doc.devices.single().icon)
    }

    // ---- the suggestion --------------------------------------------------------------------------------------------------

    @Test fun twoRowsWithTheSameNameAndVendorAndProductIdAreSuggested() {
        val a = row(mxM1, "MX Master 3", vid = 0x4C4C, pid = 0x0001)
        val b = row(mxM2, "MX Master 3", vid = 0x4C4C, pid = 0x0001)
        val s = DeviceLinks.suggestions(listOf(a, b)).single()
        assertEquals(setOf(mxM1, mxM2), setOf(s.a, s.b)); assertEquals("MX Master 3", s.name)
        assertEquals(DeviceLinks.pairKey(mxM2, mxM1), s.pairKey)
    }

    @Test fun differentVendorOrProductIdsAreNeverSuggestedEvenWithTheSameName() {
        val a = row(mxM1, "Mouse", vid = 1, pid = 2); val b = row(mxM2, "Mouse", vid = 1, pid = 3)
        assertTrue(DeviceLinks.suggestions(listOf(a, b)).isEmpty())
        val noAddr = row(kbNoAddr, "Mouse", vid = 9, pid = 9)
        assertTrue(DeviceLinks.suggestions(listOf(a, noAddr)).isEmpty())
    }

    @Test fun aRowWithNoAddressAndTheSameNameIsSuggested() {
        val k1 = row(kbAddr, "Keychron K6", kind = DeviceKind.KEYBOARD)
        val k2 = row(kbNoAddr, "Keychron K6")
        assertEquals(1, DeviceLinks.suggestions(listOf(k1, k2)).size)
    }

    @Test fun twoAddressedRowsWithoutIdsAreNotSuggestedAndNeitherAreThePhoneTheWatchTheMacOrHomeAssistant() {
        assertTrue(DeviceLinks.suggestions(listOf(row(mxM1, "Buds"), row(mxM2, "Buds"))).isEmpty())
        val special = listOf(
            row("phone", "X", kind = DeviceKind.PHONE), row("watch", "X", kind = DeviceKind.WATCH), row("mac:m1", "X", kind = DeviceKind.LAPTOP),
            row("ha:sensor.x", "X"), row("macdev:x|OTHER", "X"),
        )
        assertTrue(DeviceLinks.suggestions(special).isEmpty())
    }

    @Test fun linkedAndDismissedPairsAreNotSuggestedAgain() {
        val k1 = row(kbAddr, "Keychron K6"); val k2 = row(kbNoAddr, "Keychron K6")
        assertTrue(DeviceLinks.suggestions(listOf(k1, k2), mapOf(kbNoAddr to kbAddr)).isEmpty())
        val key = DeviceLinks.suggestions(listOf(k1, k2)).single().pairKey
        assertTrue(DeviceLinks.suggestions(listOf(k1, k2), dismissed = setOf(key)).isEmpty())
        // Name match ignores case and surrounding space.
        assertEquals(1, DeviceLinks.suggestions(listOf(k1, row(kbNoAddr, "  keychron k6 "))).size)
        assertNull(DeviceLinks.suggestions(listOf(k1)).firstOrNull())
    }
}
