package com.rehansyed.batterysync.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Multi-part phone snapshots (docs/mac-companion.md section 4c): every device reaches the Mac, in frames of at most 512 bytes. */
class PhoneSnapshotPartsTest {
    private val v: JsonObject = Json.parseToJsonElement(File("../docs/mac-companion-vectors.json").readText()).jsonObject
    private fun hex(name: String): ByteArray = MacProtocol.unhex(v.getValue(name).jsonPrimitive.content)
    private val key get() = hex("key")
    private val now = 1_795_950_000_000L

    private val phone = BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 64, chargeState = ChargeState.DISCHARGING, timestampMs = now)

    private fun devices(n: Int) = (0 until n).map { i ->
        BatteryState(deviceId = "02:00:5E:10:01:%02X".format(i), name = "Bluetooth device number $i", kind = DeviceKind.OTHER, level = 90 - i,
            chargeState = ChargeState.UNKNOWN, timestampMs = now - i * 30_000L, leftLevel = if (i % 3 == 0) 50 else null)
    }

    private fun doc(n: Int) = PhoneSnapshot.build(devices(n) + phone, now)

    /** What a Mac does: part 0 as a normal frame, continuations as parts; the union of devices. */
    private fun reassemble(frames: List<ByteArray>): PhoneSnapshotDoc {
        val head = PhoneSnapshot.parse(PhoneSnapshot.decodeFrame(key, frames[0])!!.bodyJson()!!)!!
        val rest = frames.drop(1).map { PhoneSnapshot.parse(PhoneSnapshot.decodePart(key, it)!!.bodyJson()!!)!! }
        return head.copy(parts = null, devices = head.devices + rest.flatMap { it.devices })
    }

    @Test fun aSnapshotThatFitsIsOneFrameExactlyAsBefore() {
        val d = doc(3)
        val f = PhoneSnapshot.frames(key, 5, now, d)
        assertEquals(1, f.frames.size)
        assertArrayEquals(PhoneSnapshot.frame(key, 5, now, d).first, f.frames[0])
        assertNull(PhoneSnapshot.parse(PhoneSnapshot.decodeFrame(key, f.frames[0])!!.bodyJson()!!)!!.parts)
    }

    @Test fun twentyFiveDevicesAllArriveInFramesOfAtMost512Bytes() {
        val d = doc(25)
        val f = PhoneSnapshot.frames(key, 7, now, d)
        assertTrue(f.frames.size in 2..PhoneSnapshot.MAX_PARTS)
        assertTrue(f.frames.all { it.size <= 512 })
        val head = PhoneSnapshot.parse(PhoneSnapshot.decodeFrame(key, f.frames[0])!!.bodyJson()!!)!!
        assertEquals(f.frames.size, head.parts)
        assertNotNull(head.phone)
        // Part 0 carries the freshest devices.
        assertEquals("Bluetooth device number 0", head.devices.first().name)
        val all = reassemble(f.frames)
        assertEquals(25, all.devices.size)
        assertEquals(d.devices.map { it.id }.toSet(), all.devices.map { it.id }.toSet())
        assertEquals(d.devices.sortedByDescending { it.readingAtMs }, all.devices)
        assertEquals(f.delivered.devices, all.devices)
        // Every part shares the snapshot id.
        f.frames.drop(1).forEach { assertEquals(7L, PhoneSnapshot.decodePart(key, it)!!.seq) }
    }

    @Test fun partOneAloneIsAnOrdinarySnapshotForAnOldMac() {
        val f = PhoneSnapshot.frames(key, 7, now, doc(25))
        val old = PhoneSnapshot.decodeFrame(key, f.frames[0])!!     // an old Mac's parser: type 0x04, label phone-snap-v1
        assertEquals(7L, old.seq)
        val d = PhoneSnapshot.parse(old.bodyJson()!!)!!
        assertNotNull(d.phone); assertTrue(d.devices.size >= 5)
        // And it rejects the continuations: other type byte and label.
        f.frames.drop(1).forEach { assertNull(PhoneSnapshot.decodeFrame(key, it)) }
    }

    @Test fun partsNeverCrossIntoTheOtherFrameKinds() {
        val f = PhoneSnapshot.frames(key, 7, now, doc(25)).frames
        assertNull(PhoneSnapshot.decodePart(key, f[0]))
        assertTrue(MacProtocol.decodeFrame(key, f[1]) is MacProtocol.FrameResult.Rejected)
        // Forced type byte: the label still differs.
        val forced = f[1].copyOf().also { it[0] = PhoneSnapshot.FRAME_TYPE }
        assertNull(PhoneSnapshot.decodeFrame(key, forced))
    }

    @Test fun aTamperedPartOrADifferentKeyIsRejected() {
        val f = PhoneSnapshot.frames(key, 7, now, doc(25)).frames
        for (pos in listOf(1, 12, 21, 22, 30, f[1].size - 1)) {
            val bad = f[1].copyOf().also { it[pos] = (it[pos] + 1).toByte() }
            assertNull("byte $pos", PhoneSnapshot.decodePart(key, bad))
        }
        assertNull(PhoneSnapshot.decodePart(ByteArray(32), f[1]))
        assertNull(PhoneSnapshot.decodePart(key, f[1].copyOf(f[1].size - 1)))
    }

    @Test fun beyondTheMaximumPartsTheOldestReadingsAreDropped() {
        val d = doc(400)
        val f = PhoneSnapshot.frames(key, 1, now, d)
        assertEquals(PhoneSnapshot.MAX_PARTS, f.frames.size)
        assertTrue(f.frames.all { it.size <= 512 })
        val all = reassemble(f.frames)
        assertTrue(all.devices.size in 30..399)
        assertEquals(d.devices.take(all.devices.size), all.devices)       // newest first, a prefix of the full list
        assertNotNull(all.phone)
    }

    @Test fun vectorsMatchBothFrames() {
        val seq = v.getValue("phonePartsSeq").jsonPrimitive.long
        val sent = v.getValue("phonePartsSentAtMs").jsonPrimitive.long
        val b0 = v.getValue("phonePartsBody0Utf8").jsonPrimitive.content
        val b1 = v.getValue("phonePartsBody1Utf8").jsonPrimitive.content
        assertArrayEquals(hex("phonePartsFrame0UncompressedBody"), PhoneSnapshot.encodeFrameRaw(key, seq, sent, b0.toByteArray()))
        assertArrayEquals(hex("phonePartsFrame1UncompressedBody"), PhoneSnapshot.encodePartRaw(key, seq, sent, 1, 2, b1.toByteArray()))
        val p = PhoneSnapshot.decodePart(key, hex("phonePartsFrame1UncompressedBody"))!!
        assertEquals(seq, p.seq); assertEquals(1, p.index); assertEquals(2, p.count)
        // The encoder writes the vector JSON (parts, vid and pid included).
        val head = PhoneSnapshot.parse(b0)!!
        assertEquals(b0, PhoneSnapshot.json.encodeToString(PhoneSnapshotDoc.serializer(), head))
        val tail = PhoneSnapshot.parse(b1)!!
        assertEquals(b1, PhoneSnapshot.json.encodeToString(PhoneSnapshotDoc.serializer(), tail))
        assertEquals(1452, tail.devices[0].vid); assertEquals(591, tail.devices[0].pid)
    }

    @Test fun vendorAndProductIdsAreRelayedWhereThePhoneKnowsThem() {
        val k6 = BatteryState(deviceId = MacMerge.noAddressKey("Keychron K6", DeviceKind.OTHER), name = "Keychron K6", kind = DeviceKind.OTHER, level = 42,
            chargeState = ChargeState.UNKNOWN, timestampMs = now, fromMac = true, viaMacId = "mini", viaMacName = "Mac mini", vendorId = 1452, productId = 591)
        val out = PhoneSnapshot.build(listOf(phone, k6), now, recipientMacId = "mbp") { PhoneSnapshot.MacRef("mini", "Mac mini") }.devices.single()
        assertEquals("macdev:keychron k6|OTHER", out.id); assertEquals(1452, out.vid); assertEquals(591, out.pid)
    }

    @Test fun theMacDeviceIdsFlowIntoTheMacOnlyRow() {
        val d = MacDevice(name = "Keychron K6", kind = "OTHER", level = 42, vid = 1452, pid = 591)
        val row = MacMerge.macOnly(d, now)!!
        assertEquals("macdev:keychron k6|KEYBOARD", row.deviceId)
        assertEquals(1452, row.vendorId); assertEquals(591, row.productId)
    }
}
