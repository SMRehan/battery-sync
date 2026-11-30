package com.rehansyed.batterysync.mac

import android.content.Context
import com.rehansyed.batterysync.shared.MacProtocol

/** What a finished pairing leaves behind. [macId] is the Mac's stable id from its first snapshot (null until then). */
class MacPairing(
    val key: ByteArray,
    val macName: String,
    val macId: String?,
    val pairedAtMs: Long,
)

/**
 * The phone's record of its pairing with the Mac (docs/mac-companion.md section 3): the key, the Mac's name and id, this
 * install's phoneId and the last accepted snapshot seq (replay protection). App-private prefs `mac-pairing`, included in the
 * app backup like the Automate token. One Mac at a time. Nothing here touches the network or Bluetooth.
 */
class MacPairingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mac-pairing", Context.MODE_PRIVATE)

    /** The current pairing, or null when no Mac is paired. */
    fun get(): MacPairing? {
        val key = prefs.getString(KEY_KEY, null)?.let { runCatching { MacProtocol.unhex(it) }.getOrNull() }?.takeIf { it.size == MacProtocol.MAC_LEN } ?: return null
        return MacPairing(key, prefs.getString(KEY_NAME, null).orEmpty(), prefs.getString(KEY_MAC_ID, null), prefs.getLong(KEY_PAIRED_AT, 0L))
    }

    val isPaired: Boolean get() = get() != null

    /** Stores a pairing and forgets the old one's seq (the new key starts a new sequence). Call only after the Mac's 0x04 confirmation verified. */
    fun save(key: ByteArray, macName: String, macId: String? = null, nowMs: Long = System.currentTimeMillis()) {
        require(key.size == MacProtocol.MAC_LEN)
        prefs.edit()
            .putString(KEY_KEY, MacProtocol.hex(key)).putString(KEY_NAME, macName).putString(KEY_MAC_ID, macId)
            .putLong(KEY_PAIRED_AT, nowMs).putLong(KEY_LAST_SEQ, 0L).putLong(KEY_HISTORY_CURSOR, 0L)
            .apply()
    }

    /** The Mac's id and name as its snapshots report them (the pairing messages carry neither). */
    fun updateIdentity(macId: String?, macName: String?) {
        if (!isPaired) return
        prefs.edit().apply {
            if (macId != null) putString(KEY_MAC_ID, macId)
            if (!macName.isNullOrBlank()) putString(KEY_NAME, macName)
        }.apply()
    }

    /** Forgets the Mac (the key, name, id, seq and history cursor). The phoneId stays: it identifies this install to any Mac. */
    fun clear() {
        prefs.edit().remove(KEY_KEY).remove(KEY_NAME).remove(KEY_MAC_ID).remove(KEY_PAIRED_AT).remove(KEY_LAST_SEQ).remove(KEY_HISTORY_CURSOR).apply()
    }

    /**
     * The newest Mac history time stored with nothing missing before it (docs/mac-companion.md section 4b); 0 before the first page,
     * and again after a new pairing (the phone then fetches the Mac's 30 days, and rows it already has are skipped).
     */
    fun historyCursor(): Long = prefs.getLong(KEY_HISTORY_CURSOR, 0L)

    /** Moves the cursor forward only. */
    @Synchronized
    fun setHistoryCursor(ms: Long) {
        if (ms > historyCursor()) prefs.edit().putLong(KEY_HISTORY_CURSOR, ms).apply()
    }

    /** The seq of the last accepted snapshot frame; 0 when none yet. */
    fun lastSeq(): Long = prefs.getLong(KEY_LAST_SEQ, 0L)

    /** Replay check and bookkeeping in one step: true (and remembers [seq]) only when it is greater than the last accepted one. */
    @Synchronized
    fun acceptSeq(seq: Long): Boolean {
        if (!MacProtocol.isFresh(seq, lastSeq())) return false
        prefs.edit().putLong(KEY_LAST_SEQ, seq).apply()
        return true
    }

    /** The next seq for a phone snapshot (section 4c): the wall clock in ms or one more than the last; kept across pairings. */
    @Synchronized
    fun nextPhoneSeq(nowMs: Long = System.currentTimeMillis()): Long {
        val next = com.rehansyed.batterysync.shared.PhoneSnapshot.nextSeq(prefs.getLong(KEY_PHONE_SEQ, 0L), nowMs)
        prefs.edit().putLong(KEY_PHONE_SEQ, next).apply()
        return next
    }

    /** This install's 16-byte id, random and created once; the Mac keys its stored key by it (AUTH and pairing hello). */
    @Synchronized
    fun phoneId(): ByteArray {
        prefs.getString(KEY_PHONE_ID, null)?.let { s -> runCatching { MacProtocol.unhex(s) }.getOrNull()?.takeIf { it.size == MacProtocol.ID_LEN }?.let { return it } }
        val id = MacProtocol.randomBytes(MacProtocol.ID_LEN)
        prefs.edit().putString(KEY_PHONE_ID, MacProtocol.hex(id)).apply()
        return id
    }

    private companion object {
        const val KEY_KEY = "key"
        const val KEY_NAME = "macName"
        const val KEY_MAC_ID = "macId"
        const val KEY_PAIRED_AT = "pairedAtMs"
        const val KEY_LAST_SEQ = "lastSeq"
        const val KEY_PHONE_ID = "phoneId"
        const val KEY_HISTORY_CURSOR = "historyCursor"
        const val KEY_PHONE_SEQ = "phoneSeq"
    }
}
