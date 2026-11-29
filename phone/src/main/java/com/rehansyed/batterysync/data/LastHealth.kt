package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.shared.HealthCandidate
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthText

/**
 * The last health value the app computed, kept so the phone card and Battery health screen can
 * still show it (with source and age) after the privileged source goes stale. Health changes over
 * months, so an old value is still useful.
 */
class LastHealth(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("last_health", Context.MODE_PRIVATE)

    /** [method] is the [HealthMethod] name; [atMs] is when the value was measured; it is live until [liveUntilMs]. */
    data class Snapshot(val healthPct: Float, val method: HealthMethod, val atMs: Long, val liveUntilMs: Long) {
        val label: String get() = HealthText.sourceLabel(method)
        fun live(nowMs: Long) = nowMs <= liveUntilMs
        fun line(nowMs: Long) = HealthText.line(healthPct, label, nowMs - atMs, live(nowMs))
    }

    fun read(): Snapshot? {
        if (!prefs.contains(KEY_PCT)) return null
        val method = runCatching { HealthMethod.valueOf(prefs.getString(KEY_METHOD, "") ?: "") }.getOrNull() ?: return null
        return Snapshot(prefs.getFloat(KEY_PCT, 0f), method, prefs.getLong(KEY_AT, 0), prefs.getLong(KEY_LIVE_UNTIL, 0))
    }

    /**
     * Stores [candidate] as the last known health. [HealthCandidate.measuredAtMs] is the payload time for device
     * data and now for own estimates; [intervalS] is the Automate interval.
     */
    fun save(candidate: HealthCandidate, intervalS: Int) {
        prefs.edit()
            .putFloat(KEY_PCT, candidate.healthPct.toFloat())
            .putString(KEY_METHOD, candidate.method.name)
            .putLong(KEY_AT, candidate.measuredAtMs)
            .putLong(KEY_LIVE_UNTIL, HealthText.liveUntilMs(candidate.method, candidate.measuredAtMs, intervalS))
            .apply()
    }

    private companion object {
        const val KEY_PCT = "pct"
        const val KEY_METHOD = "method"
        const val KEY_AT = "at_ms"
        const val KEY_LIVE_UNTIL = "live_until_ms"
    }
}
