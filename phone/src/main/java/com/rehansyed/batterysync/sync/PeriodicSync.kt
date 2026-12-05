package com.rehansyed.batterysync.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rehansyed.batterysync.ha.HaSync
import com.rehansyed.batterysync.ha.HaStore
import com.rehansyed.batterysync.mac.MacPairingStore
import com.rehansyed.batterysync.mac.MacSync
import com.rehansyed.batterysync.shared.PollBackoff
import java.util.concurrent.TimeUnit

/**
 * The one 15-minute background job (WorkManager's shortest period): the Mac sync and the Home Assistant poll share a single wake-up
 * instead of two separate jobs, so the phone starts and stops one job per tick, not two. Each part still runs only while it is set up:
 * Macs while one is paired, Home Assistant while sensors are ticked.
 *
 * The Mac visit backs off while a Mac stays out of reach ([PollBackoff.waitMs]); Home Assistant is read every tick while the screen
 * is on and about hourly with it off ([PollBackoff.haDue], its history read fills the gap). App start, the Macs card and the app-open
 * sync still run their own one-shots.
 */
object PeriodicSync {
    const val NAME = "sync_tick"
    private const val LEGACY_MAC = "mac_sync"
    private const val LEGACY_HA = "home-assistant-poll"
    const val PERIOD_MIN = 15L
    const val MAC_BUDGET_MS = 20_000L

    /** Makes the queue match what is set up: queues the tick when a Mac is paired or Home Assistant is ticked (KEEP), cancels it when neither is. */
    fun ensure(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        // The two jobs this one replaced (builds up to 0.1.15 queued them).
        wm.cancelUniqueWork(LEGACY_MAC)
        wm.cancelUniqueWork(LEGACY_HA)
        if (!MacPairingStore(app).isPaired && !HaSync.isActive(app)) {
            wm.cancelUniqueWork(NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<SyncTickWorker>(PERIOD_MIN, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    internal fun online(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}

class SyncTickWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        // Failures are in the status the Macs card and the Home Assistant screen show; a retry with WorkManager's backoff would only burn battery.
        if (MacPairingStore(app).isPaired) runCatching { MacSync.get(app).syncOnce(budgetMs = PeriodicSync.MAC_BUDGET_MS, backoff = true) }
        val now = System.currentTimeMillis()
        val screenOn = app.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (HaSync.isActive(app) && PeriodicSync.online(app) && PollBackoff.haDue(screenOn, HaStore.get(app).current().lastOkMs, now)) {
            runCatching { HaSync.syncNow(app, now) }
        }
        return Result.success()
    }
}
