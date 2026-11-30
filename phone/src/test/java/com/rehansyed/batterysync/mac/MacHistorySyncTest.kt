package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.shared.MacHistory
import com.rehansyed.batterysync.shared.MacHistoryRecord
import com.rehansyed.batterysync.shared.MacProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's HISTORY client (docs/mac-companion.md section 4b) against a scripted Mac that pages its log like the Swift app. */
class MacHistorySyncTest {
    private val key = ByteArray(32) { (it * 3).toByte() }
    private val challenge = ByteArray(16) { (0x50 + it).toByte() }
    private val t0 = 1_795_950_000_000L
    private val log = (1..7).map { MacHistoryRecord(t = t0 + it, k = MacHistory.KIND_MAC, level = 90 - it, charging = false, external = false) }
    private val stored = mutableListOf<Pair<String?, List<MacHistoryRecord>>>()
    private val historySink = MacHistorySink { id, recs -> stored += id to recs }
    private val acks = mutableListOf<Long>()

    /** A Mac with [log] that answers each request with at most [perPage] records; [badKey] signs pages with another key. */
    private fun mac(perPage: Int = 3, badKey: Boolean = false, failRequests: Boolean = false) = FakeTransport().also { t ->
        t.queueRead(MacProtocol.CHALLENGE_UUID, challenge)
        t.queueRead(MacProtocol.SNAPSHOT_UUID, MacProtocol.encodeFrame(key, 10, t0, """{"v":1,"mac":{"id":"mac-1","name":"Studio"}}"""))
        t.onWrite = { uuid, v ->
            if (uuid.equals(MacProtocol.HISTORY_UUID, ignoreCase = true)) {
                if (failRequests) throw MacLinkException(MacLinkFailure.GATT_ERROR, "old Mac build")
                when (v[0]) {
                    MacHistory.TYPE_REQUEST -> {
                        val after = v.copyOfRange(1, 9).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
                        val page = log.filter { it.t > after }.take(perPage)
                        val through = page.lastOrNull()?.t ?: after
                        val body = MacProtocol.gzip(MacProtocol.json.encodeToString(page).toByteArray())
                        t.queueRead(MacProtocol.HISTORY_UUID, MacHistory.encodePageRaw(if (badKey) ByteArray(32) { 7 } else key, after, through, log.any { it.t > through }, page.size, body))
                    }
                    MacHistory.TYPE_ACK -> acks += v.copyOfRange(1, 9).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
                }
            }
        }
    }

    private fun session(t: FakeTransport, store: FakeStore, budgetMs: Long = 8_000, clock: () -> Long = System::currentTimeMillis) =
        MacLinkSession(t, store, { _, _ -> }, MacLinkTiming(historyBudgetMs = budgetMs), historySink, clock)

    @Test fun `fetches every page after the cursor, stores each, then acks`() = runBlocking {
        val store = FakeStore(key).also { it.cursor = t0 + 1 }
        val t = mac()
        val r = session(t, store).sync(null)
        assertTrue(r.ok)
        assertEquals(6, r.historyRecords)
        assertEquals(listOf(listOf(t0 + 2, t0 + 3, t0 + 4), listOf(t0 + 5, t0 + 6, t0 + 7)), stored.map { p -> p.second.map { it.t } })
        assertTrue(stored.all { it.first == "mac-1" })
        assertEquals(t0 + 7, store.cursor)
        assertEquals(listOf(t0 + 7), acks)
        // Snapshot first, then request/read pairs, then the ack.
        assertEquals(listOf("read(3)", "write(4)", "read(5)", "write(6)", "read(6)", "write(6)", "read(6)", "write(6)"), t.ops.drop(2))
        val first = t.writes.first { it.first == MacProtocol.HISTORY_UUID }.second
        assertArrayEquals(MacHistory.requestBytes(t0 + 1), first)
    }

    @Test fun `nothing new still acks the cursor`() = runBlocking {
        val store = FakeStore(key).also { it.cursor = t0 + 7 }
        val r = session(mac(), store).sync(null)
        assertTrue(r.ok); assertEquals(0, r.historyRecords); assertTrue(stored.isEmpty())
        assertEquals(listOf(t0 + 7), acks)
    }

    @Test fun `a page with a bad signature stops the fetch without moving the cursor or failing the sync`() = runBlocking {
        val store = FakeStore(key)
        val r = session(mac(badKey = true), store).sync(null)
        assertTrue(r.ok); assertEquals(0, store.cursor); assertTrue(stored.isEmpty()); assertTrue(acks.isEmpty())
    }

    @Test fun `an older Mac build that rejects the request leaves the snapshot result alone`() = runBlocking {
        val r = session(mac(failRequests = true), FakeStore(key)).sync(null)
        assertTrue(r.ok); assertEquals(1, r.recorded); assertEquals(0, r.historyRecords)
    }

    @Test fun `a store failure keeps the cursor so the page comes again`() = runBlocking {
        val store = FakeStore(key)
        val failing = MacHistorySink { _, _ -> error("disk full") }
        val r = MacLinkSession(mac(), store, { _, _ -> }, MacLinkTiming(), failing).sync(null)
        assertTrue(r.ok); assertEquals(0, store.cursor); assertTrue(acks.isEmpty())
    }

    @Test fun `the budget ends the fetch after the current page and the next connection resumes`() = runBlocking {
        var now = 0L
        val store = FakeStore(key)
        // Each write costs 7 s on the fake clock; the 6 s budget allows one page.
        val t = mac(perPage = 2)
        val baseWrite = t.onWrite
        t.onWrite = { u, v -> now += 7_000; baseWrite(u, v) }
        session(t, store, budgetMs = 6_000) { now }.sync(null)
        assertEquals(t0 + 2, store.cursor); assertEquals(listOf(t0 + 2), acks)
        session(mac(perPage = 10), store).sync(null)
        assertEquals(t0 + 7, store.cursor)
        assertEquals((1..7).map { t0 + it }, stored.flatMap { p -> p.second.map { it.t } })
    }

    @Test fun `without a history sink the session never touches HISTORY`() = runBlocking {
        val t = mac()
        MacLinkSession(t, FakeStore(key), { _, _ -> }).sync(null)
        assertTrue(t.writes.none { it.first == MacProtocol.HISTORY_UUID })
    }

    @Test fun `history stops before the caller's deadline and a timeout keeps the recorded snapshot`() = runBlocking {
        var now = 0L
        val store = FakeStore(key)
        val t = mac(perPage = 1)
        val baseWrite = t.onWrite
        t.onWrite = { u, v -> if (u == MacProtocol.HISTORY_UUID) now += 1_000; baseWrite(u, v) }
        val s = session(t, store, budgetMs = 60_000) { now }
        val r = s.sync(null, deadlineMs = 5_000)
        // Pages at 0, 1 and 2 s on the fake clock; at 3 s the 2 s margin before the 5 s deadline is reached.
        assertEquals(3, r.historyRecords); assertEquals(t0 + 3, store.cursor)
        assertEquals(1, s.partial(MacLinkFailure.TIMEOUT).recorded)
    }

    // ---- the phone's own snapshot (section 4c) ----

    @Test fun `the phone snapshot is written after the history and recorded only when the write went through`() = runBlocking {
        var sent = 0
        val frame = byteArrayOf(0x04, 1, 2)
        val source = PhoneSnapshotSource { k -> assertArrayEquals(key, k); PhoneFrame(frame) { sent++ } }
        val t = mac()
        val s = MacLinkSession(t, FakeStore(key), { _, _ -> }, MacLinkTiming(), historySink, phoneSnapshot = source)
        assertTrue(s.sync(null).ok)
        assertEquals(MacProtocol.PHONE_SNAPSHOT_UUID, t.writes.last().first); assertArrayEquals(frame, t.writes.last().second)
        assertEquals(1, sent); assertEquals(1, s.phoneSent)
        // History (request, ack) comes before it.
        assertEquals(MacHistory.TYPE_ACK, t.writes[t.writes.size - 2].second[0])
    }

    @Test fun `nothing due writes nothing, and a Mac without the characteristic does not fail the sync`() = runBlocking {
        val t1 = mac()
        MacLinkSession(t1, FakeStore(key), { _, _ -> }, phoneSnapshot = { null }).sync(null)
        assertTrue(t1.writes.none { it.first == MacProtocol.PHONE_SNAPSHOT_UUID })
        var sent = 0
        val t2 = mac().also { t -> val base = t.onWrite; t.onWrite = { u, v -> if (u == MacProtocol.PHONE_SNAPSHOT_UUID) throw MacLinkException(MacLinkFailure.GATT_ERROR); base(u, v) } }
        val r = MacLinkSession(t2, FakeStore(key), { _, _ -> }, phoneSnapshot = { PhoneFrame(byteArrayOf(4)) { sent++ } }).sync(null)
        assertTrue(r.ok); assertEquals(0, sent)
    }

    @Test fun `a multi-part snapshot is written in order, and a Mac that rejects the continuations still counts part one as sent`() = runBlocking {
        var sent = 0
        val parts = listOf(byteArrayOf(0x04, 1), byteArrayOf(0x05, 2), byteArrayOf(0x05, 3))
        val t = mac()
        val s = MacLinkSession(t, FakeStore(key), { _, _ -> }, MacLinkTiming(), historySink, phoneSnapshot = { PhoneFrame(parts[0], parts.drop(1)) { sent++ } })
        assertTrue(s.sync(null).ok)
        val written = t.writes.filter { it.first == MacProtocol.PHONE_SNAPSHOT_UUID }.map { it.second }
        assertEquals(3, written.size); parts.forEachIndexed { i, p -> assertArrayEquals(p, written[i]) }
        assertEquals(1, sent)
        // An older Mac build answers the continuation with an error: the sync still succeeds and part one was recorded.
        var sent2 = 0
        val t2 = mac().also { tr -> val base = tr.onWrite; tr.onWrite = { u, v -> if (u == MacProtocol.PHONE_SNAPSHOT_UUID && v[0] == 0x05.toByte()) throw MacLinkException(MacLinkFailure.GATT_ERROR); base(u, v) } }
        val r = MacLinkSession(t2, FakeStore(key), { _, _ -> }, phoneSnapshot = { PhoneFrame(parts[0], parts.drop(1)) { sent2++ } }).sync(null)
        assertTrue(r.ok); assertEquals(1, sent2)
    }
}
