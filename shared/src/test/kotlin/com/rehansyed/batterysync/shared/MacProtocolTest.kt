package com.rehansyed.batterysync.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Checks MacProtocol against docs/mac-companion-vectors.json (the same file the Swift tests use), bit for bit. */
class MacProtocolTest {
    private val v: JsonObject = Json.parseToJsonElement(File("../docs/mac-companion-vectors.json").readText()).jsonObject
    private fun hex(name: String): ByteArray = MacProtocol.unhex(v.getValue(name).jsonPrimitive.content)
    private fun str(name: String): String = v.getValue(name).jsonPrimitive.content

    @Test fun sasInputMatchesTheVector() {
        val input = MacProtocol.sasInput(hex("phonePub"), hex("macPub"), hex("phoneNonce"), hex("macNonce"))
        assertArrayEquals(hex("sasInput"), input)
    }

    @Test fun transcriptAndSasMatch() {
        val t = MacProtocol.transcript(hex("sasInput"))
        assertArrayEquals(hex("transcript"), t)
        assertEquals(str("sas"), MacProtocol.sas(t))
    }

    @Test fun keyMatches() {
        assertArrayEquals(hex("key"), MacProtocol.deriveKey(hex("sharedSecret"), hex("phoneNonce"), hex("macNonce")))
    }

    @Test fun confirmHmacsMatch() {
        assertArrayEquals(hex("confirmPhone"), MacProtocol.confirmPhone(hex("key"), hex("transcript")))
        assertArrayEquals(hex("confirmMac"), MacProtocol.confirmMac(hex("key"), hex("transcript")))
    }

    @Test fun authHmacMatches() {
        assertArrayEquals(hex("authHmac"), MacProtocol.authHmac(hex("key"), hex("challenge"), hex("phoneId")))
        val payload = MacProtocol.authPayload(hex("key"), hex("challenge"), hex("phoneId"))
        assertEquals(48, payload.size)
        assertArrayEquals(hex("phoneId"), payload.copyOfRange(0, 16))
    }

    @Test fun snapshotFrameMatchesTheVector() {
        val body = str("snapshotBodyUtf8").toByteArray()
        val frame = MacProtocol.encodeFrameRaw(hex("key"), v.getValue("snapshotSeq").jsonPrimitive.long, v.getValue("snapshotSentAtMs").jsonPrimitive.long, body)
        assertArrayEquals(hex("snapshotFrameUncompressedBody"), frame)
    }

    @Test fun vectorFrameDecodes() {
        val r = MacProtocol.decodeFrame(hex("key"), hex("snapshotFrameUncompressedBody"))
        assertTrue(r is MacProtocol.FrameResult.Ok)
        val f = (r as MacProtocol.FrameResult.Ok).frame
        assertEquals(7L, f.seq)
        assertEquals(1795950000000L, f.sentAtMs)
        assertEquals(str("snapshotBodyUtf8"), f.bodyJson())
        assertEquals("Test", f.snapshot()?.mac?.name)
    }

    @Test fun badHmacAndTamperingAreRejected() {
        val key = hex("key")
        val frame = hex("snapshotFrameUncompressedBody")
        val flippedBody = frame.copyOf().also { it[25] = (it[25].toInt() xor 1).toByte() }
        assertEquals(MacProtocol.FrameError.BAD_HMAC, (MacProtocol.decodeFrame(key, flippedBody) as MacProtocol.FrameResult.Rejected).reason)
        val flippedSeq = frame.copyOf().also { it[8] = (it[8].toInt() xor 1).toByte() }
        assertEquals(MacProtocol.FrameError.BAD_HMAC, (MacProtocol.decodeFrame(key, flippedSeq) as MacProtocol.FrameResult.Rejected).reason)
        val wrongKey = key.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertTrue(MacProtocol.decodeFrame(wrongKey, frame) is MacProtocol.FrameResult.Rejected)
        assertEquals(MacProtocol.FrameError.MALFORMED, (MacProtocol.decodeFrame(key, frame.copyOf(frame.size - 1)) as MacProtocol.FrameResult.Rejected).reason)
        assertEquals(MacProtocol.FrameError.MALFORMED, (MacProtocol.decodeFrame(key, frame.copyOf(10)) as MacProtocol.FrameResult.Rejected).reason)
        val wrongType = frame.copyOf().also { it[0] = 2 }
        assertEquals(MacProtocol.FrameError.MALFORMED, (MacProtocol.decodeFrame(key, wrongType) as MacProtocol.FrameResult.Rejected).reason)
    }

    @Test fun gzipFrameRoundTrips() {
        val key = hex("key")
        val text = """{"v":1,"mac":{"id":"u","name":"MacBook Pro","battery":{"level":81,"charging":false}},"devices":[{"addr":"02:00:5E:10:00:01","name":"Buds","kind":"EARBUDS","left":100,"case":85}]}"""
        val frame = MacProtocol.encodeFrame(key, 123456789012L, 1795950000123L, text)
        val f = (MacProtocol.decodeFrame(key, frame) as MacProtocol.FrameResult.Ok).frame
        assertEquals(123456789012L, f.seq)
        assertEquals(1795950000123L, f.sentAtMs)
        assertEquals(text, f.bodyJson())
        assertEquals(81, f.snapshot()?.mac?.battery?.level)
        assertEquals(85, f.snapshot()?.devices?.single()?.case)
    }

    @Test fun oversizedBodyIsRefused() {
        val key = hex("key")
        val big = "{\"v\":1,\"pad\":\"" + "a".repeat(MacProtocol.MAX_BODY_BYTES + 10) + "\"}"
        val f = (MacProtocol.decodeFrame(key, MacProtocol.encodeFrame(key, 1, 1, big)) as MacProtocol.FrameResult.Ok).frame
        assertNull(f.bodyJson())
        assertNull(f.snapshot())
    }

    @Test fun replayCheck() {
        assertTrue(MacProtocol.isFresh(8, 7))
        assertFalse(MacProtocol.isFresh(7, 7))
        assertFalse(MacProtocol.isFresh(6, 7))
        assertTrue(MacProtocol.isFresh(1, 0))
    }

    @Test fun pairingMessagesRoundTrip() {
        val hello = MacProtocol.PairingMessage.PhoneHello(hex("phonePub"), hex("phoneNonce"), hex("phoneId"))
        val b = MacProtocol.encodePairing(hello)
        assertEquals(98, b.size); assertEquals(1, b[0].toInt())
        val d = MacProtocol.decodePairing(b) as MacProtocol.PairingMessage.PhoneHello
        assertArrayEquals(hex("phonePub"), d.phonePub); assertArrayEquals(hex("phoneNonce"), d.phoneNonce); assertArrayEquals(hex("phoneId"), d.phoneId)

        val macHello = MacProtocol.encodePairing(MacProtocol.PairingMessage.MacHello(hex("macPub"), hex("macNonce")))
        assertEquals(82, macHello.size); assertEquals(2, macHello[0].toInt())
        val m = MacProtocol.decodePairing(macHello) as MacProtocol.PairingMessage.MacHello
        assertArrayEquals(hex("macPub"), m.macPub); assertArrayEquals(hex("macNonce"), m.macNonce)

        val c3 = MacProtocol.encodePairing(MacProtocol.PairingMessage.ConfirmPhone(hex("confirmPhone")))
        assertEquals(33, c3.size); assertEquals(3, c3[0].toInt())
        assertArrayEquals(hex("confirmPhone"), (MacProtocol.decodePairing(c3) as MacProtocol.PairingMessage.ConfirmPhone).hmac)
        val c4 = MacProtocol.encodePairing(MacProtocol.PairingMessage.ConfirmMac(hex("confirmMac")))
        assertEquals(4, c4[0].toInt())
        assertArrayEquals(hex("confirmMac"), (MacProtocol.decodePairing(c4) as MacProtocol.PairingMessage.ConfirmMac).hmac)
    }

    @Test fun badPairingMessagesAreNull() {
        assertNull(MacProtocol.decodePairing(ByteArray(0)))
        assertNull(MacProtocol.decodePairing(byteArrayOf(9, 1, 2)))
        assertNull(MacProtocol.decodePairing(byteArrayOf(1, 2, 3)))
        assertNull(MacProtocol.decodePairing(ByteArray(34).also { it[0] = 3 }))
    }

    @Test fun keyPairPointRoundTrip() {
        repeat(20) {
            val pair = MacProtocol.generateKeyPair()
            assertEquals(65, pair.publicPoint.size); assertEquals(4, pair.publicPoint[0].toInt())
            val key = MacProtocol.decodePoint(pair.publicPoint)
            assertArrayEquals(pair.publicPoint, MacProtocol.encodePoint(key))
        }
    }

    @Test fun pointNotOnCurveIsRejected() {
        val pair = MacProtocol.generateKeyPair()
        val bad = pair.publicPoint.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        assertTrue(runCatching { MacProtocol.decodePoint(bad) }.isFailure)
        assertTrue(runCatching { MacProtocol.decodePoint(hex("phonePub")) }.isFailure) // the fake vector keys are not curve points
        assertTrue(runCatching { MacProtocol.decodePoint(pair.publicPoint.copyOf(64)) }.isFailure)
    }

    @Test fun ecdhAgreesBothWays() {
        val a = MacProtocol.generateKeyPair()
        val b = MacProtocol.generateKeyPair()
        val ab = MacProtocol.ecdh(a.privateKey, b.publicPoint)
        val ba = MacProtocol.ecdh(b.privateKey, a.publicPoint)
        assertEquals(32, ab.size)
        assertArrayEquals(ab, ba)
    }

    @Test fun fullPairingBetweenTwoSimulatedSides() {
        val phone = MacProtocol.PhonePairing(hex("phoneId"))
        val hello = MacProtocol.decodePairing(phone.helloBytes()) as MacProtocol.PairingMessage.PhoneHello
        // The Mac side, written from the note.
        val macPair = MacProtocol.generateKeyPair()
        val macNonce = MacProtocol.randomBytes(16)
        val shared = MacProtocol.ecdh(macPair.privateKey, hello.phonePub)
        val transcript = MacProtocol.transcript(MacProtocol.sasInput(hello.phonePub, macPair.publicPoint, hello.phoneNonce, macNonce))
        val key = MacProtocol.deriveKey(shared, hello.phoneNonce, macNonce)

        assertTrue(phone.onMacHello(MacProtocol.PairingMessage.MacHello(macPair.publicPoint, macNonce)))
        assertEquals(MacProtocol.sas(transcript), phone.sas)
        assertEquals(6, phone.sas!!.length)
        assertArrayEquals(key, phone.key)
        val confirm = MacProtocol.decodePairing(phone.confirmBytes()!!) as MacProtocol.PairingMessage.ConfirmPhone
        assertArrayEquals(MacProtocol.confirmPhone(key, transcript), confirm.hmac)
        assertTrue(phone.verifyMacConfirm(MacProtocol.PairingMessage.ConfirmMac(MacProtocol.confirmMac(key, transcript))))
        assertFalse(phone.verifyMacConfirm(MacProtocol.PairingMessage.ConfirmMac(ByteArray(32))))
    }

    @Test fun pairingRejectsABadMacPoint() {
        val phone = MacProtocol.PhonePairing(hex("phoneId"))
        assertFalse(phone.onMacHello(MacProtocol.PairingMessage.MacHello(hex("macPub"), hex("macNonce"))))
        assertNull(phone.sas); assertNull(phone.confirmBytes())
    }

    @Test fun hkdfRfc5869CaseOne() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = MacProtocol.unhex("000102030405060708090a0b0c")
        val info = MacProtocol.unhex("f0f1f2f3f4f5f6f7f8f9")
        val okm = MacProtocol.hkdfSha256(ikm, salt, info, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", MacProtocol.hex(okm))
    }

    @Test fun snapshotJsonParsesTheNoteExample() {
        val text = """{"v":1,"mac":{"id":"u-1","name":"MacBook Pro","model":"Mac15,6",
          "battery":{"level":81,"charging":false,"external":true,"minutesToFull":null,"minutesToEmpty":null,
          "designMah":6249,"fullMah":5872,"healthPct":94.0,"cycles":212,"tempC":31.2,"voltageMv":12850,"currentMa":-640,"condition":"Normal","future":1}},
          "devices":[{"addr":"02:00:5E:10:00:01","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":85,
          "left":100,"right":null,"case":85,"leftCharging":false,"rightCharging":null,"caseCharging":false,
          "readingAtMs":1795950000000,"src":"profiler","extra":true}],"newField":{}}"""
        val s = MacProtocol.parseSnapshot(text)!!
        assertEquals("u-1", s.mac?.id)
        assertEquals(81, s.mac?.battery?.level)
        assertEquals(94.0f, s.mac?.battery?.healthPct)
        assertEquals(212, s.mac?.battery?.cycles)
        val d = s.devices.single()
        assertEquals(100, d.left); assertNull(d.right); assertEquals(85, d.case)
        assertEquals(false, d.caseCharging); assertEquals(1795950000000L, d.readingAtMs)
        assertNull(MacProtocol.parseSnapshot("not json"))
        assertEquals(MacSnapshot(), MacProtocol.parseSnapshot("{}"))
    }
}
