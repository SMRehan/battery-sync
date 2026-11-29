package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.shared.MacProtocol
import com.rehansyed.batterysync.shared.MacSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pairing exchange against a scripted Mac that does the real P-256 / HKDF / HMAC maths. */
class MacPairingSessionTest {
    private val recorded = mutableListOf<MacSnapshot>()
    private val sink = MacSnapshotSink { s, _ -> recorded += s }
    private val fast = MacLinkTiming(helloReplyMs = 80, userDecisionMs = 500, macConfirmMs = 80)

    /** A Mac peripheral: answers the hello with its own, verifies the phone's confirmation, then confirms. */
    private class FakeMac(val t: FakeTransport) {
        val pair = MacProtocol.generateKeyPair()
        val macNonce = MacProtocol.randomBytes(16)
        var sas: String? = null
        var key: ByteArray? = null
        var transcript: ByteArray? = null
        var answerHello = true
        var confirmMode = Confirm.OK
        enum class Confirm { OK, NEVER, WRONG_HMAC, DROP }

        init {
            t.onWrite = { uuid, value ->
                if (uuid == MacProtocol.PAIR_UUID) when (val m = MacProtocol.decodePairing(value)) {
                    is MacProtocol.PairingMessage.PhoneHello -> if (answerHello) {
                        val shared = MacProtocol.ecdh(pair.privateKey, m.phonePub)
                        transcript = MacProtocol.transcript(MacProtocol.sasInput(m.phonePub, pair.publicPoint, m.phoneNonce, macNonce))
                        sas = MacProtocol.sas(transcript!!)
                        key = MacProtocol.deriveKey(shared, m.phoneNonce, macNonce)
                        t.channel.trySend(MacIncoming(MacProtocol.PAIR_UUID, MacProtocol.encodePairing(MacProtocol.PairingMessage.MacHello(pair.publicPoint, macNonce))))
                    }
                    is MacProtocol.PairingMessage.ConfirmPhone -> {
                        val ok = MacProtocol.constantTimeEquals(MacProtocol.confirmPhone(key!!, transcript!!), m.hmac)
                        if (ok) when (confirmMode) {
                            Confirm.OK -> t.channel.trySend(MacIncoming(MacProtocol.PAIR_UUID, MacProtocol.encodePairing(MacProtocol.PairingMessage.ConfirmMac(MacProtocol.confirmMac(key!!, transcript!!)))))
                            Confirm.WRONG_HMAC -> t.channel.trySend(MacIncoming(MacProtocol.PAIR_UUID, MacProtocol.encodePairing(MacProtocol.PairingMessage.ConfirmMac(ByteArray(32)))))
                            Confirm.DROP -> t.channel.close()
                            Confirm.NEVER -> Unit
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun frame(key: ByteArray, seq: Long) = MacProtocol.encodeFrame(key, seq, 1_795_950_000_000L, """{"v":1,"mac":{"id":"mac-1","name":"Studio"}}""")

    @Test fun `happy path shows the same code as the Mac, saves the key after the Mac confirmed and syncs on the same link`() = runBlocking {
        val t = FakeTransport()
        val mac = FakeMac(t)
        val store = FakeStore()
        val states = mutableListOf<MacPairState>()
        // The first sync after pairing reads the challenge and the snapshot signed with the key the Mac derived.
        t.queueRead(MacProtocol.CHALLENGE_UUID, ByteArray(16) { it.toByte() })
        t.reads.getOrPut(MacProtocol.SNAPSHOT_UUID) { ArrayDeque() }.addLast { frame(mac.key!!, 5) }
        var asked: String? = null
        val end = MacLinkSession(t, store, sink, fast).pair({ states += it }) { sas -> asked = sas; true }

        assertEquals(MacPairState.Paired("Studio Mac"), end)
        assertEquals(mac.sas, asked)
        assertEquals(6, asked!!.length)
        assertEquals(listOf(MacPairState.Scanning, MacPairState.Comparing(mac.sas!!, "Studio Mac"), MacPairState.WaitingForMac, end), states)
        assertArrayEquals(mac.key, store.key)
        assertEquals("Studio Mac", store.savedName)
        // MTU is requested before anything is written (the Mac's indication is 82 bytes), the indication channel is on before the hello.
        assertEquals(listOf("connect(null)", "mtu(247)", "subscribe(2)", "write(2)", "write(2)", "read(3)", "write(4)", "read(5)"), t.ops)
        assertEquals(1, recorded.size)
        assertEquals("Studio", store.identity!!.second)
        assertTrue(t.closed)
    }

    @Test fun `the user saying the codes differ cancels without confirming or saving`() = runBlocking {
        val t = FakeTransport(); FakeMac(t)
        val store = FakeStore()
        val end = MacLinkSession(t, store, sink, fast).pair({}) { false }
        assertEquals(MacPairState.Failed(MacLinkFailure.CODE_MISMATCH), end)
        assertNull(store.key)
        assertEquals("only the hello was written", 1, t.writes.size)
        assertTrue(t.closed)
    }

    @Test fun `no hello from the Mac times out`() = runBlocking {
        val t = FakeTransport(); FakeMac(t).answerHello = false
        val end = MacLinkSession(t, FakeStore(), sink, fast).pair({}) { true }
        assertEquals(MacPairState.Failed(MacLinkFailure.TIMEOUT), end)
    }

    @Test fun `a user who never answers times out`() = runBlocking {
        val t = FakeTransport(); FakeMac(t)
        val store = FakeStore()
        val end = MacLinkSession(t, store, sink, fast).pair({}) { kotlinx.coroutines.CompletableDeferred<Boolean>().await() }
        assertEquals(MacPairState.Failed(MacLinkFailure.TIMEOUT), end)
        assertNull(store.key)
    }

    @Test fun `the Mac never confirming, or dropping the link, is NO_CONFIRMATION and nothing is saved`() = runBlocking {
        for (mode in listOf(FakeMac.Confirm.NEVER, FakeMac.Confirm.DROP)) {
            val t = FakeTransport(); FakeMac(t).confirmMode = mode
            val store = FakeStore()
            val end = MacLinkSession(t, store, sink, fast).pair({}) { true }
            assertEquals(mode.name, MacPairState.Failed(MacLinkFailure.NO_CONFIRMATION), end)
            assertNull(store.key)
        }
    }

    @Test fun `a confirmation with the wrong HMAC is rejected and nothing is saved`() = runBlocking {
        val t = FakeTransport(); FakeMac(t).confirmMode = FakeMac.Confirm.WRONG_HMAC
        val store = FakeStore()
        val end = MacLinkSession(t, store, sink, fast).pair({}) { true }
        assertEquals(MacPairState.Failed(MacLinkFailure.VERIFY_FAILED), end)
        assertNull(store.key)
    }

    @Test fun `a failing first sync still leaves the Mac paired`() = runBlocking {
        val t = FakeTransport(); val mac = FakeMac(t)
        val store = FakeStore()
        // No challenge scripted: the read fails, pairing stands.
        val end = MacLinkSession(t, store, sink, fast).pair({}) { true }
        assertTrue(end is MacPairState.Paired)
        assertNotNull(store.key)
        assertArrayEquals(mac.key, store.key)
        assertTrue(recorded.isEmpty())
    }

    @Test fun `a connect failure ends the pairing with that reason`() = runBlocking {
        val t = FakeTransport().also { it.connectError = MacLinkException(MacLinkFailure.NOT_FOUND) }
        assertEquals(MacPairState.Failed(MacLinkFailure.NOT_FOUND), MacLinkSession(t, FakeStore(), sink, fast).pair({}) { true })
    }

    @Test fun `a hello that is not a valid point is a bad message`() = runBlocking {
        val t = FakeTransport()
        t.onWrite = { _, _ -> t.channel.trySend(MacIncoming(MacProtocol.PAIR_UUID, byteArrayOf(0x02) + ByteArray(65) { 4 } + ByteArray(16))) }
        val end = MacLinkSession(t, FakeStore(), sink, fast).pair({}) { true }
        assertEquals(MacPairState.Failed(MacLinkFailure.BAD_MESSAGE), end)
    }
}
