package com.rehansyed.batterysync

import android.app.Application
import kotlinx.coroutines.launch
import com.rehansyed.batterysync.monitor.Notifications

class BatterySyncApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The restore's restart helper runs in its own process and must not start anything.
        if (Application.getProcessName().endsWith(":restart")) return
        Notifications.createChannels(this)
        com.rehansyed.batterysync.update.AppUpdates.init(this)
        com.rehansyed.batterysync.privileged.ShizukuSource.get(this).startPeriodic()
        // The 15 minute Mac sync, only while a Mac is paired (KEEP: leaves the queued job alone).
        if (com.rehansyed.batterysync.mac.MacPairingStore(this).isPaired) com.rehansyed.batterysync.mac.MacSyncWorker.schedule(this)
        // Summaries and the daily prune: make the queued work match the settings (keeps what is already queued).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            // Home Assistant: the 15-minute sync while sensors are ticked (keeps what is already queued).
            runCatching { com.rehansyed.batterysync.ha.HaSync.schedule(this@BatterySyncApp) }
            runCatching { com.rehansyed.batterysync.summary.SummaryWork.sync(this@BatterySyncApp, com.rehansyed.batterysync.data.SettingsStore(this@BatterySyncApp).current(), replace = false) }
        }
    }
}
