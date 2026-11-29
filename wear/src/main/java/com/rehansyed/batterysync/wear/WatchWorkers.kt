package com.rehansyed.batterysync.wear

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Watch → phone reporting without a long-running service (Wear OS kills those).
 *
 * - [ChargeWatchWorker] has a "charging" constraint. The system starts it when the watch goes
 *   on its charger and stops it when it comes off; a worker stopped for a lost constraint (or
 *   the 10-minute execution limit) is rescheduled by WorkManager, so it never needs
 *   re-enqueueing. Start and stop both report, urgent on a charge-state change, so the phone
 *   learns the watch's charge state within about a minute. It also turns the display for the
 *   charging screen while it runs, if the user chose a turn ([ChargingScreenRotation]).
 * - [PeriodicReportWorker] reports level changes every 15 minutes (WorkManager's minimum), and sends the offline backlog.
 * - [BacklogSyncWorker] runs once at app start, boot and update ([WatchWorkers.schedule]).
 */
class ChargeWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ChargingScreenRotation.loadSettingsIfMissing(applicationContext)
        // On the charger: read how the watch sits (Auto) and turn the display if the phone's setting asks for it.
        ChargingScreenRotation.onCharging(applicationContext)
        // Forced: the phone hears "on the charger" even when the watch process was dead at plug-in.
        WearState.reportWatch(applicationContext, force = true)
        try {
            while (true) {
                delay(60_000)
                // Keep-alive gone (killed) or the watch moved onto a stand mid-charge: start it again; otherwise just check.
                if (ChargingScreenService.running) ChargingScreenRotation.sync(applicationContext)
                else ChargingScreenRotation.onCharging(applicationContext)
                WearState.reportWatch(applicationContext)
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                // Stopped because the watch came off its charger: put the display back even if the
                // battery intent has not caught up. Other stops (time limit, thermal) keep the turn while plugged.
                val unplugged = android.os.Build.VERSION.SDK_INT >= 31 && stopReason == WorkInfo.STOP_REASON_CONSTRAINT_CHARGING
                ChargingScreenRotation.sync(applicationContext, unplugged = unplugged)
                WearState.reportWatch(applicationContext)
            }
            throw e
        }
    }
}

class PeriodicReportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Safety net: never leave the display turned once the watch is off its charger.
        ChargingScreenRotation.sync(applicationContext)
        WearState.reportWatch(applicationContext)
        WatchDeviceReporter.report(applicationContext)
        WatchAppsReporter.report(applicationContext)
        WatchBacklogSync.sync(applicationContext)
        return Result.success()
    }
}

/** App start, boot and update: sends the backlog the phone has not acknowledged (one unique job at a time). */
class BacklogSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WatchBacklogSync.syncAtStartup(applicationContext)
        return Result.success()
    }
}

object WatchWorkers {
    private const val CHARGE = "charge-watch"
    private const val PERIODIC = "periodic-report"
    private const val BACKLOG = "backlog-sync"

    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniqueWork(
            CHARGE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ChargeWatchWorker>()
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                .build(),
        )
        wm.enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PeriodicReportWorker>(15, TimeUnit.MINUTES).build(),
        )
        wm.enqueueUniqueWork(BACKLOG, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BacklogSyncWorker>().build())
    }
}
