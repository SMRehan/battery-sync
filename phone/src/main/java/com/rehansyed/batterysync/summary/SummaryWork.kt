package com.rehansyed.batterysync.summary

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.data.LastHealth
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.Summaries
import com.rehansyed.batterysync.ui.MainActivity
import java.util.concurrent.TimeUnit

/**
 * Daily 21:00 and weekly Friday 18:00 summaries, plus a daily history prune. WorkManager periodic work cannot
 * hit a time of day, so each is a one-time work that schedules the next run when it finishes (no exact alarms).
 */
object SummaryWork {
    private const val DAILY = "summary_daily"
    private const val WEEKLY = "summary_weekly"
    private const val PRUNE = "history_prune"
    const val CHANNEL = "summaries"
    const val CHANNEL_SOUND = "summaries_sound"
    private const val DAY_MS = 24 * 3_600_000L
    private const val PRUNE_HOUR = 3

    /**
     * Makes the queue match [settings]. [replace] true re-times the runs (the user just changed a switch);
     * false keeps what is already queued (app start).
     */
    fun sync(context: Context, settings: AppSettings, replace: Boolean, finished: String? = null) {
        val wm = WorkManager.getInstance(context)
        // The run that just finished is still in the queue as running: only REPLACE re-queues its own name.
        fun policy(name: String) = if (replace || name == finished) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        val now = System.currentTimeMillis()
        if (settings.dailySummary) enqueue(wm, DAILY, Summaries.nextDaily(now) - now, policy(DAILY)) else wm.cancelUniqueWork(DAILY)
        if (settings.weeklySummary) enqueue(wm, WEEKLY, Summaries.nextWeekly(now) - now, policy(WEEKLY)) else wm.cancelUniqueWork(WEEKLY)
        enqueue(wm, PRUNE, nextPrune(now) - now, policy(PRUNE))
    }

    private fun nextPrune(nowMs: Long): Long {
        val t = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault())
        var next = t.toLocalDate().atTime(PRUNE_HOUR, 30).atZone(t.zone)
        if (!next.isAfter(t)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }

    private fun enqueue(wm: WorkManager, name: String, delayMs: Long, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<Worker>()
            .setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(androidx.work.workDataOf("kind" to name))
            .build()
        wm.enqueueUniqueWork(name, policy, request)
    }

    class Worker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val kind = inputData.getString("kind") ?: return Result.success()
            val settings = SettingsStore(context).current()
            val now = System.currentTimeMillis()
            runCatching {
                when (kind) {
                    DAILY -> if (settings.dailySummary) post(settings, 1001, "Daily summary", daily(now))
                    WEEKLY -> if (settings.weeklySummary) post(settings, 1002, "Weekly summary", weekly(now))
                    PRUNE -> Repository.get(context).prune(settings.historyKeep.days)
                }
            }
            // Next run, whatever happened this time.
            sync(context, settings, replace = false, finished = kind)
            return Result.success()
        }

        private suspend fun points(fromMs: Long): List<ReadingPoint> =
            Repository.get(context).rawReadings(BatteryReader.PHONE_ID, fromMs).map {
                ReadingPoint(it.timestampMs, it.level, it.chargeState == "CHARGING" || it.chargeState == "FULL", it.screenOn, it.temperatureC)
            }

        private suspend fun daily(now: Long): String {
            val from = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val t = Summaries.totals(points(from), from, now)
            return Summaries.dailyText(t, LastHealth(context).read()?.healthPct)
        }

        private suspend fun weekly(now: Long): String {
            val week = 7 * DAY_MS
            val all = points(now - 2 * week)
            return Summaries.weeklyText(Summaries.totals(all, now - week, now), Summaries.totals(all, now - 2 * week, now - week))
        }

        private fun post(settings: AppSettings, id: Int, title: String, text: String) {
            val nm = context.getSystemService(NotificationManager::class.java)
            ensureChannels(context)
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, if (settings.silentSummaries) CHANNEL else CHANNEL_SOUND)
                .setSmallIcon(R.drawable.ic_stat_phone)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(open)
                .build()
            runCatching { nm.notify(id, n) }
        }
    }

    /** The summaries' own channels: default importance, one silent and one with the default sound. */
    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_summaries), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.channel_summaries_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SOUND, context.getString(R.string.channel_summaries_sound), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.channel_summaries_desc)
                setShowBadge(false)
            },
        )
    }
}
