package com.rehansyed.batterysync.mac

import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import com.rehansyed.batterysync.data.Repository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.shared.PhoneSnapshot
import com.rehansyed.batterysync.shared.PollBackoff
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * [MacLinkStore] over the app's [MacPairingStore] for ONE Mac: [slot] is that Mac's pairing (null until a pairing is saved by
 * [savePairing]; the first snapshot then names it and the slot follows).
 */
class PairingStoreAdapter(private val store: MacPairingStore, slot: String? = null) : MacLinkStore {
    @Volatile var slot: String? = slot
        private set

    private fun rec() = slot?.let(store::bySlot)
    override fun key(): ByteArray? = rec()?.key
    override fun phoneId(): ByteArray = store.phoneId()
    override fun lastSeq(): Long = rec()?.lastSeq ?: 0L
    override fun acceptSeq(seq: Long): Boolean = slot?.let { store.acceptSeq(it, seq) } ?: false
    override fun savePairing(key: ByteArray, macName: String, macId: String?) { slot = store.save(key, macName, macId) }
    override fun updateIdentity(macId: String?, macName: String?) { slot = slot?.let { store.updateIdentity(it, macId, macName) } }
    override fun macId(): String? = rec()?.macId
    override fun historyCursor(): Long = rec()?.historyCursor ?: 0L
    override fun setHistoryCursor(ms: Long) { slot?.let { store.setHistoryCursor(it, ms) } }
}

/** One paired Mac as the Macs card and the Devices list see it. [slot] identifies the pairing; [macId] is null until the first snapshot. */
data class MacLink(
    val slot: String,
    val macId: String?,
    val name: String,
    val lastSyncMs: Long,
    val failure: MacLinkFailure?,
    /** A Mac without a battery (Mac mini), once its snapshot said so. */
    val desktop: Boolean?,
)

/**
 * What the Macs card shows: whether a Mac is paired, its name, when the last snapshot was recorded and why the last try failed (if it did).
 * With several Macs [name] lists them, [lastSyncMs] is the newest and [macs] has each one.
 */
data class MacStatus(val paired: Boolean, val name: String?, val lastSyncMs: Long, val failure: MacLinkFailure?, val macs: List<MacLink> = emptyList())

/**
 * The phone's Mac links as the rest of the app sees them (one per process), for every paired Mac: a one-shot [syncOnce] (the 15 minute job,
 * app start) that visits each Mac in turn, a link held open per Mac while the app is in the foreground ([setForeground]), [startPairing]
 * for the Add Mac screen and [forget]. Each Mac has its own link, key and gate: a one-shot that finds a Mac's gate taken skips it
 * ([MacLinkFailure.BUSY]). Pairing stops every held link while it runs.
 */
class MacSync private constructor(private val app: Context) {
    private val pairingStore = MacPairingStore(app)
    private val prefs = app.getSharedPreferences("mac-sync", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gates = ConcurrentHashMap<String, Mutex>()
    /** Per Mac: unreachable results in a row and the time of the last attempt, for the 15-minute job's back-off ([PollBackoff]). */
    private val backoffPrefs = app.getSharedPreferences("mac-backoff", Context.MODE_PRIVATE)

    init { migrateSyncPrefs() }

    private fun gate(slot: String): Mutex = gates.getOrPut(slot) { Mutex() }

    /** The sync bookkeeping the single-Mac build kept in `mac-sync` moves onto the one pairing it belonged to, once. */
    private fun migrateSyncPrefs() {
        if (!prefs.contains(KEY_LAST_SYNC) && !prefs.contains(KEY_ADDRESS) && !prefs.contains(KEY_FAILURE) && !prefs.contains(KEY_PHONE_SENT)) return
        val only = pairingStore.all().singleOrNull()
        if (only != null) {
            pairingStore.update(only.slot) {
                it.copy(
                    lastSyncMs = it.lastSyncMs.takeIf { t -> t > 0 } ?: prefs.getLong(KEY_LAST_SYNC, 0L),
                    address = it.address ?: prefs.getString(KEY_ADDRESS, null),
                    failure = it.failure ?: prefs.getString(KEY_FAILURE, null),
                    phoneSentMs = it.phoneSentMs.takeIf { t -> t > 0 } ?: prefs.getLong(KEY_PHONE_SENT, 0L),
                    phoneFingerprint = it.phoneFingerprint ?: prefs.getString(KEY_PHONE_FP, null),
                )
            }
        }
        prefs.edit().clear().apply()
    }

    /** The Mac that supplied [s]: its stored attribution, else (rows from before the phone kept one) the first paired Mac. */
    private fun macOf(s: com.rehansyed.batterysync.shared.BatteryState, pairings: List<MacPairing>): PhoneSnapshot.MacRef? {
        val id = s.viaMacId ?: pairings.firstNotNullOfOrNull { it.macId } ?: return null
        return PhoneSnapshot.MacRef(id, s.viaMacName ?: pairings.firstOrNull { it.macId == id }?.name ?: "Mac")
    }

    private fun sinkFor(link: PairingStoreAdapter) = MacSnapshotSink { snapshot, sentAtMs ->
        Repository.get(app).recordMacSnapshot(snapshot, sentAtMs, System.currentTimeMillis())
        // A Mac that reports no battery (Mac mini) draws as a desktop.
        snapshot.mac?.let { info -> link.slot?.let { slot -> pairingStore.update(slot) { it.copy(desktop = MacMerge.isDesktop(info)) } } }
    }

    private val historySink = MacHistorySink { macId, records -> Repository.get(app).recordMacHistory(macId, records, System.currentTimeMillis()) }

    /**
     * The phone and its devices for one Mac's status window (section 4c), built once per recipient Mac so it never gets its own rows back
     * and does get the other Macs'. Due at most once a minute per Mac, or when unchanged every 15 min.
     */
    private fun phoneSourceFor(link: PairingStoreAdapter) = PhoneSnapshotSource { key ->
        val now = System.currentTimeMillis()
        val rec = link.slot?.let(pairingStore::bySlot) ?: return@PhoneSnapshotSource null
        val pairings = pairingStore.all()
        val doc = PhoneSnapshot.build(Repository.get(app).devices.first(), now, recipientMacId = rec.macId) { macOf(it, pairings) }
        val fp = PhoneSnapshot.fingerprint(doc)
        if (doc.phone == null || !PhoneSnapshot.shouldSend(rec.phoneSentMs, rec.phoneFingerprint, fp, now)) return@PhoneSnapshotSource null
        val frames = PhoneSnapshot.frames(key, pairingStore.nextPhoneSeq(now), now, doc).frames
        val slot = rec.slot
        PhoneFrame(frames.first(), frames.drop(1)) { pairingStore.update(link.slot ?: slot) { it.copy(phoneSentMs = now, phoneFingerprint = fp) } }
    }

    /** One session for one Mac; held links may spend longer on history (the app is open and the link stays up anyway). */
    private fun session(transport: BleMacTransport, link: PairingStoreAdapter, historyBudgetMs: Long = MacLinkTiming().historyBudgetMs) =
        MacLinkSession(transport, link, sinkFor(link), MacLinkTiming(historyBudgetMs = historyBudgetMs), historySink, phoneSnapshot = phoneSourceFor(link))

    private val _status = MutableStateFlow(readStatus())
    val status: StateFlow<MacStatus> get() = _status

    @Volatile private var foreground = false
    private val holds = ConcurrentHashMap<String, Job>()
    @Volatile private var pairingActive = false

    private fun readStatus(): MacStatus {
        val macs = pairingStore.all().map { p ->
            MacLink(p.slot, p.macId, p.name.ifBlank { "Mac" }, p.lastSyncMs, p.failure?.let { n -> runCatching { MacLinkFailure.valueOf(n) }.getOrNull() }, p.desktop)
        }
        return MacStatus(
            macs.isNotEmpty(), macs.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name },
            macs.maxOfOrNull { it.lastSyncMs } ?: 0L, macs.firstNotNullOfOrNull { it.failure }, macs,
        )
    }

    fun refresh() { _status.value = readStatus() }

    /** The addresses of the other paired Macs, passed over while looking for [slot]'s. */
    private fun otherAddresses(slot: String?): Set<String> = pairingStore.all().filter { it.slot != slot }.mapNotNull { it.address }.toSet()

    /** Bookkeeping after any attempt: the last-sync time moves only when a snapshot was recorded; a busy skip says nothing. */
    private fun note(r: MacSyncResult, link: PairingStoreAdapter, transport: BleMacTransport?, nowMs: Long = System.currentTimeMillis()) {
        if (r.failure == MacLinkFailure.BUSY) return
        val slot = link.slot ?: return
        noteReach(slot, r, nowMs)
        pairingStore.update(slot) { p ->
            var next = p
            if (r.recorded > 0) next = next.copy(lastSyncMs = nowMs, address = transport?.peerAddress ?: next.address)
            // A drop after good data (a held link ending) is not a problem to show; a failed attempt with nothing recorded is.
            next = when {
                r.recorded > 0 && r.failure != MacLinkFailure.BAD_SIGNATURE -> next.copy(failure = null)
                r.failure != null -> next.copy(failure = r.failure.name)
                else -> next
            }
            next
        }
        refresh()
        Log.d(TAG, "sync ${pairingStore.bySlot(slot)?.name} recorded=${r.recorded} history=${r.historyRecords} failure=${r.failure}")
    }

    private fun newTransport(scanTimeoutMs: Long, opTimeoutMs: Long, mode: Int = ScanSettings.SCAN_MODE_BALANCED, avoid: Set<String> = emptySet(), allowAvoided: Boolean = false): BleMacTransport =
        BleMacTransport(app, mode, scanTimeoutMs, opTimeoutMs, avoid, allowAvoided)

    /**
     * One connection per paired Mac, each with a time budget of [budgetMs]: connect, authenticate, read one snapshot, record, disconnect.
     * No wake lock: it runs inside the job or service that called it. [minGapMs] skips a Mac (BUSY) whose snapshot was recorded more
     * recently than that. The result adds up the Macs; its failure is the first one, and only when nothing was recorded at all.
     */
    suspend fun syncOnce(budgetMs: Long = 20_000, minGapMs: Long = 0, backoff: Boolean = false): MacSyncResult {
        val recs = pairingStore.all()
        if (recs.isEmpty()) return MacSyncResult(0, 0, MacLinkFailure.NOT_PAIRED)
        var recorded = 0
        var history = 0
        var lastSeq = 0L
        var failure: MacLinkFailure? = null
        var attempted = false
        for (rec in recs) {
            val r = syncMac(rec.slot, budgetMs, minGapMs, backoff)
            if (r.failure == MacLinkFailure.BUSY) { lastSeq = maxOf(lastSeq, r.lastSeq); continue }
            attempted = true
            recorded += r.recorded; history += r.historyRecords; lastSeq = maxOf(lastSeq, r.lastSeq)
            if (failure == null) failure = r.failure
        }
        if (!attempted) return MacSyncResult(0, lastSeq, MacLinkFailure.BUSY)
        return MacSyncResult(recorded, lastSeq, if (recorded > 0) null else failure, history)
    }

    /** The unreachable-in-a-row count and the last attempt time of [slot]. */
    private fun backoffOf(slot: String): Pair<Int, Long> = backoffPrefs.getInt("$slot.fails", 0) to backoffPrefs.getLong("$slot.at", 0L)

    /** Counts an attempt: a recorded snapshot clears the count, a Mac that could not be reached adds to it, anything else leaves it. */
    private fun noteReach(slot: String, r: MacSyncResult, nowMs: Long) {
        val unreachable = r.recorded == 0 && r.failure in UNREACHABLE
        val fails = when {
            r.recorded > 0 -> 0
            unreachable -> backoffOf(slot).first + 1
            else -> backoffOf(slot).first
        }
        backoffPrefs.edit().putInt("$slot.fails", fails).putLong("$slot.at", nowMs).apply()
    }

    private suspend fun syncMac(slot: String, budgetMs: Long, minGapMs: Long, backoff: Boolean): MacSyncResult {
        val rec = pairingStore.bySlot(slot) ?: return MacSyncResult(0, 0, MacLinkFailure.NOT_PAIRED)
        val now = System.currentTimeMillis()
        // A Mac that has been out of reach for a while is not scanned for on every tick (a skip says nothing, like a busy one).
        if (backoff && backoffOf(slot).let { (fails, at) -> PollBackoff.inWait(fails, at, now) }) return MacSyncResult(0, rec.lastSeq, MacLinkFailure.BUSY)
        if (minGapMs > 0 && now - rec.lastSyncMs < minGapMs) return MacSyncResult(0, rec.lastSeq, MacLinkFailure.BUSY)
        if (pairingActive) return MacSyncResult(0, rec.lastSeq, MacLinkFailure.BUSY)
        val mutex = gate(slot)
        if (!mutex.tryLock()) return MacSyncResult(0, rec.lastSeq, MacLinkFailure.BUSY)
        try {
            val link = PairingStoreAdapter(pairingStore, slot)
            val transport = newTransport(scanTimeoutMs = minOf(8_000, budgetMs / 2), opTimeoutMs = 6_000, avoid = otherAddresses(slot))
            // History gets at most 8 s and stops 2 s before the budget ends; a timeout still reports a snapshot it recorded.
            val session = session(transport, link)
            val r = withTimeoutOrNull(budgetMs) { session.sync(rec.address, deadlineMs = now + budgetMs) } ?: session.partial(MacLinkFailure.TIMEOUT)
            note(r, link, transport)
            return r
        } finally {
            mutex.unlock()
        }
    }

    /** The app came to the foreground (true) or left it (false): hold a notify-driven link to every Mac while it is shown, drop them when it is not. */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) startHold() else stopHold()
    }

    @Synchronized
    private fun startHold() {
        if (!foreground || pairingActive) return
        if (!BleMacTransport.supported() || !BleMacTransport.hasPermissions(app)) return
        for (rec in pairingStore.all()) {
            if (holds[rec.slot]?.isActive == true) continue
            holds[rec.slot] = scope.launch { holdOne(rec.slot) }
        }
    }

    private suspend fun holdOne(startSlot: String) {
        var slot = startSlot
        var link: PairingStoreAdapter? = null
        var transport: BleMacTransport? = null
        gate(slot).withLock {
            holdMacLink(
                newSession = {
                    val l = PairingStoreAdapter(pairingStore, slot)
                    val t = newTransport(scanTimeoutMs = 15_000, opTimeoutMs = 8_000, avoid = otherAddresses(slot))
                    link = l; transport = t
                    session(t, l, historyBudgetMs = 60_000)
                },
                preferredAddress = { pairingStore.bySlot(slot)?.address },
                onResult = { r -> link?.let { l -> note(r, l, transport); l.slot?.let { slot = it } } },
            )
        }
    }

    @Synchronized
    private fun stopHold() {
        holds.values.forEach { it.cancel() }
        holds.clear()
    }

    /** The Add Mac screen's handle: [state] to draw, [decide] with the user's answer to the code, [cancel] to leave. */
    inner class PairHandle internal constructor(private val replaceMacId: String?) {
        private val _state = MutableStateFlow<MacPairState>(MacPairState.Idle)
        val state: StateFlow<MacPairState> get() = _state
        private val decision = CompletableDeferred<Boolean>()
        private var job: Job? = null

        internal fun start() {
            job = scope.launch {
                synchronized(this@MacSync) { pairingActive = true }
                val running = holds.values.toList()
                stopHold()
                running.forEach { it.cancelAndJoin() }
                val link = PairingStoreAdapter(pairingStore)
                try {
                    // Pairing a new Mac: no other paired Mac's address is wanted (it would only show a request on the wrong Mac), but the
                    // Mac being paired again may be the only one there. Waits for any one-shot sync that already runs.
                    run {
                        val avoid = pairingStore.all().filter { it.macId == null || it.macId != replaceMacId }.mapNotNull { it.address }.toSet()
                        val transport = newTransport(scanTimeoutMs = 25_000, opTimeoutMs = 10_000, mode = ScanSettings.SCAN_MODE_LOW_LATENCY, avoid = avoid, allowAvoided = true)
                        val end = session(transport, link).pair({ _state.value = it }) { decision.await() }
                        if (end is MacPairState.Paired) {
                            val slot = link.slot
                            if (slot != null) {
                                val synced = pairingStore.lastSeq(slot) > 0
                                pairingStore.update(slot) { it.copy(failure = null, lastSyncMs = if (synced) System.currentTimeMillis() else 0L, address = transport.peerAddress ?: it.address) }
                            }
                            refresh()
                            com.rehansyed.batterysync.sync.PeriodicSync.ensure(app)
                        }
                    }
                } finally {
                    synchronized(this@MacSync) { pairingActive = false }
                    startHold()
                }
            }
        }

        /** The user's answer to "does this code match?". */
        fun decide(match: Boolean) { decision.complete(match) }

        /** Leaves the screen: drops the link and forgets the exchange. */
        fun cancel() {
            decision.complete(false)
            job?.cancel()
        }
    }

    /**
     * Starts a pairing of another Mac (or [replaceMacId] again, after "Add again"), or reports the reason it cannot start.
     * The handle's state begins at Scanning.
     */
    fun startPairing(replaceMacId: String? = null): PairHandle = PairHandle(replaceMacId).also { it.start() }

    /** Forgets one Mac ([macIdOrSlot]): stops its link, deletes its key and bookkeeping. Its devices stay in the list until they go stale. The other Macs go on. */
    fun forget(macIdOrSlot: String) {
        val rec = pairingStore.all().firstOrNull { it.slot == macIdOrSlot || it.macId == macIdOrSlot }
        rec?.let { holds.remove(it.slot)?.cancel() }
        pairingStore.forget(macIdOrSlot)
        if (!pairingStore.isPaired) com.rehansyed.batterysync.sync.PeriodicSync.ensure(app)
        refresh()
    }

    /** Forgets every Mac. */
    fun forgetAll() {
        pairingStore.all().forEach { forget(it.slot) }
    }

    companion object {
        private const val TAG = "MacLink"
        /** Results that mean the Mac was not there to talk to (asleep, away, Bluetooth off at its end). */
        private val UNREACHABLE = setOf(MacLinkFailure.NOT_FOUND, MacLinkFailure.CONNECT_FAILED, MacLinkFailure.TIMEOUT, MacLinkFailure.GATT_ERROR, MacLinkFailure.DISCONNECTED)
        private const val KEY_LAST_SYNC = "lastSyncMs"
        private const val KEY_FAILURE = "failure"
        private const val KEY_ADDRESS = "address"
        private const val KEY_PHONE_SENT = "phoneSentMs"
        private const val KEY_PHONE_FP = "phoneFingerprint"

        @Volatile @android.annotation.SuppressLint("StaticFieldLeak") // holds the application context only
        private var instance: MacSync? = null

        fun get(context: Context): MacSync = instance ?: synchronized(this) {
            instance ?: MacSync(context.applicationContext).also { instance = it }
        }
    }
}
