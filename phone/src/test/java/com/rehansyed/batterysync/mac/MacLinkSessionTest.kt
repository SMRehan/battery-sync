package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.shared.MacProtocol
import com.rehansyed.batterysync.shared.MacSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A scripted Mac: reads pop from queues, writes can react (push notifications, throw). Records every operation in order. */
internal class FakeTransport : MacTransport {
    val ops = mutableListOf<String>()
    val channel = Channel<MacIncoming>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<MacIncoming> get() = channel
    override var peerName: String? = "Studio Mac"
    override var peerAddress: String? = "AA:BB:CC:DD:EE:FF"
    var connectError: MacLinkException? = null
    var closed = false
    var hangOnRead = false
    val reads = HashMap<String, ArrayDeque<() -> ByteArray>>()
    val writes = mutableListOf<Pair<String, ByteArray>>()
    var onWrite: (String, ByteArray) -> Unit = { _, _ -> }

    fun queueRead(uuid: String, v: ByteArray) { reads.getOrPut(uuid) { ArrayDeque() }.addLast { v } }
    fun queueReadError(uuid: String, f: MacLinkFailure) { reads.getOrPut(uuid) { ArrayDeque() }.addLast { throw MacLinkException(f) } }

    override suspend fun connect(preferredAddress: String?) {
        ops += "connect($preferredAddress)"
        connectError?.let { throw it }
    }
    override suspend fun requestMtu(mtu: Int): Int { ops += "mtu($mtu)"; return mtu }
    override suspend fun read(uuid: String): ByteArray {
        ops += "read(${uuid.takeLast(1)})"
        if (hangOnRead) CompletableDeferred<Unit>().await()
        val q = reads[uuid]
        val next = q?.removeFirstOrNull() ?: throw MacLinkException(MacLinkFailure.GATT_ERROR, "no scripted read")
        return next()
    }
    override suspend fun write(uuid: String, value: ByteArray) {
        ops += "write(${uuid.takeLast(1)})"
        writes += uuid to value
        onWrite(uuid, value)
    }
    override suspend fun subscribe(uuid: String) { ops += "subscribe(${uuid.takeLast(1)})" }
    override fun close() { closed = true; channel.close() }
}

internal class FakeStore(var key: ByteArray? = null, var last: Long = 0) : MacLinkStore {
    val phone = ByteArray(16) { (it + 1).toByte() }
    var savedName: String? = null
    var identity: Pair<String?, String?>? = null
    override fun key() = key
    override fun phoneId() = phone
    override fun lastSeq() = last
    override fun acceptSeq(seq: Long): Boolean = if (MacProtocol.isFresh(seq, last)) { last = seq; true } else false
    override fun savePairing(key: ByteArray, macName: String, macId: String?) { this.key = key; savedName = macName; last = 0 }
    override fun updateIdentity(macId: String?, macName: String?) { identity = macId to macName }
    var mac: String? = "mac-1"
    var cursor = 0L
    override fun macId() = mac
    override fun historyCursor() = cursor
    override fun setHistoryCursor(ms: Long) { cursor = maxOf(cursor, ms) }
}

class MacLinkSessionTest {
    private val key = ByteArray(32) { (it * 3).toByte() }
    private val challenge = ByteArray(16) { (0x50 + it).toByte() }
    private val recorded = mutableListOf<Pair<MacSnapshot, Long>>()
    private val sink = MacSnapshotSink { s, at -> recorded += s to at }

    private fun frame(seq: Long, k: ByteArray = key, at: Long = 1_795_950_000_000L + seq, name: String = "Studio") =
        MacProtocol.encodeFrame(k, seq, at, """{"v":1,"mac":{"id":"mac-1","name":"$name"}}""")

    private fun transport(vararg frames: ByteArray) = FakeTransport().also { t ->
        t.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
        frames.forEach { t.queueRead(MacProtocol.SNAPSHOT_UUID, it) }
    }

    private fun session(t: FakeTransport, store: FakeStore, timing: MacLinkTiming = MacLinkTiming()) = MacLinkSession(t, store, sink, timing)

    // ---- sync ----

    @Test fun `happy path runs connect, mtu, challenge, auth, snapshot read in order and records`() = runBlocking {
        val t = transport(frame(10))
        val store = FakeStore(key)
        val r = session(t, store).sync("AA:BB")
        assertEquals(
            listOf("connect(AA:BB)", "mtu(247)", "read(3)", "write(4)", "read(5)"),
            t.ops,
        )
        // AUTH is phoneId | HMAC over the challenge it read.
        val auth = t.writes.single().second
        assertArrayEquals(MacProtocol.authPayload(key, challenge, store.phone), auth)
        assertTrue(r.ok); assertEquals(1, r.recorded); assertEquals(10L, r.lastSeq)
        assertEquals(1, recorded.size)
        assertEquals(1_795_950_000_010L, recorded[0].second)
        assertEquals("mac-1" to "Studio", store.identity)
        assertTrue(t.closed)
    }

    @Test fun `not paired never touches the transport`() = runBlocking {
        val t = transport(frame(10))
        val r = session(t, FakeStore(null)).sync(null)
        assertEquals(MacLinkFailure.NOT_PAIRED, r.failure)
        assertTrue(t.ops.isEmpty())
    }

    @Test fun `a frame signed with another key is rejected and not recorded or counted as the last seq`() = runBlocking {
        val t = transport(frame(10, k = ByteArray(32) { 9 }))
        val store = FakeStore(key, last = 5)
        val r = session(t, store).sync(null)
        assertEquals(MacLinkFailure.BAD_SIGNATURE, r.failure)
        assertTrue(r.failure!!.terminal)
        assertTrue(recorded.isEmpty()); assertEquals(5L, store.last)
        assertTrue(t.closed)
    }

    @Test fun `a tampered body fails the signature check`() = runBlocking {
        val f = frame(10)
        f[25] = (f[25].toInt() xor 1).toByte()
        val r = session(transport(f), FakeStore(key)).sync(null)
        assertEquals(MacLinkFailure.BAD_SIGNATURE, r.failure)
        assertTrue(recorded.isEmpty())
    }

    @Test fun `a replayed or older seq is rejected in a one-shot sync`() = runBlocking {
        for (seq in listOf(100L, 99L)) {
            val store = FakeStore(key, last = 100)
            val r = session(transport(frame(seq)), store).sync(null)
            assertEquals(MacLinkFailure.STALE_SEQ, r.failure)
            assertEquals(0, r.recorded)
            assertEquals(100L, store.last)
        }
        assertTrue(recorded.isEmpty())
    }

    @Test fun `a frame cut at the 512 byte read limit says so`() = runBlocking {
        val big = MacProtocol.encodeFrameRaw(key, 10, 1L, ByteArray(700) { 'a'.code.toByte() }).copyOf(512)
        assertEquals(MacLinkFailure.FRAME_TOO_LARGE, session(transport(big), FakeStore(key)).sync(null).failure)
        val short = frame(10).copyOf(30)
        assertEquals(MacLinkFailure.BAD_FRAME, session(transport(short), FakeStore(key)).sync(null).failure)
    }

    @Test fun `a signed body that is not snapshot JSON is a bad frame`() = runBlocking {
        val f = MacProtocol.encodeFrameRaw(key, 10, 1L, "not json".toByteArray())
        val store = FakeStore(key)
        assertEquals(MacLinkFailure.BAD_FRAME, session(transport(f), store).sync(null).failure)
        assertEquals(0L, store.last)
    }

    @Test fun `a challenge of the wrong length is a bad message and no auth is written`() = runBlocking {
        val t = FakeTransport().also { it.queueRead(MacProtocol.CHALLENGE_UUID, ByteArray(8)) }
        val r = session(t, FakeStore(key)).sync(null)
        assertEquals(MacLinkFailure.BAD_MESSAGE, r.failure)
        assertTrue(t.writes.isEmpty())
    }

    @Test fun `the Mac refusing the snapshot read means it forgot this phone`() = runBlocking {
        val t = FakeTransport().also {
            it.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
            it.queueReadError(MacProtocol.SNAPSHOT_UUID, MacLinkFailure.AUTH_REJECTED)
        }
        val r = session(t, FakeStore(key)).sync(null)
        assertEquals(MacLinkFailure.AUTH_REJECTED, r.failure)
        assertTrue(r.failure!!.terminal)
    }

    @Test fun `a connect failure is reported and the transport is closed`() = runBlocking {
        val t = transport(frame(10)).also { it.connectError = MacLinkException(MacLinkFailure.NOT_FOUND) }
        val r = session(t, FakeStore(key)).sync(null)
        assertEquals(MacLinkFailure.NOT_FOUND, r.failure)
        assertEquals(listOf("connect(null)"), t.ops)
        assertTrue(t.closed)
    }

    @Test fun `a timeout inside the transport is reported`() = runBlocking {
        val t = FakeTransport().also {
            it.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
            it.queueReadError(MacProtocol.SNAPSHOT_UUID, MacLinkFailure.TIMEOUT)
        }
        assertEquals(MacLinkFailure.TIMEOUT, session(t, FakeStore(key)).sync(null).failure)
    }

    @Test fun `the callers time budget cancels a hung read and still closes the link`() = runBlocking {
        val t = transport(frame(10)).also { it.hangOnRead = true }
        val r = withTimeoutOrNull(100) { session(t, FakeStore(key)).sync(null) }
        assertNull(r)
        assertTrue(t.closed)
        assertTrue(recorded.isEmpty())
    }

    @Test fun `disconnect while reading the snapshot ends with DISCONNECTED and records nothing`() = runBlocking {
        val t = FakeTransport().also {
            it.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
            it.queueReadError(MacProtocol.SNAPSHOT_UUID, MacLinkFailure.DISCONNECTED)
        }
        val r = session(t, FakeStore(key)).sync(null)
        assertEquals(MacLinkFailure.DISCONNECTED, r.failure)
        assertEquals(0, r.recorded)
        assertTrue(t.closed)
    }

    // ---- held link and notify ----

    private fun notify(seq: Long) = MacIncoming(MacProtocol.SNAPSHOT_UUID, byteArrayOf(0x02) + ByteArray(8) { i -> (seq ushr (56 - 8 * i)).toByte() })

    @Test fun `a notify with a newer seq triggers a re-read, an old or repeated one does not`() = runBlocking {
        val t = transport(frame(10), frame(11))
        val store = FakeStore(key)
        t.channel.trySend(notify(10))                                    // the one just read: ignored
        t.channel.trySend(MacIncoming(MacProtocol.PAIR_UUID, byteArrayOf(1))) // other characteristic: ignored
        t.channel.trySend(MacIncoming(MacProtocol.SNAPSHOT_UUID, byteArrayOf(0x02, 1))) // malformed: ignored
        t.channel.trySend(notify(11))                                    // new: re-read
        t.channel.trySend(notify(11))                                    // repeat: ignored
        t.channel.close()                                                // the Mac goes away
        val r = session(t, store).sync(null, hold = true)
        assertEquals(2, r.recorded)
        assertEquals(11L, store.last)
        assertEquals(MacLinkFailure.DISCONNECTED, r.failure)
        assertEquals(2, t.ops.count { it == "read(5)" })
        assertTrue("subscribed after the first snapshot", t.ops.indexOf("subscribe(5)") > t.ops.indexOf("read(5)"))
    }

    @Test fun `on a held link a stale first read waits for the next notify instead of failing`() = runBlocking {
        val t = transport(frame(100), frame(101))
        val store = FakeStore(key, last = 100)
        t.channel.trySend(notify(101))
        t.channel.close()
        val r = session(t, store).sync(null, hold = true)
        assertEquals(1, r.recorded)
        assertEquals(101L, store.last)
    }

    @Test fun `a bad signature on a notify re-read ends the link`() = runBlocking {
        val t = transport(frame(10), frame(11, k = ByteArray(32) { 1 }))
        t.channel.trySend(notify(11))
        val r = session(t, FakeStore(key)).sync(null, hold = true)
        assertEquals(1, r.recorded)
        assertEquals(MacLinkFailure.BAD_SIGNATURE, r.failure)
    }

    // ---- reconnect ----

    @Test fun `after a drop the held link reconnects with a growing pause and resets it after good data`() = runBlocking {
        val pauses = mutableListOf<Long>()
        val results = mutableListOf<MacSyncResult>()
        var n = 0
        val store = FakeStore(key)
        val r = holdMacLink(
            newSession = {
                n++
                val t = when (n) {
                    1 -> transport(frame(10)).also { it.channel.close() }                 // records, then drops
                    2, 3 -> FakeTransport().also { it.connectError = MacLinkException(MacLinkFailure.NOT_FOUND) }
                    4 -> transport(frame(11)).also { it.channel.close() }                 // back: records, drops
                    else -> FakeTransport().also { it.connectError = MacLinkException(MacLinkFailure.CONNECT_FAILED) }
                }
                if (n == 6) store.key = null // the pairing was forgotten meanwhile: terminal
                MacLinkSession(t, store, sink)
            },
            preferredAddress = { null },
            onResult = { results += it },
            pause = { pauses += it },
        )
        assertEquals(MacLinkFailure.NOT_PAIRED, r.failure)
        assertEquals(6, n)
        assertEquals(listOf(2_000L, 2_000L, 5_000L, 2_000L, 2_000L), pauses)
        assertEquals(listOf(1, 0, 0, 1, 0, 0), results.map { it.recorded })
        assertEquals(2, recorded.size)
    }

    @Test fun `a terminal failure stops the reconnect loop without a pause`() = runBlocking {
        val pauses = mutableListOf<Long>()
        val t = FakeTransport().also {
            it.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
            it.queueReadError(MacProtocol.SNAPSHOT_UUID, MacLinkFailure.AUTH_REJECTED)
        }
        val r = holdMacLink({ MacLinkSession(t, FakeStore(key), sink) }, { null }, pause = { pauses += it })
        assertEquals(MacLinkFailure.AUTH_REJECTED, r.failure)
        assertTrue(pauses.isEmpty())
    }

    @Test fun `cancelling the held link stops the loop and closes the transport`() = runBlocking {
        val t = transport(frame(10))
        val job = launch(Dispatchers.Default) {
            holdMacLink({ MacLinkSession(t, FakeStore(key), sink) }, { null })
        }
        // The held session waits for notifications; give it time to read the first snapshot, then cancel.
        val deadline = System.currentTimeMillis() + 2_000
        while (recorded.isEmpty() && System.currentTimeMillis() < deadline) delay(10)
        job.cancel()
        job.join()
        assertEquals(1, recorded.size)
        assertTrue(t.closed)
    }

    // ---- scan picker ----

    @Test fun `scan picker prefers the stored address, else the strongest after the grace period`() {
        val a = MacScanPicker.Candidate("AA:AA", -70)
        val b = MacScanPicker.Candidate("BB:BB", -50)
        assertNull(MacScanPicker.pick(emptyList(), null, 5_000))
        assertNull("keeps looking during the grace period", MacScanPicker.pick(listOf(a, b), null, 200))
        assertEquals("BB:BB", MacScanPicker.pick(listOf(a, b), null, 1_600)!!.address)
        assertEquals("AA:AA", MacScanPicker.pick(listOf(a, b), "aa:aa", 0)!!.address)
        assertEquals("BB:BB", MacScanPicker.pick(listOf(b), "AA:AA", 1_600)!!.address)
        assertNull(MacScanPicker.pick(listOf(b), "AA:AA", 100))
    }
}
