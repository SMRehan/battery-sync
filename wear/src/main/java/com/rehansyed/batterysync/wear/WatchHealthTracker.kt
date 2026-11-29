package com.rehansyed.batterysync.wear

import android.content.Context
import android.os.BatteryManager
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.WatchChargeSample
import com.rehansyed.batterysync.shared.WatchHealth

/**
 * Measures the watch battery's capacity from its own charge counter (CHARGE_COUNTER, µAh).
 *
 * Every report calls [attach]. While the watch charges it remembers where the session started
 * (level and counter); when charging ends it stores a [WatchChargeSample] if the session
 * covered at least [WatchHealth.MIN_SPAN] points. The measured capacity travels to the phone in
 * [BatteryState.capacityMah]; the phone divides by the design capacity the user entered, since
 * the watch does not know it.
 */
object WatchHealthTracker {
    private const val PREFS = "watch-health"
    private const val KEY_SAMPLES = "samples"
    private const val KEY_OPEN = "open"
    private const val MAX_STORED = 20

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Records [state] into the open charge session and returns it with the measured capacity added. */
    @Synchronized
    fun attach(c: Context, state: BatteryState): BatteryState {
        val counter = c.getSystemService(BatteryManager::class.java)
            ?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it != Long.MIN_VALUE && it > 0 }
        if (counter != null) observe(c, state.level, state.isCharging, counter, state.timestampMs)
        val estimate = WatchHealth.estimate(samples(c), null)
        return if (estimate == null) state else state.copy(capacityMah = estimate.capacityMah, capacitySamples = estimate.samples)
    }

    internal fun observe(c: Context, level: Int, charging: Boolean, counterUah: Long, nowMs: Long) {
        val p = prefs(c)
        val open = p.getString(KEY_OPEN, null)?.split('|')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 }
        if (charging) {
            if (open == null) p.edit().putString(KEY_OPEN, "$level|$counterUah").apply()
            return
        }
        if (open == null) return
        p.edit().remove(KEY_OPEN).apply()
        val sample = WatchChargeSample(open[0].toInt(), level, open[1], counterUah, nowMs)
        if (WatchHealth.usable(sample)) store(c, sample)
    }

    fun samples(c: Context): List<WatchChargeSample> =
        prefs(c).getString(KEY_SAMPLES, null)?.split(';')?.mapNotNull { row ->
            val v = row.split('|').mapNotNull { it.toLongOrNull() }
            if (v.size == 5) WatchChargeSample(v[0].toInt(), v[1].toInt(), v[2], v[3], v[4]) else null
        }.orEmpty()

    private fun store(c: Context, s: WatchChargeSample) {
        val kept = (samples(c) + s).takeLast(MAX_STORED)
        val text = kept.joinToString(";") { "${it.startLevel}|${it.endLevel}|${it.startUah}|${it.endUah}|${it.endedAtMs}" }
        prefs(c).edit().putString(KEY_SAMPLES, text).apply()
    }
}
