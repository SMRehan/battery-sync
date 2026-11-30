package com.rehansyed.batterysync.widget

import android.content.Context
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DevicePriority
import com.rehansyed.batterysync.shared.FullSince
import com.rehansyed.batterysync.shared.ReadingPoint

/**
 * The inputs of [DevicePriority] that need storage: when each device reached 100 % on its charger (a small SharedPreferences
 * entry, "priority-signals", updated on every load, so on every redraw that a recorded reading triggers) and each device's own
 * 7-day drain baseline (computed from its stored readings and cached for [BASELINE_TTL_MS]). Widgets and the notification both
 * call [load] so they share one order.
 */
object PrioritySignals {
    private const val PREFS = "priority-signals"
    private const val KEY_FULL_SINCE = "fullSince"

    /** A baseline is recomputed at most this often per device. */
    private const val BASELINE_TTL_MS = 3 * 3_600_000L

    private class Cached(val atMs: Long, val value: Double?)

    private val baselines = HashMap<String, Cached>()
    private val lock = Any()

    /** The signals for [states] at [nowMs]; updates the stored "full since" times as a side effect. */
    suspend fun load(ctx: Context, states: List<BatteryState>, nowMs: Long): DevicePriority.Signals {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = FullSince.decode(prefs.getString(KEY_FULL_SINCE, null))
        val next = FullSince.next(previous, FullSince.fullIds(states, nowMs), nowMs)
        if (next != previous) prefs.edit().putString(KEY_FULL_SINCE, FullSince.encode(next)).apply()
        return DevicePriority.Signals(next, baselinesFor(ctx, states, nowMs))
    }

    /** Baselines only for the devices that carry a drain rate (the watch and the phone's mirror of it): accessories report a level only. */
    private suspend fun baselinesFor(ctx: Context, states: List<BatteryState>, nowMs: Long): Map<String, Double> {
        val out = HashMap<String, Double>()
        val dao = runCatching { BatteryDatabase.get(ctx).dao() }.getOrNull() ?: return out
        for (s in states) {
            if (DevicePriority.isHost(s) || s.chargeState == ChargeState.CHARGING) continue
            if (DevicePriority.drainPctPerHour(s, nowMs) == null) continue
            val cached = synchronized(lock) { baselines[s.deviceId] }?.takeIf { nowMs - it.atMs < BASELINE_TTL_MS }
            val value = if (cached != null) cached.value else {
                val points = runCatching { dao.readingsSince(s.deviceId, nowMs - DevicePriority.BASELINE_WINDOW_MS) }.getOrDefault(emptyList())
                    .map { ReadingPoint(it.timestampMs, it.level, it.chargeState == ChargeState.CHARGING.name || it.chargeState == ChargeState.FULL.name, it.screenOn) }
                DevicePriority.baselinePctPerHour(points, nowMs).also { v -> synchronized(lock) { baselines[s.deviceId] = Cached(nowMs, v) } }
            }
            if (value != null) out[s.deviceId] = value
        }
        return out
    }
}
