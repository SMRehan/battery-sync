package com.rehansyed.batterysync.mac

import android.content.Context
import android.content.SharedPreferences
import com.rehansyed.batterysync.shared.MacProtocol
import com.rehansyed.batterysync.shared.PairingBook
import com.rehansyed.batterysync.shared.PairingRecord
import com.rehansyed.batterysync.shared.PairingStorage

/** What a finished pairing leaves behind: the shared record (key, name, Mac id, seq, cursor, last sync...). */
typealias MacPairing = PairingRecord

/** [PairingStorage] over SharedPreferences. Reads go through the preference map so the older long-valued keys migrate too. */
private class PrefsStorage(private val prefs: SharedPreferences) : PairingStorage {
    override fun get(key: String): String? = prefs.all[key]?.toString()
    override fun apply(changes: Map<String, String?>) {
        val e = prefs.edit()
        changes.forEach { (k, v) -> if (v == null) e.remove(k) else e.putString(k, v) }
        e.apply()
    }
}

/**
 * The phone's record of its pairings with its Macs (docs/mac-companion.md section 3), N of them: each Mac's key, name and id, its
 * snapshot seq (replay protection), history cursor, last sync, preferred Bluetooth address and phone-snapshot bookkeeping, plus this
 * install's phoneId and the phone-snapshot seq. App-private prefs `mac-pairing`, included in the app backup like the Automate token.
 * The older single pairing is migrated on the first read. Nothing here touches the network or Bluetooth; the logic is [PairingBook].
 */
class MacPairingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mac-pairing", Context.MODE_PRIVATE)
    private val book = PairingBook(PrefsStorage(prefs))

    /** Every pairing, oldest first. */
    fun all(): List<MacPairing> = book.all()

    /** The pairing of the Mac [macId]. */
    fun get(macId: String): MacPairing? = book.get(macId)

    fun bySlot(slot: String): MacPairing? = book.bySlot(slot)

    val isPaired: Boolean get() = book.isPaired

    /** Stores a pairing and returns its slot (a Mac paired again replaces its old pairing). Call only after the Mac's 0x04 confirmation verified. */
    fun save(key: ByteArray, macName: String, macId: String? = null, nowMs: Long = System.currentTimeMillis()): String =
        book.save(key, macName, macId, nowMs)

    /** The Mac's id and name as its snapshots report them (the pairing messages carry neither); returns the pairing's slot after the change. */
    fun updateIdentity(slot: String, macId: String?, macName: String?, desktop: Boolean? = null): String = book.updateIdentity(slot, macId, macName, desktop)

    fun update(slot: String, change: (MacPairing) -> MacPairing): Boolean = book.update(slot, change)

    /** Forgets one Mac (its key, name, id, seq, history cursor and bookkeeping). The others and the phoneId stay: it identifies this install to any Mac. */
    fun forget(macId: String) = book.forget(macId)

    /** The newest Mac history time stored with nothing missing before it (section 4b); 0 before the first page, and again after a new pairing. */
    fun historyCursor(slot: String): Long = book.bySlot(slot)?.historyCursor ?: 0L

    /** Moves the cursor forward only. */
    fun setHistoryCursor(slot: String, ms: Long) = book.setHistoryCursor(slot, ms)

    /** The seq of the last accepted snapshot frame of that Mac; 0 when none yet. */
    fun lastSeq(slot: String): Long = book.lastSeq(slot)

    /** Replay check and bookkeeping in one step: true (and remembers [seq]) only when it is greater than that Mac's last accepted one. */
    fun acceptSeq(slot: String, seq: Long): Boolean = book.acceptSeq(slot, seq)

    /** The next seq for a phone snapshot (section 4c): the wall clock in ms or one more than the last; one counter for all Macs, kept across pairings. */
    @Synchronized
    fun nextPhoneSeq(nowMs: Long = System.currentTimeMillis()): Long {
        val next = com.rehansyed.batterysync.shared.PhoneSnapshot.nextSeq(prefs.getLong(KEY_PHONE_SEQ, 0L), nowMs)
        prefs.edit().putLong(KEY_PHONE_SEQ, next).apply()
        return next
    }

    /** This install's 16-byte id, random and created once; every Mac keys its stored key by it (AUTH and pairing hello). */
    @Synchronized
    fun phoneId(): ByteArray {
        prefs.getString(KEY_PHONE_ID, null)?.let { s -> runCatching { MacProtocol.unhex(s) }.getOrNull()?.takeIf { it.size == MacProtocol.ID_LEN }?.let { return it } }
        val id = MacProtocol.randomBytes(MacProtocol.ID_LEN)
        prefs.edit().putString(KEY_PHONE_ID, MacProtocol.hex(id)).apply()
        return id
    }

    private companion object {
        const val KEY_PHONE_ID = "phoneId"
        const val KEY_PHONE_SEQ = "phoneSeq"
    }
}
