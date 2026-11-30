package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.shared.MacHistory
import com.rehansyed.batterysync.shared.MacHistoryRecord
import com.rehansyed.batterysync.shared.MacProtocol
import com.rehansyed.batterysync.shared.MacSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The sequencing of the phone's Bluetooth link to the Mac (docs/mac-companion.md sections 2 to 4), with no Android classes:
 * the GATT central is behind [MacTransport], so the order of operations (challenge, auth, read, verify, record), the errors,
 * the timeouts and the reconnects are unit tested with a fake. [BleMacTransport] is the real one.
 */

/** Why a pairing or a sync did not finish. [message] is the one line the UI shows; [terminal] means retrying the same thing cannot help. */
enum class MacLinkFailure(val message: String, val terminal: Boolean = false) {
    NOT_PAIRED("No Mac is paired.", true),
    UNSUPPORTED("Adding a Mac needs Android 12 or newer.", true),
    NO_PERMISSION("Allow nearby devices so the phone can talk to your Mac.", true),
    BLUETOOTH_OFF("Bluetooth is off. Turn it on and try again.", true),
    NOT_FOUND("Could not find your Mac. Open battery-sync for Mac on it and try again."),
    CONNECT_FAILED("Could not connect to your Mac."),
    GATT_ERROR("Bluetooth reported an error while talking to your Mac."),
    TIMEOUT("Your Mac did not answer in time."),
    DISCONNECTED("The connection to your Mac dropped."),
    BAD_MESSAGE("Your Mac sent something the phone did not expect."),
    CODE_MISMATCH("Pairing cancelled. Nothing was saved."),
    NO_CONFIRMATION("Your Mac did not confirm. Check the code on the Mac and try again."),
    VERIFY_FAILED("Your Mac's confirmation did not check out. Nothing was saved."),
    AUTH_REJECTED("Your Mac no longer recognises this phone. Add the Mac again.", true),
    BAD_SIGNATURE("A snapshot failed its signature check and was ignored.", true),
    BAD_FRAME("Your Mac sent a snapshot the phone could not read."),
    FRAME_TOO_LARGE("The snapshot did not fit in one read (Android reads at most 512 bytes)."),
    STALE_SEQ("Nothing new from your Mac since the last sync."),
    BUSY("Another Mac sync is already running."),
}

/** Thrown by a [MacTransport] (or the session) to end the exchange with a reason. */
class MacLinkException(val failure: MacLinkFailure, detail: String? = null) : Exception(detail ?: failure.message)

/** One GATT notification or indication received from the Mac. */
class MacIncoming(val uuid: String, val value: ByteArray)

/**
 * A GATT connection to the Mac as a central. Every call is one operation and returns when the stack answered (the real
 * implementation queues them so only one is outstanding, as Android requires); each throws [MacLinkException] on failure.
 * Notifications and indications are pushed into [incoming] from the moment [subscribe] succeeded; the channel closes when the link drops.
 */
interface MacTransport {
    /** The Mac's advertised name once [connect] returned; null when it did not advertise one. */
    val peerName: String?

    /** The Bluetooth address of the connected Mac, kept to prefer the same one next time (it can change: macOS rotates it). */
    val peerAddress: String?

    val incoming: ReceiveChannel<MacIncoming>

    /** Scans for the service, connects and discovers services. [preferredAddress] picks that Mac first when several advertise. */
    suspend fun connect(preferredAddress: String?)

    /** Asks for [mtu]; returns the one granted (23 when the stack refused). Never fails the exchange. */
    suspend fun requestMtu(mtu: Int): Int

    /** A whole characteristic value (the stack does the ATT long read). */
    suspend fun read(uuid: String): ByteArray

    /** Write with response. */
    suspend fun write(uuid: String, value: ByteArray)

    /** Turns on notifications (or indications for a characteristic that only indicates) for [uuid]. */
    suspend fun subscribe(uuid: String)

    fun close()
}

/** What the session needs from the pairing storage ([PairingStoreAdapter] wraps [MacPairingStore]). */
interface MacLinkStore {
    fun key(): ByteArray?
    fun phoneId(): ByteArray
    fun lastSeq(): Long
    fun acceptSeq(seq: Long): Boolean
    fun savePairing(key: ByteArray, macName: String, macId: String?)
    fun updateIdentity(macId: String?, macName: String?)

    /** The Mac's id from its snapshots; null until the first one. */
    fun macId(): String?

    /** The newest Mac history time the phone has stored without a gap before it (section 4b); 0 before the first page. */
    fun historyCursor(): Long
    fun setHistoryCursor(ms: Long)
}

/** Where a verified snapshot goes (the repository). */
fun interface MacSnapshotSink {
    suspend fun record(snapshot: MacSnapshot, sentAtMs: Long)
}

/** Where a verified history page goes (the repository): the records of Mac [macId], oldest first. Throws when they could not be stored. */
fun interface MacHistorySink {
    suspend fun record(macId: String?, records: List<MacHistoryRecord>)
}

/**
 * A phone snapshot ready to write (section 4c): [bytes] is part 0 (a normal frame) and [more] the continuation frames, in order.
 * [onSent] records it once the Mac took part 0.
 */
class PhoneFrame(val bytes: ByteArray, val more: List<ByteArray>, val onSent: () -> Unit) {
    constructor(bytes: ByteArray, onSent: () -> Unit) : this(bytes, emptyList(), onSent)
}

/** What the phone tells the Mac about itself and its devices; [frame] returns null when nothing is due (at most once a minute). */
fun interface PhoneSnapshotSource {
    suspend fun frame(key: ByteArray): PhoneFrame?
}

/**
 * What one connection achieved. [recorded] counts snapshots applied; [failure] is null when it ended as planned.
 * [historyRecords] counts history records fetched and stored; a history failure never fails the sync, it only stops the fetch.
 */
data class MacSyncResult(val recorded: Int, val lastSeq: Long, val failure: MacLinkFailure?, val historyRecords: Int = 0) {
    val ok: Boolean get() = failure == null && recorded > 0
}

/** Pairing progress for the Add Mac screen. */
sealed interface MacPairState {
    data object Idle : MacPairState
    data object Scanning : MacPairState
    data class Comparing(val sas: String, val macName: String?) : MacPairState
    data object WaitingForMac : MacPairState
    data class Paired(val macName: String) : MacPairState
    data class Failed(val failure: MacLinkFailure) : MacPairState
}

/** Timeouts for waits on the Mac's replies (the transport has its own per-operation timeout). */
data class MacLinkTiming(
    val helloReplyMs: Long = 15_000,
    val userDecisionMs: Long = 120_000,
    val macConfirmMs: Long = 60_000,
    /** How long one connection may spend fetching history pages; the rest comes on the next connection. */
    val historyBudgetMs: Long = 8_000,
)

private const val MAX_ATT_VALUE = 512
private const val NOTIFY_TYPE: Byte = 0x02

/** One connection to the Mac: pairing ([pair]) or an authenticated sync ([sync]). Build one per transport; it closes the transport when done. */
class MacLinkSession(
    private val transport: MacTransport,
    private val store: MacLinkStore,
    private val sink: MacSnapshotSink,
    private val timing: MacLinkTiming = MacLinkTiming(),
    private val history: MacHistorySink? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val phoneSnapshot: PhoneSnapshotSource? = null,
) {
    private var recorded = 0
    private var historyRecords = 0
    private var phoneSnapshotsSent = 0
    private var deadlineMs: Long? = null

    /** How many phone snapshots this session wrote. */
    val phoneSent: Int get() = phoneSnapshotsSent

    /** What this session achieved so far, ended by [failure]: for a caller whose own timeout cut it short. */
    fun partial(failure: MacLinkFailure): MacSyncResult = MacSyncResult(recorded, store.lastSeq(), failure, historyRecords)

    // ---- sync (section 3 step 6, section 4) ----

    /**
     * connect, read CHALLENGE, write AUTH, read SNAPSHOT, verify, accept the seq, record. With [hold] the link then stays up:
     * SNAPSHOT notify (`0x02 | seq`) triggers a re-read until the coroutine is cancelled or the link drops.
     */
    suspend fun sync(preferredAddress: String?, hold: Boolean = false, deadlineMs: Long? = null): MacSyncResult {
        val key = store.key() ?: return MacSyncResult(0, store.lastSeq(), MacLinkFailure.NOT_PAIRED)
        this.deadlineMs = deadlineMs
        return guarded {
            transport.connect(preferredAddress)
            transport.requestMtu(MTU)
            syncConnected(key, hold)
        }
    }

    private suspend fun syncConnected(key: ByteArray, hold: Boolean) {
        authenticate(key)
        // On a held link a stale first read is fine: the next notify brings a new one. One-shot syncs report it.
        val first = readSnapshot(key)
        fetchHistory(key)
        sendPhoneSnapshot(key)
        if (first == ReadOutcome.STALE && !hold) throw MacLinkException(MacLinkFailure.STALE_SEQ)
        if (!hold) return
        transport.subscribe(MacProtocol.SNAPSHOT_UUID)
        while (true) {
            val n = transport.incoming.receiveCatching().getOrNull() ?: throw MacLinkException(MacLinkFailure.DISCONNECTED)
            if (!n.uuid.equals(MacProtocol.SNAPSHOT_UUID, ignoreCase = true)) continue
            val seq = notifySeq(n.value) ?: continue
            if (!MacProtocol.isFresh(seq, store.lastSeq())) continue
            readSnapshot(key)
            sendPhoneSnapshot(key)
        }
    }

    private suspend fun authenticate(key: ByteArray) {
        val challenge = transport.read(MacProtocol.CHALLENGE_UUID)
        if (challenge.size != MacProtocol.CHALLENGE_LEN) throw MacLinkException(MacLinkFailure.BAD_MESSAGE, "challenge is ${challenge.size} bytes")
        transport.write(MacProtocol.AUTH_UUID, MacProtocol.authPayload(key, challenge, store.phoneId()))
    }

    private enum class ReadOutcome { RECORDED, STALE }

    private suspend fun readSnapshot(key: ByteArray): ReadOutcome {
        val bytes = transport.read(MacProtocol.SNAPSHOT_UUID)
        val frame = when (val r = MacProtocol.decodeFrame(key, bytes)) {
            is MacProtocol.FrameResult.Rejected -> throw MacLinkException(
                when {
                    r.reason == MacProtocol.FrameError.BAD_HMAC -> MacLinkFailure.BAD_SIGNATURE
                    bytes.size >= MAX_ATT_VALUE -> MacLinkFailure.FRAME_TOO_LARGE
                    else -> MacLinkFailure.BAD_FRAME
                },
            )
            is MacProtocol.FrameResult.Ok -> r.frame
        }
        val snapshot = frame.snapshot() ?: throw MacLinkException(MacLinkFailure.BAD_FRAME, "body is not snapshot JSON")
        if (!store.acceptSeq(frame.seq)) return ReadOutcome.STALE
        store.updateIdentity(snapshot.mac?.id, snapshot.mac?.name)
        sink.record(snapshot, frame.sentAtMs)
        recorded++
        return ReadOutcome.RECORDED
    }

    // ---- history (section 4b) ----

    /**
     * Fetches the Mac's history after the stored cursor in pages until none are left or [MacLinkTiming.historyBudgetMs] is spent,
     * storing each page before the cursor moves past it, then acknowledges the cursor. Never throws (but for cancellation): a Mac
     * build without the format, a bad page or a dropped link just ends the fetch, and the next connection resumes from the cursor.
     */
    private suspend fun fetchHistory(key: ByteArray) {
        val sinkHistory = history ?: return
        // Its own budget, and never into the last 2 s of the caller's (so a timeout there cannot cut a recorded snapshot's result).
        val deadline = minOf(clockMs() + timing.historyBudgetMs, (deadlineMs ?: Long.MAX_VALUE) - HISTORY_MARGIN_MS)
        var cursor = store.historyCursor()
        try {
            while (clockMs() < deadline) {
                transport.write(MacProtocol.HISTORY_UUID, MacHistory.requestBytes(cursor))
                val page = when (val r = MacHistory.decodePage(key, transport.read(MacProtocol.HISTORY_UUID), cursor)) {
                    is MacHistory.PageResult.Ok -> r.page
                    is MacHistory.PageResult.Rejected -> break
                }
                val records = page.records() ?: break
                if (records.isNotEmpty()) sinkHistory.record(store.macId(), records)
                historyRecords += records.size
                val next = MacHistory.nextCursor(cursor, page)
                val progressed = next > cursor
                cursor = next
                store.setHistoryCursor(cursor)
                if (!page.more || !progressed) break
            }
            if (cursor > 0) transport.write(MacProtocol.HISTORY_UUID, MacHistory.ackBytes(cursor))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An older Mac build answers the request with an error; a drop ends it here and the snapshot part decides the result.
        }
    }

    // ---- the phone's own snapshot (section 4c) ----

    /** Writes the phone's snapshot when one is due. Never throws (but for cancellation): an older Mac build has no PHONE_SNAPSHOT. */
    private suspend fun sendPhoneSnapshot(key: ByteArray) {
        val source = phoneSnapshot ?: return
        try {
            val f = source.frame(key) ?: return
            transport.write(MacProtocol.PHONE_SNAPSHOT_UUID, f.bytes)
            // Part 0 is a complete snapshot for any Mac build. A failed continuation (an older build rejects them, or a drop) leaves the
            // Mac with the part it has, and the next change or the 15 min repeat sends all of it again under a new snapshot id.
            f.onSent()
            phoneSnapshotsSent++
            for (part in f.more) transport.write(MacProtocol.PHONE_SNAPSHOT_UUID, part)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not sent; the next sync tries again.
        }
    }

    // ---- pairing (section 3 steps 1 to 5) ----

    /**
     * Runs the whole pairing. [onState] gets each step; [decision] is asked once with the 6-digit code and returns whether the
     * user said the codes match. On success the key is stored, then one authenticated sync runs on the same link (its failure is ignored).
     */
    suspend fun pair(onState: (MacPairState) -> Unit, decision: suspend (sas: String) -> Boolean): MacPairState {
        val end: MacPairState = try {
            onState(MacPairState.Scanning)
            transport.connect(null)
            transport.requestMtu(MTU)
            val pairing = MacProtocol.PhonePairing(store.phoneId())
            transport.subscribe(MacProtocol.PAIR_UUID)
            transport.write(MacProtocol.PAIR_UUID, pairing.helloBytes())

            val hello = awaitPairing(timing.helloReplyMs, MacLinkFailure.TIMEOUT) as? MacProtocol.PairingMessage.MacHello
                ?: throw MacLinkException(MacLinkFailure.BAD_MESSAGE, "expected the Mac's hello")
            if (!pairing.onMacHello(hello)) throw MacLinkException(MacLinkFailure.BAD_MESSAGE, "bad Mac key")
            val sas = pairing.sas ?: throw MacLinkException(MacLinkFailure.BAD_MESSAGE)
            val name = transport.peerName
            onState(MacPairState.Comparing(sas, name))

            val match = withTimeoutOrNull(timing.userDecisionMs) { decision(sas) } ?: throw MacLinkException(MacLinkFailure.TIMEOUT)
            if (!match) throw MacLinkException(MacLinkFailure.CODE_MISMATCH)

            onState(MacPairState.WaitingForMac)
            transport.write(MacProtocol.PAIR_UUID, pairing.confirmBytes() ?: throw MacLinkException(MacLinkFailure.BAD_MESSAGE))
            val confirm = awaitPairing(timing.macConfirmMs, MacLinkFailure.NO_CONFIRMATION, MacLinkFailure.NO_CONFIRMATION) as? MacProtocol.PairingMessage.ConfirmMac
                ?: throw MacLinkException(MacLinkFailure.BAD_MESSAGE, "expected the Mac's confirmation")
            if (!pairing.verifyMacConfirm(confirm)) throw MacLinkException(MacLinkFailure.VERIFY_FAILED)

            val key = pairing.key ?: throw MacLinkException(MacLinkFailure.VERIFY_FAILED)
            val macName = name?.trim().orEmpty().ifEmpty { "Mac" }
            store.savePairing(key, macName, null)
            // The Mac is paired from here on, whatever the first sync does.
            try { syncConnected(key, hold = false) } catch (e: MacLinkException) { /* the next scheduled sync tries again */ }
            MacPairState.Paired(macName)
        } catch (e: MacLinkException) {
            MacPairState.Failed(e.failure)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MacPairState.Failed(MacLinkFailure.GATT_ERROR)
        } finally {
            transport.close()
        }
        onState(end)
        return end
    }

    /** The next PAIR indication, decoded; skips other characteristics. A closed link or a timeout becomes [onClosed] / [onTimeout]. */
    private suspend fun awaitPairing(
        timeoutMs: Long,
        onTimeout: MacLinkFailure,
        onClosed: MacLinkFailure = MacLinkFailure.DISCONNECTED,
    ): MacProtocol.PairingMessage {
        var closed = false
        val got: MacIncoming? = withTimeoutOrNull(timeoutMs) {
            var found: MacIncoming? = null
            while (found == null) {
                val n = transport.incoming.receiveCatching().getOrNull()
                if (n == null) { closed = true; break }
                if (n.uuid.equals(MacProtocol.PAIR_UUID, ignoreCase = true)) found = n
            }
            found
        }
        if (got == null) throw MacLinkException(if (closed) onClosed else onTimeout)
        return MacProtocol.decodePairing(got.value) ?: throw MacLinkException(MacLinkFailure.BAD_MESSAGE, "unparsable pairing message")
    }

    // ---- shared ----

    private suspend fun guarded(block: suspend () -> Unit): MacSyncResult {
        var failure: MacLinkFailure? = null
        try {
            block()
        } catch (e: MacLinkException) {
            failure = e.failure
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = MacLinkFailure.GATT_ERROR
        } finally {
            transport.close()
        }
        return MacSyncResult(recorded, store.lastSeq(), failure, historyRecords)
    }

    private fun notifySeq(v: ByteArray): Long? {
        if (v.size != 9 || v[0] != NOTIFY_TYPE) return null
        var s = 0L
        for (i in 1..8) s = (s shl 8) or (v[i].toLong() and 0xFF)
        return s
    }

    companion object {
        const val MTU = 247
        const val HISTORY_MARGIN_MS = 2_000L
    }
}

/**
 * Keeps a link up (the app is in the foreground): [MacLinkSession.sync] with hold, and after a drop connects again with a growing
 * pause. A connection that recorded something resets the pause. Stops at a terminal failure ([MacLinkFailure.terminal]) and
 * returns it; otherwise runs until cancelled.
 */
suspend fun holdMacLink(
    newSession: () -> MacLinkSession,
    preferredAddress: () -> String?,
    onResult: (MacSyncResult) -> Unit = {},
    backoffMs: List<Long> = listOf(2_000, 5_000, 15_000, 60_000),
    pause: suspend (Long) -> Unit = { delay(it) },
): MacSyncResult {
    var step = 0
    while (currentCoroutineContext().isActive) {
        val r = newSession().sync(preferredAddress(), hold = true)
        onResult(r)
        if (r.failure?.terminal == true) return r
        if (r.recorded > 0) step = 0
        pause(backoffMs[step.coerceAtMost(backoffMs.size - 1)])
        if (r.recorded == 0) step++
    }
    throw CancellationException("stopped")
}

/** Picks which advertising Mac to connect to while scanning (pure; the scanner feeds it candidates). */
object MacScanPicker {
    class Candidate(val address: String, val rssi: Int)

    /** How long to keep looking for the preferred address, or for a stronger one, before taking the best on offer. */
    const val GRACE_MS = 1_500L

    /** With several Macs: how long to hold out for a Mac that is not one of the others before settling for one of them (pairing only). */
    const val AVOID_GRACE_MS = 6_000L

    /**
     * The preferred address as soon as it is seen; otherwise after [GRACE_MS] the strongest signal; null to keep scanning.
     * [avoid] are the addresses of the other paired Macs: they are passed over, so a second Mac does not connect to the first one
     * (whose key would not authenticate), unless [allowAvoided] (pairing) and nothing else showed up within [AVOID_GRACE_MS].
     */
    fun pick(
        candidates: Collection<Candidate>, preferredAddress: String?, elapsedMs: Long,
        avoid: Set<String> = emptySet(), allowAvoided: Boolean = false,
    ): Candidate? {
        if (candidates.isEmpty()) return null
        if (preferredAddress != null) candidates.firstOrNull { it.address.equals(preferredAddress, ignoreCase = true) }?.let { return it }
        if (elapsedMs < GRACE_MS) return null
        val free = candidates.filter { c -> avoid.none { it.equals(c.address, ignoreCase = true) } }
        free.maxByOrNull { it.rssi }?.let { return it }
        return if (allowAvoided && elapsedMs >= AVOID_GRACE_MS) candidates.maxByOrNull { it.rssi } else null
    }
}
