package com.rehansyed.batterysync.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WatchBacklog
import kotlinx.coroutines.tasks.await

/**
 * Sends the watch's offline backlog (see [WatchBacklog]) to the phone, one batch of at most 500 readings at a time, and
 * handles the phone's acknowledgement. The watch records readings in [WatchLevelHistory] whether or not the phone is
 * reachable; a DataItem put while the phone is away is delivered when it returns, and the capability-changed callback,
 * app start and every periodic report call [sync] as well.
 */
object WatchBacklogSync {
    private const val TAG = "WatchBacklogSync"
    private const val PREFS = "watch-backlog-sync"
    private const val KEY_STARTUP_MS = "startup_ms"

    /** Forced syncs at app start (the process starts often: every Data Layer callback) are at least this far apart. */
    private const val STARTUP_MIN_GAP_MS = 10 * 60_000L

    /**
     * Sends the next batch when [WatchBacklog.shouldSend] says so ([force]: reconnect, app start, an ack that moved the
     * cursor). Returns whether a batch was put. Only one batch is ever in flight: the next one follows the phone's ack.
     */
    suspend fun sync(c: Context, force: Boolean = false): Boolean {
        val ack = WatchLevelHistory.ack(c)
        val points = WatchLevelHistory.all(c)
        val now = System.currentTimeMillis()
        if (!WatchBacklog.shouldSend(points, ack, now, force)) return false
        val batch = WatchBacklog.nextBatch(points, ack) ?: return false
        val req = PutDataMapRequest.create(Protocol.PATH_WATCH_BACKLOG).apply {
            dataMap.putByteArray(Protocol.KEY_PAYLOAD, WatchBacklog.encode(batch.points).encodeToByteArray())
            dataMap.putLong(Protocol.KEY_BACKLOG_AFTER, batch.afterMs)
            dataMap.putLong(Protocol.KEY_SENT_AT, now)
        }.asPutDataRequest().setUrgent()
        return runCatching { Wearable.getDataClient(c).putDataItem(req).await() }
            .onFailure { Log.w(TAG, "backlog put failed: ${it.message}") }.isSuccess
    }

    /** App start, boot and update: a forced [sync], at most once per [STARTUP_MIN_GAP_MS]. */
    suspend fun syncAtStartup(c: Context) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (kotlin.math.abs(now - p.getLong(KEY_STARTUP_MS, 0L)) < STARTUP_MIN_GAP_MS) return
        p.edit().putLong(KEY_STARTUP_MS, now).apply()
        sync(c, force = true)
    }

    /**
     * The phone's cursor arrived: keep it (even when lower than the one held, the phone may have lost its data), prune
     * what is acknowledged and past the local window, and send the next batch when the cursor changed and readings remain.
     * A cursor that did not change sends nothing, so a phone that cannot advance never starts a ping-pong.
     */
    suspend fun onAck(c: Context, ackMs: Long) {
        val before = WatchLevelHistory.ack(c)
        WatchLevelHistory.setAck(c, ackMs)
        if (ackMs != before) sync(c, force = true)
    }
}
