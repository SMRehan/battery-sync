package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which leftover address-less Mac rows fold into the addressed row the same Mac sends now. */
class MacFoldTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    // Documentation-style addresses.
    private val kbAddr = "00:00:5E:00:53:0A"
    private val kbAddr2 = "00:00:5E:00:53:0B"
    private val old = "macdev:keychron k6|OTHER"

    private fun row(
        id: String, name: String = "Keychron K6", kind: DeviceKind = DeviceKind.OTHER, via: String? = "m2", connected: Boolean = true,
        vid: Int? = null, pid: Int? = null, also: Map<String, String>? = null, sources: Map<String, String>? = null, fromMac: Boolean = via != null && sources == null,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = 80, chargeState = ChargeState.UNKNOWN, connected = connected, timestampMs = now - 2 * min,
        readingAtMs = now - 2 * min, fromMac = fromMac, viaMacId = via, viaMacName = via?.let { "Mac $it" }, vendorId = vid, productId = pid, alsoMacs = also, valueSources = sources,
    )

    private val stale = row(old, connected = false)

    @Test fun anAddressedRowFromTheSameMacTakesTheOldRow() {
        val plan = MacFold.plan(listOf(stale, row(kbAddr, kind = DeviceKind.KEYBOARD, vid = 0x05AC, pid = 0x024F)))
        assertEquals(listOf(MacFold.Fold(old, kbAddr)), plan)
    }

    @Test fun vendorAndProductIdMustAgreeWhereBothRowsHaveThem() {
        val a = row(old, connected = false, vid = 1, pid = 2)
        assertTrue(MacFold.plan(listOf(a, row(kbAddr, vid = 1, pid = 3))).isEmpty())
        assertTrue(MacFold.plan(listOf(a, row(kbAddr, vid = 9, pid = 2))).isEmpty())
        assertEquals(1, MacFold.plan(listOf(a, row(kbAddr, vid = 1, pid = 2))).size)
        // One side without IDs does not block it.
        assertEquals(1, MacFold.plan(listOf(a, row(kbAddr))).size)
        assertEquals(1, MacFold.plan(listOf(stale, row(kbAddr, vid = 1, pid = 2))).size)
    }

    @Test fun twoAddressedRowsThatCouldMatchFoldNothing() {
        val rows = listOf(stale, row(kbAddr), row(kbAddr2))
        assertTrue(MacFold.plan(rows).isEmpty())
        // With vendor and product ID telling them apart, only one could match.
        val told = listOf(row(old, connected = false, vid = 1, pid = 2), row(kbAddr, vid = 1, pid = 2), row(kbAddr2, vid = 1, pid = 5))
        assertEquals(listOf(MacFold.Fold(old, kbAddr)), MacFold.plan(told))
    }

    @Test fun onlyARowTheSameMacSeesCounts() {
        assertTrue(MacFold.plan(listOf(stale, row(kbAddr, via = "m1"))).isEmpty()) // another Mac's
        // Seen by the same Mac as a second source, or merged into a row the phone keeps itself.
        assertEquals(1, MacFold.plan(listOf(stale, row(kbAddr, via = "m1", also = mapOf("m2" to "Mac m2")))).size)
        assertEquals(1, MacFold.plan(listOf(stale, row(kbAddr, via = null, sources = mapOf("level" to MacMerge.macSource("m2"))))).size)
        assertTrue(MacFold.plan(listOf(stale, row(kbAddr, via = null))).isEmpty()) // the phone's own, no Mac in it
    }

    @Test fun nameAndKindMustMatch() {
        assertTrue(MacFold.plan(listOf(stale, row(kbAddr, name = "Keychron K6 Pro"))).isEmpty())
        assertEquals(1, MacFold.plan(listOf(stale, row(kbAddr, name = "  KEYCHRON k6 "))).size)
        val mouse = row("macdev:magic|MOUSE", name = "Magic", kind = DeviceKind.MOUSE, connected = false)
        assertTrue(MacFold.plan(listOf(mouse, row(kbAddr, name = "Magic", kind = DeviceKind.KEYBOARD))).isEmpty())
        assertEquals(1, MacFold.plan(listOf(mouse, row(kbAddr, name = "Magic", kind = DeviceKind.OTHER))).size)
    }

    @Test fun nothingFoldsWhenThereIsNothingLeftOver() {
        assertTrue(MacFold.plan(listOf(row(kbAddr), row(kbAddr2, name = "Other"))).isEmpty())
        // A macdev row with no addressed twin stays: the Mac may still send it that way.
        assertTrue(MacFold.plan(listOf(stale)).isEmpty())
        // The Mac itself and a watch are never targets.
        assertTrue(MacFold.plan(listOf(stale, row("mac:m2", kind = DeviceKind.LAPTOP), row("watch", kind = DeviceKind.WATCH, via = null))).isEmpty())
    }

    @Test fun aLinkOnTheOldRowMovesToTheRowItFoldedInto() {
        val links = DeviceLinks.link(emptyMap(), old, "z")             // old is a member of z
        assertEquals(mapOf(kbAddr to "z"), DeviceLinks.replaceRow(links, old, kbAddr))
        val asLead = DeviceLinks.link(emptyMap(), "z", old)            // old is the lead of {old, z}
        val moved = DeviceLinks.replaceRow(asLead, old, kbAddr)
        assertEquals(listOf("z", kbAddr), DeviceLinks.membersOf(kbAddr, moved).sorted().let { if (it == listOf(kbAddr, "z")) listOf("z", kbAddr) else it })
        assertTrue(DeviceLinks.isLinked(kbAddr, moved)); assertTrue(!DeviceLinks.isLinked(old, moved))
        assertTrue(DeviceLinks.replaceRow(emptyMap(), old, kbAddr).isEmpty())
        // The new row already in the same group: nothing doubles.
        val both = DeviceLinks.link(DeviceLinks.link(emptyMap(), old, "z"), kbAddr, "z")
        val after = DeviceLinks.replaceRow(both, old, kbAddr)
        assertEquals(mapOf(kbAddr to "z"), after)
    }
}
