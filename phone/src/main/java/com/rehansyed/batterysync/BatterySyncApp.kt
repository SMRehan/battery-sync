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
        // Summaries and the daily prune: make the queued work match the settings (keeps what is already queued).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            // The one 15-minute job (Mac sync + Home Assistant), while a Mac is paired or sensors are ticked (keeps what is already queued).
            runCatching { com.rehansyed.batterysync.sync.PeriodicSync.ensure(this@BatterySyncApp) }
            runCatching { com.rehansyed.batterysync.summary.SummaryWork.sync(this@BatterySyncApp, com.rehansyed.batterysync.data.SettingsStore(this@BatterySyncApp).current(), replace = false) }
        }
    }
}
