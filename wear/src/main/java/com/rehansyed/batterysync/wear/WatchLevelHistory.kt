package com.rehansyed.batterysync.wear

import android.content.Context
import android.os.PowerManager
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.WatchAppsLogic
import com.rehansyed.batterysync.shared.WatchBacklog

/**
 * The watch's own reading history and offline backlog: (time, level, charging, screen on, temperature) in SharedPreferences,
 * written every time the watch would report ([WearState.reportWatch]), whether or not the phone is reachable. Readings the
 * phone has not acknowledged are kept for 30 days (at most 5,000, oldest dropped first); acknowledged ones stay for the last
 * 48 hours, which the watch's own per-app estimate and screens use (see [WatchBacklog] for the rules and the record format).
 * [WatchBacklogSync] sends the unacknowledged part to the phone.
 *
 * The stored text is `ts|level|charging|screen|temperature` records joined by ';', a superset of the old four-field format, so
 * an old install loads as it is and a backup merge can union records by their first field.
 */
object WatchLevelHistory {
    private const val PREFS = "watch-level-history"
    private const val KEY = "points"
    private const val KEY_ACK = "ack"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Adds the reading in [s] (with the screen state as of now) unless it repeats the last one. */
    @Synchronized
    fun record(c: Context, s: BatteryState) {
        val screenOn = c.getSystemService(PowerManager::class.java)?.isInteractive
        val point = ReadingPoint(s.timestampMs, s.level, s.isCharging, screenOn, s.temperatureC)
        val old = all(c)
        val next = WatchBacklog.append(old, point, ack(c))
        if (next != old) prefs(c).edit().putString(KEY, WatchBacklog.encode(next)).apply()
    }

    /** Every stored reading, oldest first, including the unacknowledged backlog (up to 30 days). */
    fun all(c: Context): List<ReadingPoint> = WatchBacklog.decode(prefs(c).getString(KEY, null))

    /** The last 48 hours, for the per-app estimate: what [points] always returned. */
    fun points(c: Context): List<ReadingPoint> {
        val since = System.currentTimeMillis() - WatchAppsLogic.HISTORY_MS
        return all(c).filter { it.timestampMs >= since }
    }

    /** What the phone last acknowledged: epoch ms of the newest reading it holds without a gap; 0 before the first ack. */
    fun ack(c: Context): Long = prefs(c).getLong(KEY_ACK, 0L)

    /** Takes the phone's cursor as it is (it may be lower than before when the phone lost its data), then prunes. */
    @Synchronized
    fun setAck(c: Context, ackMs: Long) {
        val pruned = WatchBacklog.prune(all(c), ackMs, System.currentTimeMillis())
        prefs(c).edit().putLong(KEY_ACK, ackMs).putString(KEY, WatchBacklog.encode(pruned)).apply()
    }
}
