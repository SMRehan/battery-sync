package com.rehansyed.batterysync.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The phone-to-Mac snapshot (section 4c) against docs/mac-companion-vectors.json; the Swift tests read the same vector. */
class PhoneSnapshotTest {
    private val v: JsonObject = Json.parseToJsonElement(File("../docs/mac-companion-vectors.json").readText()).jsonObject
    private fun hex(name: String): ByteArray = MacProtocol.unhex(v.getValue(name).jsonPrimitive.content)
    private val key get() = hex("key")
    private val now = 1_795_950_000_000L

    private val phone = BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 64, chargeState = ChargeState.CHARGING,
        currentMa = 1520, temperatureC = 31.5f, healthPct = 96.5f, timestampMs = now, fullAtMs = now + 42 * 60_000)
    private val buds = BatteryState(deviceId = "02:00:5E:10:00:01", name = "Pixel Buds Pro 2", kind = DeviceKind.EARBUDS, level = 60,
        chargeState = ChargeState.UNKNOWN, timestampMs = now - 10_000, leftLevel = 60, rightLevel = 70, caseLevel = 90)
    private val watch = BatteryState(deviceId = "watch", name = "Pixel Watch 3", kind = DeviceKind.WATCH, level = 45,
        chargeState = ChargeState.DISCHARGING, timestampMs = now - 100_000)
    private val mac = BatteryState(deviceId = "mac:u", name = "MacBook Pro", kind = DeviceKind.LAPTOP, level = 80, chargeState = ChargeState.DISCHARGING,
        timestampMs = now, fromMac = true)
    private val macOnly = BatteryState(deviceId = "02:00:5E:10:00:02", name = "Mouse", kind = DeviceKind.OTHER, level = 30, chargeState = ChargeState.UNKNOWN,
        timestampMs = now, fromMac = true)

    @Test fun buildsTheVectorDocumentAndLeavesOutTheMacsOwn() {
        val doc = PhoneSnapshot.build(listOf(watch, mac, buds, phone, macOnly), now)
        assertEquals(v.getValue("phoneSnapshotBodyUtf8").jsonPrimitive.content, PhoneSnapshot.json.encodeToString(PhoneSnapshotDoc.serializer(), doc))
    }

    @Test fun frameMatchesTheVector() {
        val body = v.getValue("phoneSnapshotBodyUtf8").jsonPrimitive.content.toByteArray()
        val frame = PhoneSnapshot.encodeFrameRaw(key, v.getValue("phoneSnapshotSeq").jsonPrimitive.long, v.getValue("phoneSnapshotSentAtMs").jsonPrimitive.long, body)
        assertArrayEquals(hex("phoneSnapshotFrameUncompressedBody"), frame)
        val f = PhoneSnapshot.decodeFrame(key, frame)!!
        assertEquals(1_795_950_000_123L, f.seq)
        assertEquals(2, PhoneSnapshot.parse(f.bodyJson()!!)!!.devices.size)
    }

    @Test fun neitherDirectionAcceptsTheOthersFrame() {
        val phoneFrame = hex("phoneSnapshotFrameUncompressedBody")
        assertTrue(MacProtocol.decodeFrame(key, phoneFrame) is MacProtocol.FrameResult.Rejected)
        assertNull(PhoneSnapshot.decodeFrame(key, hex("snapshotFrameUncompressedBody")))
        // Same type byte forced: the label still differs.
        val macFrame = hex("snapshotFrameUncompressedBody").also { it[0] = PhoneSnapshot.FRAME_TYPE }
        assertNull(PhoneSnapshot.decodeFrame(key, macFrame))
        assertNull(PhoneSnapshot.decodeFrame(ByteArray(32), phoneFrame))
    }

    @Test fun aFullListIsFittedTo512BytesKeepingThePhoneAndTheNewest() {
        val many = (0 until 40).map { i ->
            buds.copy(deviceId = "02:00:5E:10:01:%02X".format(i), name = "Device number $i with a long name", timestampMs = now - i * 60_000L)
        }
        val (frame, doc) = PhoneSnapshot.frame(key, 1, now, PhoneSnapshot.build(many + phone, now))
        assertTrue(frame.size <= 512)
        assertNotNull(doc.phone)
        assertTrue(doc.devices.isNotEmpty() && doc.devices.size < 40)
        assertEquals("Device number 0 with a long name", doc.devices.first().name)
        val back = PhoneSnapshot.parse(PhoneSnapshot.decodeFrame(key, frame)!!.bodyJson()!!)!!
        assertEquals(doc, back)
    }

    @Test fun sources() {
        assertEquals("watch", PhoneSnapshot.sourceOf(watch))
        assertEquals("watch", PhoneSnapshot.sourceOf(buds.copy(deviceId = "watchbt:02:00:5E:10:00:03")))
        assertEquals("ha", PhoneSnapshot.sourceOf(buds.copy(deviceId = "ha:sensor.x_battery", kind = DeviceKind.OTHER)))
        assertEquals("phone", PhoneSnapshot.sourceOf(buds))
    }

    @Test fun sendRules() {
        val a = PhoneSnapshot.fingerprint(PhoneSnapshot.build(listOf(phone, buds), now))
        val b = PhoneSnapshot.fingerprint(PhoneSnapshot.build(listOf(phone.copy(level = 65), buds), now))
        // Only the reading time moved: the same fingerprint.
        assertEquals(a, PhoneSnapshot.fingerprint(PhoneSnapshot.build(listOf(phone.copy(timestampMs = now + 5_000), buds), now)))
        assertTrue(PhoneSnapshot.shouldSend(0, null, a, now))
        assertFalse(PhoneSnapshot.shouldSend(now - 30_000, a, b, now))          // inside the minute
        assertTrue(PhoneSnapshot.shouldSend(now - 61_000, a, b, now))           // changed
        assertFalse(PhoneSnapshot.shouldSend(now - 61_000, a, a, now))          // unchanged
        assertTrue(PhoneSnapshot.shouldSend(now - PhoneSnapshot.REPEAT_MS, a, a, now))
        assertEquals(11, PhoneSnapshot.nextSeq(10, 5)); assertEquals(1_000, PhoneSnapshot.nextSeq(10, 1_000))
    }
}
