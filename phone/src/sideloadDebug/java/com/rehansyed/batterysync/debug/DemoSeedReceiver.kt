package com.rehansyed.batterysync.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.rehansyed.batterysync.BuildConfig
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.ha.HaStore
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.widget.WidgetUpdater
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.FullSince
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * DEBUG ONLY (sideloadDebug source set; the manifest entry lives in src/sideloadDebug, so release and play builds contain
 * neither this class nor the receiver). Seeds realistic devices and history so the notification, the widgets and the Devices page
 * can be photographed on an emulator. Protected by android.permission.DUMP, which only the adb shell holds.
 *
 *   adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED \
 *       --es scenario notification --ei count 6
 *
 * Extras: `scenario` notification (default) | full | sources | ha | clear; `count` 1..6 other devices (1, 3 or 6; sources: 1..10, default 10:
 * two Macs, Home Assistant and the rest of the Round 5 data); `charging_phone` (--ez, default
 * false) and `level` (--ei, optional) shape the phone's seeded history. The live phone level is the system's: set it with
 * `adb shell dumpsys battery set level 54` (and `set ac 1` / `reset`). See docs/demo-seed.md.
 */
class DemoSeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DemoSeed.ACTION) return
        val scenario = DemoSeed.Scenario.parse(intent.getStringExtra("scenario"))
        if (scenario == null) {
            Log.w(TAG, "unknown scenario '${intent.getStringExtra("scenario")}': use notification, full, sources, ha or clear")
            resultData = "unknown scenario"
            return
        }
        val extras = intent.extras
        val count = extras.int("count") ?: if (scenario == DemoSeed.Scenario.SOURCES) DemoSeed.MAX_SOURCES_COUNT else 6
        val charging = extras.flag("charging_phone") ?: false
        val level = extras.int("level")
        val app = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                val summary = seed(app, scenario, count, charging, level)
                Log.i(TAG, summary)
                pending.resultData = summary
            } catch (e: Exception) {
                Log.e(TAG, "seed failed", e)
                pending.resultData = "failed: ${e.message}"
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun seed(context: Context, scenario: DemoSeed.Scenario, count: Int, chargingPhone: Boolean, phoneLevel: Int?): String {
        val dao = BatteryDatabase.get(context).dao()
        // Every run starts clean, so seeding twice (or with another count) never leaves stale demo devices behind.
        for (id in DemoSeed.CLEAR_IDS) {
            dao.deleteReadingsFrom(id, DemoSeed.SOURCE_DEMO)
            if (scenario == DemoSeed.Scenario.HA || scenario == DemoSeed.Scenario.CLEAR) dao.deleteReadingsFrom(id, Source.HOME_ASSISTANT.name)
            if (id != DemoSeed.PHONE_ID) dao.deleteDevice(id)
        }
        clearOutsideTheDatabase(context)
        // The links scenario starts without links, picked icons or turned-down suggestions of an earlier run (a debug build on an emulator).
        if (scenario == DemoSeed.Scenario.LINKS || scenario == DemoSeed.Scenario.CLEAR) { dao.deleteAllLinks(); dao.deleteAllIcons(); dao.deleteAllDismissed() }
        var seeded = 0
        if (scenario != DemoSeed.Scenario.CLEAR) {
            val plan = DemoSeed.plan(scenario, count, chargingPhone, phoneLevel, System.currentTimeMillis(), BuildConfig.VERSION_CODE.toLong(), BuildConfig.VERSION_NAME)
            val repo = Repository.get(context)
            dao.insertReadings(plan.phoneHistory)
            for (d in plan.devices) {
                repo.record(d.state, d.source, storeReading = false)
                dao.insertReadings(d.history)
                // A new Home Assistant device starts off the widgets (see Repository.recordHomeAssistant).
                if (HomeAssistant.isHaDevice(d.state.deviceId)) dao.setShowOnWidgets(d.state.deviceId, false)
                // Record re-estimates a rate from stored readings (and drops it for a device with a real current): keep the seeded one.
                if (d.state.drainPctPerHour != null) dao.device(d.state.deviceId)?.let { row ->
                    val stored = runCatching { Protocol.json.decodeFromString<BatteryState>(row.lastStateJson) }.getOrNull() ?: return@let
                    val pinned = stored.copy(drainPctPerHour = d.state.drainPctPerHour, rateEstimated = d.state.rateEstimated, rateAtMs = d.state.rateAtMs)
                    dao.upsertDevice(row.copy(lastStateJson = Protocol.json.encodeToString(pinned)))
                }
                seeded++
            }
            // "Full since" for the priority order (PrioritySignals reads it on the next redraw) and the Home Assistant settings.
            if (plan.fullSince.isNotEmpty()) {
                val signals = context.getSharedPreferences(PRIORITY_PREFS, Context.MODE_PRIVATE)
                signals.edit().putString(KEY_FULL_SINCE, FullSince.encode(FullSince.decode(signals.getString(KEY_FULL_SINCE, null)) + plan.fullSince)).commit()
            }
            plan.ha?.let { ha ->
                HaStore.get(context).update { it.copy(baseUrl = ha.baseUrl, selections = ha.selections, lastOkMs = ha.lastOkMs, lastError = null, lastErrorMs = 0L, linksVersion = HaStore.LINKS_VERSION) }
            }
        }
        MonitorService.requestPush(context, urgent = true)
        WidgetUpdater.update(context)
        return if (scenario == DemoSeed.Scenario.CLEAR) "cleared demo data" else "seeded $seeded devices (${scenario.name.lowercase()})"
    }

    /** Removes the seeded "full since" entries and the demo Home Assistant settings (a real Home Assistant setup is never touched). */
    private fun clearOutsideTheDatabase(context: Context) {
        val signals = context.getSharedPreferences(PRIORITY_PREFS, Context.MODE_PRIVATE)
        val before = FullSince.decode(signals.getString(KEY_FULL_SINCE, null))
        val after = before.filterKeys { it !in DemoSeed.CLEAR_IDS }
        if (after != before) signals.edit().putString(KEY_FULL_SINCE, FullSince.encode(after)).commit()
        val ha = HaStore.get(context)
        if (ha.current().baseUrl == DemoSeed.DEMO_HA_URL) ha.clear()
    }

    // `--es count 3` arrives as a string: accept it as well as `--ei count 3`.
    private fun Bundle?.int(key: String): Int? = this?.get(key)?.toString()?.trim()?.toIntOrNull()
    private fun Bundle?.flag(key: String): Boolean? = this?.get(key)?.toString()?.trim()?.lowercase()?.let { it == "true" || it == "1" }

    private companion object {
        const val TAG = "DemoSeed"
        // PrioritySignals' own preferences file and key (private there).
        const val PRIORITY_PREFS = "priority-signals"
        const val KEY_FULL_SINCE = "fullSince"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
