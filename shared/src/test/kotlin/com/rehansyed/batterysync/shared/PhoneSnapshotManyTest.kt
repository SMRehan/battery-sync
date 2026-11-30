package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One document per recipient Mac, with the Mac that supplied each row taken from the stored state ([BatteryState.viaMacId]). */
class PhoneSnapshotManyTest {
    private val now = 1_800_000_000_000L
    private fun st(id: String, name: String, kind: DeviceKind = DeviceKind.OTHER, via: String? = null, viaName: String? = null, also: Map<String, String>? = null, fromMac: Boolean = via != null) =
        BatteryState(deviceId = id, name = name, kind = kind, level = 50, chargeState = ChargeState.UNKNOWN, timestampMs = now - 1_000, fromMac = fromMac, viaMacId = via, viaMacName = viaName, alsoMacs = also)

    private val phone = st("phone", "Pixel 8", DeviceKind.PHONE)
    private val buds = st("02:00:5E:10:00:01", "Buds", DeviceKind.EARBUDS)
    private val mbp = st("mac:mbp", "MacBook Pro", DeviceKind.LAPTOP, via = "mbp", viaName = "MacBook Pro")
    private val mini = st("mac:mini", "Mac mini", DeviceKind.LAPTOP, via = "mini", viaName = "Mac mini")
    private val keyboard = st("02:00:5E:10:00:0A", "Keyboard", via = "mbp", viaName = "MacBook Pro")
    private val trackpad = st("02:00:5E:10:00:0B", "Trackpad", via = "mini", viaName = "Mac mini")
    private val both = st("02:00:5E:10:00:0C", "Mouse", via = "mbp", viaName = "MacBook Pro", also = mapOf("mini" to "Mac mini"))
    private val all = listOf(phone, buds, mbp, mini, keyboard, trackpad, both)
    private fun macOf(s: BatteryState) = s.viaMacId?.let { PhoneSnapshot.MacRef(it, s.viaMacName ?: "Mac") }

    private fun idsFor(recipient: String?) = PhoneSnapshot.build(all, now, recipientMacId = recipient, macOf = ::macOf).devices.map { it.id }.toSet()

    @Test fun oneBuildPerRecipientLeavesOutItsOwnRows() {
        assertEquals(setOf(buds.deviceId, mini.deviceId, trackpad.deviceId), idsFor("mbp"))
        assertEquals(setOf(buds.deviceId, mbp.deviceId, keyboard.deviceId), idsFor("mini"))
    }

    @Test fun aDeviceTheRecipientAlsoSeesIsNotRelayedToIt() {
        // The mouse is supplied by the MacBook and also seen by the mini: the mini has it already.
        assertTrue(both.deviceId !in idsFor("mini"))
        assertTrue(both.deviceId !in idsFor("mbp"))
        // A third Mac that does not see it gets it, attributed to the MacBook.
        val third = PhoneSnapshot.build(all, now, recipientMacId = "studio", macOf = ::macOf).devices.first { it.id == both.deviceId }
        assertEquals("mac", third.src); assertEquals("mbp", third.macId); assertEquals("MacBook Pro", third.via)
    }

    @Test fun attributionComesFromTheRowNotFromGuessing() {
        val doc = PhoneSnapshot.build(all, now, recipientMacId = "mbp", macOf = ::macOf)
        val t = doc.devices.first { it.id == trackpad.deviceId }
        assertEquals("mini", t.macId); assertEquals("Mac mini", t.via)
        // The other Mac's own row is relayed with its id and name.
        val m = doc.devices.first { it.id == "mac:mini" }
        assertEquals("mini", m.macId); assertEquals("Mac mini", m.via); assertEquals("LAPTOP", m.kind)
    }

    @Test fun anUnknownRecipientGetsNoMacData() {
        assertEquals(setOf(buds.deviceId), idsFor(null))
    }
}
