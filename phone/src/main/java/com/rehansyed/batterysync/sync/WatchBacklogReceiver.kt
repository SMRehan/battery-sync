package com.rehansyed.batterysync.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WatchBacklog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * The phone's half of the watch's offline backlog (see [WatchBacklog]): a batch arrives on [Protocol.PATH_WATCH_BACKLOG], its
 * readings are stored as watch history under their original times ([Repository.backfillWatchReadings]), the phone's cursor
 * moves ([WatchBacklog.newCursor]) and goes back to the watch on [Protocol.PATH_WATCH_BACKLOG_ACK].
 *
 * The cursor is kept here (not derived from the stored rows): live watch reports store rows too, and the newest stored row
 * says nothing about whether the stretch before it arrived.
 */
object WatchBacklogReceiver {
    private const val TAG = "WatchBacklogReceiver"
    private const val PREFS = "watch-backlog"
    private const val KEY_CURSOR = "cursor"
    private val lock = Mutex()

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The newest watch reading time the phone holds without a gap before it; 0 before the first batch. */
    fun cursor(c: Context): Long = prefs(c).getLong(KEY_CURSOR, 0L)

    /** Handles one batch DataItem end to end: store, cursor, delete the item, ack. Failures leave the cursor alone so the watch resends. */
    suspend fun onBatch(c: Context, item: DataItem) {
        val map = DataMapItem.fromDataItem(item).dataMap
        val text = map.getByteArray(Protocol.KEY_PAYLOAD)?.decodeToString()
        val after = map.getLong(Protocol.KEY_BACKLOG_AFTER)
        val now = System.currentTimeMillis()
        val ack = lock.withLock {
            val batch = WatchBacklog.decode(text)
            val stored = runCatching { Repository.get(c).backfillWatchReadings(batch, now) }
                .onFailure { Log.w(TAG, "backfill failed: ${it.message}") }.isSuccess
            if (!stored) return
            val next = WatchBacklog.newCursor(cursor(c), after, batch, now)
            prefs(c).edit().putLong(KEY_CURSOR, next).apply()
            next
        }
        // Delete the batch first so the watch's next one (sent on this ack) can never be deleted by it.
        runCatching { Wearable.getDataClient(c).deleteDataItems(item.uri).await() }
        val req = PutDataMapRequest.create(Protocol.PATH_WATCH_BACKLOG_ACK).apply {
            dataMap.putLong(Protocol.KEY_BACKLOG_ACK, ack)
            dataMap.putLong(Protocol.KEY_SENT_AT, now)
        }.asPutDataRequest().setUrgent()
        runCatching { Wearable.getDataClient(c).putDataItem(req).await() }.onFailure { Log.w(TAG, "ack failed: ${it.message}") }
    }
}
