package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The N-Mac pairing book over an in-memory storage, including the migration of the older single pairing. */
class MacPairingsTest {
    private class Mem(val m: MutableMap<String, String> = HashMap()) : PairingStorage {
        override fun get(key: String): String? = m[key]
        override fun apply(changes: Map<String, String?>) { changes.forEach { (k, v) -> if (v == null) m.remove(k) else m[k] = v } }
    }

    private var n = 0
    private val mem = Mem()
    private val book = PairingBook(mem) { "r${n++}" }
    private fun key(b: Int) = ByteArray(32) { b.toByte() }

    @Test fun twoMacsKeepTheirOwnKeysSeqAndCursor() {
        val a = book.save(key(1), "MacBook Pro", "mbp", 100)
        val b = book.save(key(2), "Mac mini", "mini", 200)
        assertEquals(listOf("mbp", "mini"), book.all().map { it.macId })
        assertTrue(book.acceptSeq(a, 50)); assertTrue(book.acceptSeq(b, 10))
        assertFalse(book.acceptSeq(a, 50)); assertTrue(book.acceptSeq(a, 51))
        book.setHistoryCursor(b, 999); book.setHistoryCursor(b, 5)
        assertEquals(51L, book.lastSeq(a)); assertEquals(10L, book.lastSeq(b))
        assertEquals(0L, book.get("mbp")!!.historyCursor); assertEquals(999L, book.get("mini")!!.historyCursor)
        assertEquals(1, book.get("mbp")!!.key[0].toInt()); assertEquals(2, book.get("mini")!!.key[0].toInt())
    }

    @Test fun forgetRemovesOnlyThatMac() {
        book.save(key(1), "A", "a"); book.save(key(2), "B", "b")
        book.forget("a")
        assertEquals(listOf("b"), book.all().map { it.macId })
        assertNull(book.get("a"))
        book.forget("b")
        assertFalse(book.isPaired)
    }

    @Test fun aMacNotNamedYetGetsASlotAndTheFirstSnapshotNamesIt() {
        val slot = book.save(key(1), "Mac", null)
        assertTrue(slot.startsWith("p"))
        assertNull(book.get("x"))
        val now = book.updateIdentity(slot, "x", "Studio", desktop = true)
        assertEquals("x", now)
        val r = book.get("x")!!
        assertEquals("Studio", r.name); assertEquals(true, r.desktop); assertEquals("x", r.slot)
        assertNull(book.bySlot(slot))
    }

    @Test fun pairingTheSameMacAgainReplacesItsPairing() {
        val old = book.save(key(1), "Mini", "mini")
        book.acceptSeq(old, 77)
        val other = book.save(key(9), "MBP", "mbp")
        // Re-pair: the new pairing starts unnamed, the first snapshot names it and the old record goes.
        val fresh = book.save(key(2), "Mini", null)
        assertEquals(3, book.all().size)
        assertEquals("mini", book.updateIdentity(fresh, "mini", "Mac mini"))
        assertEquals(listOf("mbp", "mini"), book.all().map { it.macId }.sortedBy { it })
        assertEquals(2, book.get("mini")!!.key[0].toInt())
        assertEquals(0L, book.lastSeq("mini"))
        assertNotNull(book.bySlot(other))
        // Saving with a known id replaces in place too.
        book.save(key(3), "Mini", "mini")
        assertEquals(2, book.all().size); assertEquals(3, book.get("mini")!!.key[0].toInt())
    }

    @Test fun updateChangesOneRecord() {
        val a = book.save(key(1), "A", "a"); book.save(key(2), "B", "b")
        assertTrue(book.update(a) { it.copy(lastSyncMs = 42, address = "AA:BB", failure = "TIMEOUT") })
        assertEquals(42L, book.get("a")!!.lastSyncMs); assertEquals(0L, book.get("b")!!.lastSyncMs)
        assertFalse(book.update("none") { it })
    }

    @Test fun theOlderSinglePairingMigratesOnTheFirstRead() {
        mem.m["key"] = MacProtocol.hex(key(7)); mem.m["macName"] = "Studio"; mem.m["macId"] = "studio"
        mem.m["pairedAtMs"] = "1234"; mem.m["lastSeq"] = "55"; mem.m["historyCursor"] = "66"
        val all = book.all()
        assertEquals(1, all.size)
        val r = all.single()
        assertEquals("studio", r.macId); assertEquals("Studio", r.name); assertEquals(1234L, r.pairedAtMs)
        assertEquals(55L, r.lastSeq); assertEquals(66L, r.historyCursor); assertEquals(7, r.key[0].toInt())
        // The old keys are gone and a second read gives the same list.
        listOf("key", "macName", "macId", "pairedAtMs", "lastSeq", "historyCursor").forEach { assertNull(it, mem.m[it]) }
        assertEquals(all, PairingBook(mem).all())
        // and it can take a second Mac.
        book.save(key(8), "Mini", "mini")
        assertEquals(2, book.all().size)
    }

    @Test fun aMigratedPairingThatNeverHadAMacIdStillWorks() {
        mem.m["key"] = MacProtocol.hex(key(7)); mem.m["macName"] = "Studio"
        val r = book.all().single()
        assertNull(r.macId); assertTrue(r.slot.startsWith("p"))
        assertEquals("studio", book.updateIdentity(r.slot, "studio", null))
        assertEquals("Studio", book.get("studio")!!.name)
    }

    @Test fun nothingPairedStaysEmptyAndABadKeyIsIgnored() {
        assertTrue(book.all().isEmpty())
        val bad = Mem(hashMapOf("key" to "zz"))
        assertTrue(PairingBook(bad).all().isEmpty())
        assertNull(bad.m["key"])
    }
}
