package com.rehansyed.batterysync.ha

import android.content.Context
import android.os.Build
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
import com.rehansyed.batterysync.shared.HaLinks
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
        val config0 = store.current()
        val token = HaTokenStore(app).load()
        if (!config0.configured || token == null || config0.selections.isEmpty()) return@withLock Outcome.NotSetUp
        val client = HaClient(config0.baseUrl, token)
        val repo = Repository.get(app)
        val config = fillModels(client, store, migrateLinks(client, repo, store, config0))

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
        // Linked sensors whose device has no row yet are kept on their own row meanwhile and read in full again once it appears.
        val unlinkedYet = mutableSetOf<String>()
        for (sel in config.selections) {
            val level = current[sel.entityId]
            if (level == null) { missing += sel.name; continue }
            val charging = sel.chargingEntityId?.let { current[it] }
            val link = effectiveLink(sel, config)
            val target = if (link != null && repo.deviceSettings(link) != null) link else sel.ownRowId
            if (link != null && target == sel.ownRowId) unlinkedYet += sel.entityId
            // A sensor that is the same as a device battery-sync has no row of its own.
            if (target != sel.ownRowId && repo.deviceSettings(sel.ownRowId) != null) repo.forgetHomeAssistant(sel.ownRowId)
            val start = starts.getValue(sel.entityId)
            val fromHistory = history?.let {
                HomeAssistant.rows(it[sel.entityId].orEmpty(), sel.chargingEntityId?.let { c -> it[c] }, start, keepStart = !sel.backfilled)
            }.orEmpty()
            val last = repo.lastReading(target)?.let { Triple(it.timestampMs, it.level, it.chargeState) }
            rows += repo.recordHomeAssistant(target, sel.name, level, charging, fromHistory + HomeAssistant.currentRows(level, charging, last), nowMs, model = sel.model)
            devices++
        }
        val backfilled = history != null
        store.update { c ->
            c.copy(
                selections = c.selections.map { s -> if (backfilled && current[s.entityId] != null && s.entityId !in unlinkedYet) s.copy(backfilled = true) else s },
                // History is read from here next time, so it moves on only when history was read too.
                lastOkMs = if (missing.isEmpty() && backfilled) nowMs else c.lastOkMs,
                lastError = if (missing.isEmpty()) null else "Home Assistant no longer has ${missing.joinToString()}. Check the entity in Home Assistant, or open Choose devices and save to drop it.",
                lastErrorMs = if (missing.isEmpty()) c.lastErrorMs else nowMs,
            )
        }
        Log.i(HaClient.TAG, "sync: $devices devices, $rows new rows")
        Outcome.Done(devices, rows)
    } }

    /**
     * The device a sensor's readings go to: its link, or, for a sensor ticked before links existed and not matched yet
     * ([migrateLinks] could not reach Home Assistant's registry), the Bluetooth device it was already filling in.
     */
    internal fun effectiveLink(sel: HomeAssistant.Selection, config: HaConfig): String? =
        sel.linkedDeviceId ?: sel.btAddress.takeIf { config.linksVersion < HaStore.LINKS_VERSION }

    /**
     * One-time match of the sensors ticked before links existed to the devices battery-sync has ([HaLinks.migrate]): only the clear
     * cases are linked, the rest stay as they were. Needs Home Assistant's registry (device names and models); without it nothing
     * changes and the next sync tries again. Returns the config as it is afterwards.
     */
    private suspend fun migrateLinks(client: HaClient, repo: Repository, store: HaStore, config: HaConfig): HaConfig {
        if (config.linksVersion >= HaStore.LINKS_VERSION) return config
        val states = (client.states() as? HaClient.Result.Ok)?.value ?: return config
        val registry = client.registry() ?: return config
        val targets = HaLinks.targets(repo.currentDevices(), Build.MANUFACTURER, Build.MODEL)
        val migrated = HaLinks.migrate(config.selections, HomeAssistant.listing(states, registry).all, targets)
        // A sensor that moves from its own row to a device's: its own row and history are dropped, the history is read again for the device.
        val moved = HaLinks.changed(config.selections, migrated)
        for (sel in migrated.filter { it.entityId in moved }) forget(repo, sel)
        return store.update { c ->
            c.copy(
                selections = migrated.map { m -> if (m.entityId in moved) m.copy(backfilled = false) else m },
                linksVersion = HaStore.LINKS_VERSION,
            )
        }
    }

    /**
     * One-time read of the registry model of the sensors ticked before models were kept ([HomeAssistant.Selection.model]), so their rows can find
     * their rated figures. Needs the registry: without it nothing changes and the next sync tries again. Returns the config as it is afterwards.
     */
    private suspend fun fillModels(client: HaClient, store: HaStore, config: HaConfig): HaConfig {
        if (config.modelsVersion >= HaStore.MODELS_VERSION) return config
        val states = (client.states() as? HaClient.Result.Ok)?.value ?: return config
        val registry = client.registry() ?: return config
        val models = HomeAssistant.listing(states, registry).all.associate { it.entityId to it.model?.trim()?.takeIf { m -> m.isNotEmpty() } }
        return store.update { c ->
            c.copy(selections = c.selections.map { s -> s.copy(model = models[s.entityId] ?: s.model) }, modelsVersion = HaStore.MODELS_VERSION)
        }
    }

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
        repo.forgetHomeAssistant(sel.ownRowId)
        sel.linkedDeviceId?.let { repo.forgetHomeAssistant(it) }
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
