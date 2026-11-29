package com.rehansyed.batterysync.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * After this watch app is updated or the watch reboots: re-schedule the report workers, refresh
 * complications and tiles, and tell the phone the new version right away.
 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        WatchWorkers.schedule(context)
        WearState.refreshComplications(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                WatchUpdates.reportInstalledIfPending(context) // before load(), which forgets the staged update
                WatchUpdates.load(context)
                WearState.reportWatch(context, force = true)
            } finally {
                pending.finish()
            }
        }
    }
}
