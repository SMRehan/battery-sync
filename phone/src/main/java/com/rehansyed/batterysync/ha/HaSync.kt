package com.rehansyed.batterysync.ha

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.HomeAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * Reads the ticked Home Assistant sensors: every 15 minutes (WorkManager, needs a network), when the app opens or
 * comes back, and right after the picker is saved. Each sync reads the sensors' current states and their history
 * since the last good sync (10 days for a newly ticked one) and stores the readings under Home Assistant's own times.
 */
object HaSync {
    private const val PERIODIC = "home-assistant-poll"
    private const val NOW = "home-assistant-poll-now"
    /** App-open syncs at most this often; the periodic one covers the rest. */
    const val OPEN_GAP_MS = 2 * 60_000L

    private val lock = Mutex()
    @Volatile private var lastOpenMs = 0L

    /** What a sync did, for the settings screen. */
    sealed interface Outcome {
        data object NotSetUp : Outcome
        data class Done(val devices: Int, val rows: Int) : Outcome
        data class Failed(val message: String) : Outcome
    }

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Queues the 15-minute sync while sensors are ticked and a token is saved; cancels it otherwise. */
    fun schedule(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!active(app)) {
            wm.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<HaPollWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** A sync soon (app open or resume), at most every [OPEN_GAP_MS]. */
    fun syncOnOpen(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        if (!active(app)) return
        synchronized(this) {
            if (nowMs - lastOpenMs < OPEN_GAP_MS && nowMs >= lastOpenMs) return
            lastOpenMs = nowMs
        }
        val request = OneTimeWorkRequestBuilder<HaPollWorker>().setConstraints(network).build()
        WorkManager.getInstance(app).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    private fun active(app: Context): Boolean =
        HaStore.get(app).current().let { it.configured && it.selections.isNotEmpty() } && HaTokenStore(app).hasToken

    /** One sync now. Safe to call from several places: syncs never overlap. */
    suspend fun syncNow(context: Context, nowMs: Long = System.currentTimeMillis()): Outcome = withContext(Dispatchers.IO) { lock.withLock {
        val app = context.applicationContext
        val store = HaStore.get(app)
        val config = store.current()
        val token = HaTokenStore(app).load()
        if (!config.configured || token == null || config.selections.isEmpty()) return@withLock Outcome.NotSetUp
        val client = HaClient(config.baseUrl, token)
        val repo = Repository.get(app)

        fun fail(message: String): Outcome {
            store.update { it.copy(lastError = message, lastErrorMs = nowMs) }
            return Outcome.Failed(message)
        }

        // Current states of every ticked sensor and its charging sensor.
        val current = mutableMapOf<String, HomeAssistant.HaState?>()
        for (id in HomeAssistant.entitiesToRead(config.selections)) {
            when (val r = client.state(id)) {
                is HaClient.Result.Ok -> current[id] = r.value
                is HaClient.Result.Failed -> return@withLock fail(r.message)
            }
        }
        // History since the last good sync, or 10 days for a newly ticked sensor. A failure here keeps the current states.
        val starts = config.selections.associate { it.entityId to HomeAssistant.historyStart(it, config.lastOkMs, nowMs) }
        val history = when (val r = client.history(starts.values.min(), nowMs, HomeAssistant.entitiesToRead(config.selections))) {
            is HaClient.Result.Ok -> r.value
            is HaClient.Result.Failed -> { Log.i(HaClient.TAG, "history skipped: ${r.problem}"); null }
        }

        var devices = 0
        var rows = 0
        val missing = mutableListOf<String>()
        for (sel in config.selections) {
            val level = current[sel.entityId]
            if (level == null) { missing += sel.name; continue }
            val charging = sel.chargingEntityId?.let { current[it] }
            // The same device as a Bluetooth device the phone keeps itself: fill that row in (newest reading wins).
            val target = sel.btAddress?.takeIf { repo.deviceSettings(it) != null } ?: HomeAssistant.deviceId(sel.entityId)
            val start = starts.getValue(sel.entityId)
            val fromHistory = history?.let {
                HomeAssistant.rows(it[sel.entityId].orEmpty(), sel.chargingEntityId?.let { c -> it[c] }, start, keepStart = !sel.backfilled)
            }.orEmpty()
            val last = repo.lastReading(target)?.let { Triple(it.timestampMs, it.level, it.chargeState) }
            rows += repo.recordHomeAssistant(target, sel.name, level, charging, fromHistory + HomeAssistant.currentRows(level, charging, last))
            devices++
        }
        val backfilled = history != null
        store.update { c ->
            c.copy(
                selections = c.selections.map { s -> if (backfilled && current[s.entityId] != null) s.copy(backfilled = true) else s },
                // History is read from here next time, so it moves on only when history was read too.
                lastOkMs = if (missing.isEmpty() && backfilled) nowMs else c.lastOkMs,
                lastError = if (missing.isEmpty()) null else "Home Assistant no longer has ${missing.joinToString()}. Check the entity in Home Assistant, or open Choose devices and save to drop it.",
                lastErrorMs = if (missing.isEmpty()) c.lastErrorMs else nowMs,
            )
        }
        Log.i(HaClient.TAG, "sync: $devices devices, $rows new rows")
        Outcome.Done(devices, rows)
    } }

    /** Forgets everything about Home Assistant: token, address, ticked sensors, their device rows and history. */
    suspend fun remove(context: Context) {
        val app = context.applicationContext
        val store = HaStore.get(app)
        val repo = Repository.get(app)
        for (sel in store.current().selections) forget(repo, sel)
        HaTokenStore(app).clear()
        store.clear()
        schedule(app)
    }

    /** One sensor unticked: its device row and the rows Home Assistant added. */
    suspend fun forget(repo: Repository, sel: HomeAssistant.Selection) {
        repo.forgetHomeAssistant(HomeAssistant.deviceId(sel.entityId))
        sel.btAddress?.let { repo.forgetHomeAssistant(it) }
    }
}

class HaPollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // A failed sync is recorded for the settings screen; the next period tries again, so no retry storm.
        runCatching { HaSync.syncNow(applicationContext) }
        return Result.success()
    }
}
