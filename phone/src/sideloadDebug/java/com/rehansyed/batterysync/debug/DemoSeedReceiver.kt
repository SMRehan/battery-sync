package com.rehansyed.batterysync.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.rehansyed.batterysync.BuildConfig
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.widget.WidgetUpdater
import com.rehansyed.batterysync.shared.HomeAssistant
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
 * Extras: `scenario` notification (default) | full | clear; `count` 1..6 other devices (1, 3 or 6); `charging_phone` (--ez, default
 * false) and `level` (--ei, optional) shape the phone's seeded history. The live phone level is the system's: set it with
 * `adb shell dumpsys battery set level 54` (and `set ac 1` / `reset`). See docs/demo-seed.md.
 */
class DemoSeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DemoSeed.ACTION) return
        val scenario = DemoSeed.Scenario.parse(intent.getStringExtra("scenario"))
        if (scenario == null) {
            Log.w(TAG, "unknown scenario '${intent.getStringExtra("scenario")}': use notification, full or clear")
            resultData = "unknown scenario"
            return
        }
        val extras = intent.extras
        val count = extras.int("count") ?: 6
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
            if (id != DemoSeed.PHONE_ID) dao.deleteDevice(id)
        }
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
                seeded++
            }
        }
        MonitorService.requestPush(context, urgent = true)
        WidgetUpdater.update(context)
        return if (scenario == DemoSeed.Scenario.CLEAR) "cleared demo data" else "seeded $seeded devices (${scenario.name.lowercase()})"
    }

    // `--es count 3` arrives as a string: accept it as well as `--ei count 3`.
    private fun Bundle?.int(key: String): Int? = this?.get(key)?.toString()?.trim()?.toIntOrNull()
    private fun Bundle?.flag(key: String): Boolean? = this?.get(key)?.toString()?.trim()?.lowercase()?.let { it == "true" || it == "1" }

    private companion object {
        const val TAG = "DemoSeed"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
