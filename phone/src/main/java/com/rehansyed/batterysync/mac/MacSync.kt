package com.rehansyed.batterysync.mac

import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
import com.rehansyed.batterysync.shared.PhoneSnapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** [MacLinkStore] over the app's [MacPairingStore]. */
class PairingStoreAdapter(private val store: MacPairingStore) : MacLinkStore {
    override fun key(): ByteArray? = store.get()?.key
    override fun phoneId(): ByteArray = store.phoneId()
    override fun lastSeq(): Long = store.lastSeq()
    override fun acceptSeq(seq: Long): Boolean = store.acceptSeq(seq)
    override fun savePairing(key: ByteArray, macName: String, macId: String?) = store.save(key, macName, macId)
    override fun updateIdentity(macId: String?, macName: String?) = store.updateIdentity(macId, macName)
    override fun macId(): String? = store.get()?.macId
    override fun historyCursor(): Long = store.historyCursor()
    override fun setHistoryCursor(ms: Long) = store.setHistoryCursor(ms)
}

/** What the Settings row shows: whether a Mac is paired, its name, when the last snapshot was recorded and why the last try failed (if it did). */
data class MacStatus(val paired: Boolean, val name: String?, val lastSyncMs: Long, val failure: MacLinkFailure?)

/**
 * The phone's Mac link as the rest of the app sees it (one per process): a one-shot [syncOnce] (the 15 minute job, app start),
 * a link held open while the app is in the foreground ([setForeground]), [startPairing] for the Add Mac screen and [forget].
 * Only one Bluetooth exchange runs at a time ([gate]); a one-shot that finds it taken returns [MacLinkFailure.BUSY].
 */
class MacSync private constructor(private val app: Context) {
    private val pairingStore = MacPairingStore(app)
    private val prefs = app.getSharedPreferences("mac-sync", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val store = PairingStoreAdapter(pairingStore)
    private val sink = MacSnapshotSink { snapshot, sentAtMs -> Repository.get(app).recordMacSnapshot(snapshot, sentAtMs, System.currentTimeMillis()) }
    private val historySink = MacHistorySink { macId, records -> Repository.get(app).recordMacHistory(macId, records, System.currentTimeMillis()) }

    /** The phone and its devices for the Mac's status window (section 4c): due at most once a minute, or when unchanged every 15 min. */
    private val phoneSource = PhoneSnapshotSource { key ->
        val now = System.currentTimeMillis()
        // One Mac today: other Macs' rows are relayed once the phone knows which Mac supplied a row (macOf, N-Mac work).
        val doc = PhoneSnapshot.build(Repository.get(app).devices.first(), now, recipientMacId = pairingStore.get()?.macId)
        val fp = PhoneSnapshot.fingerprint(doc)
        if (doc.phone == null || !PhoneSnapshot.shouldSend(prefs.getLong(KEY_PHONE_SENT, 0L), prefs.getString(KEY_PHONE_FP, null), fp, now)) return@PhoneSnapshotSource null
        val frame = PhoneSnapshot.frame(key, pairingStore.nextPhoneSeq(now), now, doc).first
        PhoneFrame(frame) { prefs.edit().putLong(KEY_PHONE_SENT, now).putString(KEY_PHONE_FP, fp).apply() }
    }

    /** One session; held links may spend longer on history (the app is open and the link stays up anyway). */
    private fun session(transport: BleMacTransport, historyBudgetMs: Long = MacLinkTiming().historyBudgetMs) =
        MacLinkSession(transport, store, sink, MacLinkTiming(historyBudgetMs = historyBudgetMs), historySink, phoneSnapshot = phoneSource)

    private val _status = MutableStateFlow(readStatus())
    val status: StateFlow<MacStatus> get() = _status

    @Volatile private var foreground = false
    private var holdJob: Job? = null
    private var pairingActive = false
    @Volatile private var lastTransport: BleMacTransport? = null

    private fun readStatus(): MacStatus {
        val p = pairingStore.get()
        val failure = prefs.getString(KEY_FAILURE, null)?.let { n -> runCatching { MacLinkFailure.valueOf(n) }.getOrNull() }
        return MacStatus(p != null, p?.macName, if (p == null) 0L else prefs.getLong(KEY_LAST_SYNC, 0L), if (p == null) null else failure)
    }

    fun refresh() { _status.value = readStatus() }

    private fun preferredAddress(): String? = prefs.getString(KEY_ADDRESS, null)

    /** Bookkeeping after any attempt: the last-sync time moves only when a snapshot was recorded; a busy skip says nothing. */
    private fun note(r: MacSyncResult, transport: BleMacTransport?, nowMs: Long = System.currentTimeMillis()) {
        if (r.failure == MacLinkFailure.BUSY) return
        val e = prefs.edit()
        if (r.recorded > 0) {
            e.putLong(KEY_LAST_SYNC, nowMs)
            transport?.peerAddress?.let { e.putString(KEY_ADDRESS, it) }
        }
        // A drop after good data (a held link ending) is not a problem to show; a failed attempt with nothing recorded is.
        if (r.recorded > 0 && r.failure != MacLinkFailure.BAD_SIGNATURE) e.remove(KEY_FAILURE)
        else if (r.failure != null) e.putString(KEY_FAILURE, r.failure.name)
        e.apply()
        refresh()
        Log.d(TAG, "sync recorded=${r.recorded} history=${r.historyRecords} failure=${r.failure}")
    }

    private fun newTransport(scanTimeoutMs: Long, opTimeoutMs: Long, mode: Int = ScanSettings.SCAN_MODE_BALANCED): BleMacTransport =
        BleMacTransport(app, mode, scanTimeoutMs, opTimeoutMs).also { lastTransport = it }

    /**
     * One connection with a time budget: connect, authenticate, read one snapshot, record, disconnect. No wake lock: it runs inside
     * the job or service that called it. [minGapMs] skips it (BUSY) when a snapshot was recorded more recently than that.
     */
    suspend fun syncOnce(budgetMs: Long = 20_000, minGapMs: Long = 0): MacSyncResult {
        if (!pairingStore.isPaired) return MacSyncResult(0, 0, MacLinkFailure.NOT_PAIRED)
        val now = System.currentTimeMillis()
        if (minGapMs > 0 && now - prefs.getLong(KEY_LAST_SYNC, 0L) < minGapMs) return MacSyncResult(0, pairingStore.lastSeq(), MacLinkFailure.BUSY)
        if (!gate.tryLock()) return MacSyncResult(0, pairingStore.lastSeq(), MacLinkFailure.BUSY)
        try {
            val transport = newTransport(scanTimeoutMs = minOf(8_000, budgetMs / 2), opTimeoutMs = 6_000)
            // History gets at most 8 s and stops 2 s before the budget ends; a timeout still reports a snapshot it recorded.
            val session = session(transport)
            val r = withTimeoutOrNull(budgetMs) { session.sync(preferredAddress(), deadlineMs = now + budgetMs) } ?: session.partial(MacLinkFailure.TIMEOUT)
            note(r, transport)
            return r
        } finally {
            gate.unlock()
        }
    }

    /** The app came to the foreground (true) or left it (false): hold a notify-driven link while it is shown, drop it when it is not. */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) startHold() else stopHold()
    }

    @Synchronized
    private fun startHold() {
        if (!foreground || pairingActive || holdJob?.isActive == true || !pairingStore.isPaired) return
        if (!BleMacTransport.supported() || !BleMacTransport.hasPermissions(app)) return
        holdJob = scope.launch {
            gate.withLock {
                holdMacLink(
                    newSession = { session(newTransport(scanTimeoutMs = 15_000, opTimeoutMs = 8_000), historyBudgetMs = 60_000) },
                    preferredAddress = ::preferredAddress,
                    onResult = { note(it, lastTransport) },
                )
            }
        }
    }

    @Synchronized
    private fun stopHold() {
        holdJob?.cancel()
        holdJob = null
    }

    /** The Add Mac screen's handle: [state] to draw, [decide] with the user's answer to the code, [cancel] to leave. */
    inner class PairHandle internal constructor() {
        private val _state = MutableStateFlow<MacPairState>(MacPairState.Idle)
        val state: StateFlow<MacPairState> get() = _state
        private val decision = CompletableDeferred<Boolean>()
        private var job: Job? = null

        internal fun start() {
            job = scope.launch {
                synchronized(this@MacSync) { pairingActive = true }
                val running = holdJob
                stopHold()
                running?.cancelAndJoin()
                try {
                    gate.withLock {
                        val transport = newTransport(scanTimeoutMs = 25_000, opTimeoutMs = 10_000, mode = ScanSettings.SCAN_MODE_LOW_LATENCY)
                        val end = session(transport).pair({ _state.value = it }) { decision.await() }
                        if (end is MacPairState.Paired) {
                            val synced = pairingStore.lastSeq() > 0
                            prefs.edit().apply {
                                remove(KEY_FAILURE)
                                putLong(KEY_LAST_SYNC, if (synced) System.currentTimeMillis() else 0L)
                                transport.peerAddress?.let { putString(KEY_ADDRESS, it) }
                            }.apply()
                            refresh()
                            MacSyncWorker.schedule(app)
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

    /** Starts a pairing, or reports the reason it cannot start. The handle's state begins at Scanning. */
    fun startPairing(): PairHandle = PairHandle().also { it.start() }

    /** Forgets the Mac: stops the link and the job, deletes the key and the bookkeeping. Its devices stay in the list until they go stale. */
    fun forget() {
        stopHold()
        pairingStore.clear()
        prefs.edit().clear().apply()
        MacSyncWorker.cancel(app)
        refresh()
    }

    companion object {
        private const val TAG = "MacLink"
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

/** The 15 minute Mac sync (WorkManager periodic work, the shortest period it allows): one [MacSync.syncOnce] with a 20 s budget. */
class MacSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = MacPairingStore(applicationContext)
        if (!store.isPaired) { cancel(applicationContext); return Result.success() }
        runCatching { MacSync.get(applicationContext).syncOnce(budgetMs = BUDGET_MS) }
        // Failures are in the status the Settings row shows; a retry with WorkManager's backoff would only burn battery.
        return Result.success()
    }

    companion object {
        const val NAME = "mac_sync"
        const val BUDGET_MS = 20_000L
        const val PERIOD_MIN = 15L

        /** Keeps the queued job when there is one; call on app start (when a Mac is paired) and after pairing. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MacSyncWorker>(PERIOD_MIN, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
