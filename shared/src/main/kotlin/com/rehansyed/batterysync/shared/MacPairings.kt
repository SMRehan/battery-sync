package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One pairing with a Mac (docs/mac-companion.md section 3): its key and everything the phone keeps per Mac. Each Mac has its own key,
 * its own snapshot seq and history cursor, its own phone-snapshot bookkeeping and its own preferred Bluetooth address.
 * [slot] is the record's own id: the Mac's id once its first snapshot names it, a random `p…` before that.
 */
@Serializable
data class PairingRecord(
    val slot: String,
    val keyHex: String,
    val name: String,
    val macId: String? = null,
    val pairedAtMs: Long = 0L,
    /** The seq of the last accepted snapshot frame (replay protection); 0 when none yet. */
    val lastSeq: Long = 0L,
    /** The newest Mac history time stored with nothing missing before it (section 4b). */
    val historyCursor: Long = 0L,
    /** When a snapshot of this Mac was last recorded; 0 when never. */
    val lastSyncMs: Long = 0L,
    /** The Bluetooth address of the Mac's last connection, tried first next time (macOS rotates it). */
    val address: String? = null,
    /** A [MacLinkFailure] name: why the last try failed; null after a good one. Kept as text so the shared module needs no phone types. */
    val failure: String? = null,
    /** True for a Mac without a battery (Mac mini), as its snapshots show; null while unknown. */
    val desktop: Boolean? = null,
    /** When this Mac was last sent the phone's snapshot, and the fingerprint of what it was sent (section 4c). */
    val phoneSentMs: Long = 0L,
    val phoneFingerprint: String? = null,
) {
    /** The 32-byte pairing key. */
    val key: ByteArray get() = MacProtocol.unhex(keyHex)

    /** The id the Mac's rows are stored under (`mac:<macId>`): null until its first snapshot. */
    val macDeviceId: String? get() = macId?.let(MacMerge::macDeviceId)
}

/** Where a [PairingBook] keeps its text: the phone's SharedPreferences, or a map in tests. [apply] writes all changes at once (null removes). */
interface PairingStorage {
    fun get(key: String): String?
    fun apply(changes: Map<String, String?>)
}

/**
 * The phone's pairings, N Macs at a time, keyed by the Mac's id. Storage is one JSON list; a phone that paired one Mac before this
 * (the single-pairing keys of the older store) is migrated transparently on the first read. Pure over [PairingStorage]; no Android.
 */
class PairingBook(private val storage: PairingStorage, private val randomHex: () -> String = { MacProtocol.hex(MacProtocol.randomBytes(6)) }) {
    private val list = ListSerializer(PairingRecord.serializer())
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Every pairing, oldest first. */
    @Synchronized
    fun all(): List<PairingRecord> = read()

    val isPaired: Boolean get() = all().isNotEmpty()

    /** The pairing of the Mac [macId]. */
    fun get(macId: String): PairingRecord? = all().firstOrNull { it.macId == macId }

    /** The pairing in [slot] (a Mac's id or a not-yet-named pairing's slot). */
    fun bySlot(slot: String): PairingRecord? = all().firstOrNull { it.slot == slot }

    /**
     * Stores a pairing and returns its slot. A pairing with the same [macId] is replaced (a re-pair: the new key starts a new sequence,
     * the Mac's bookkeeping restarts); a Mac not named yet ([macId] null) gets a slot of its own until [updateIdentity].
     */
    @Synchronized
    fun save(key: ByteArray, name: String, macId: String? = null, nowMs: Long = System.currentTimeMillis()): String {
        require(key.size == MacProtocol.MAC_LEN)
        val old = read()
        val slot = macId?.takeIf { it.isNotBlank() } ?: ("p" + randomHex())
        val rec = PairingRecord(slot = slot, keyHex = MacProtocol.hex(key), name = name, macId = macId?.takeIf { it.isNotBlank() }, pairedAtMs = nowMs)
        write(old.filterNot { it.slot == slot || (rec.macId != null && it.macId == rec.macId) } + rec)
        return slot
    }

    /**
     * The Mac's id and name as its snapshots report them (the pairing messages carry neither). A pairing already stored under the same
     * Mac id is the Mac paired again: it is dropped and this one, with the new key, stays. Returns the record's slot after the change.
     */
    @Synchronized
    fun updateIdentity(slot: String, macId: String?, macName: String?, desktop: Boolean? = null): String {
        val old = read()
        val cur = old.firstOrNull { it.slot == slot } ?: return slot
        val id = macId?.takeIf { it.isNotBlank() } ?: cur.macId
        val next = cur.copy(
            macId = id, name = macName?.takeIf { it.isNotBlank() } ?: cur.name, desktop = desktop ?: cur.desktop,
            slot = if (id != null && cur.macId == null) id else cur.slot,
        )
        write(old.mapNotNull { r -> when { r.slot == cur.slot -> next; id != null && r.macId == id -> null; else -> r } })
        return next.slot
    }

    /** Changes one record in place; false when there is no such slot. */
    @Synchronized
    fun update(slot: String, change: (PairingRecord) -> PairingRecord): Boolean {
        val old = read()
        if (old.none { it.slot == slot }) return false
        write(old.map { if (it.slot == slot) change(it).copy(slot = slot) else it })
        return true
    }

    /** Forgets the Mac with this id or slot: its key, seq, cursor and bookkeeping. The others stay. */
    @Synchronized
    fun forget(macIdOrSlot: String) {
        write(read().filterNot { it.slot == macIdOrSlot || it.macId == macIdOrSlot })
    }

    fun lastSeq(slot: String): Long = bySlot(slot)?.lastSeq ?: 0L

    /** Replay check and bookkeeping in one step: true (and remembers [seq]) only when it is greater than the last accepted one of that Mac. */
    @Synchronized
    fun acceptSeq(slot: String, seq: Long): Boolean {
        val cur = read().firstOrNull { it.slot == slot } ?: return false
        if (!MacProtocol.isFresh(seq, cur.lastSeq)) return false
        update(slot) { it.copy(lastSeq = seq) }
        return true
    }

    /** Moves a Mac's history cursor forward only. */
    @Synchronized
    fun setHistoryCursor(slot: String, ms: Long) {
        if (ms > (bySlot(slot)?.historyCursor ?: Long.MAX_VALUE)) update(slot) { it.copy(historyCursor = ms) }
    }

    private fun read(): List<PairingRecord> {
        storage.get(KEY_PAIRINGS)?.let { text ->
            return runCatching { json.decodeFromString(list, text) }.getOrDefault(emptyList())
        }
        return migrate()
    }

    private fun write(records: List<PairingRecord>) {
        storage.apply(mapOf(KEY_PAIRINGS to json.encodeToString(list, records)))
    }

    /** The older single-pairing keys become one record, once; the old keys go. A phone with none stores an empty list. */
    private fun migrate(): List<PairingRecord> {
        val keyHex = storage.get(LEGACY_KEY)?.takeIf { s -> runCatching { MacProtocol.unhex(s) }.getOrNull()?.size == MacProtocol.MAC_LEN }
        val records = if (keyHex == null) emptyList() else {
            val macId = storage.get(LEGACY_MAC_ID)?.takeIf { it.isNotBlank() }
            listOf(
                PairingRecord(
                    slot = macId ?: ("p" + randomHex()), keyHex = keyHex, name = storage.get(LEGACY_NAME).orEmpty(), macId = macId,
                    pairedAtMs = storage.get(LEGACY_PAIRED_AT)?.toLongOrNull() ?: 0L,
                    lastSeq = storage.get(LEGACY_LAST_SEQ)?.toLongOrNull() ?: 0L,
                    historyCursor = storage.get(LEGACY_HISTORY_CURSOR)?.toLongOrNull() ?: 0L,
                ),
            )
        }
        storage.apply(
            mapOf(KEY_PAIRINGS to json.encodeToString(list, records)) +
                listOf(LEGACY_KEY, LEGACY_NAME, LEGACY_MAC_ID, LEGACY_PAIRED_AT, LEGACY_LAST_SEQ, LEGACY_HISTORY_CURSOR).associateWith { null },
        )
        return records
    }

    companion object {
        const val KEY_PAIRINGS = "pairings"
        const val LEGACY_KEY = "key"
        const val LEGACY_NAME = "macName"
        const val LEGACY_MAC_ID = "macId"
        const val LEGACY_PAIRED_AT = "pairedAtMs"
        const val LEGACY_LAST_SEQ = "lastSeq"
        const val LEGACY_HISTORY_CURSOR = "historyCursor"
    }
}
