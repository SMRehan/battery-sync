package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthPoint
import com.rehansyed.batterysync.shared.HealthSeries
import java.util.TimeZone

/**
 * Stored health history of the methods that only exist as a latest value (the kernel's learned capacity and
 * Android's own health): one point per method per day, kept in SharedPreferences (included in the app backup).
 * The app's own estimates are derived from the charge sessions and need no store.
 */
class HealthHistory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("health_history", Context.MODE_PRIVATE)

    /** Stored points of [method], oldest first. */
    fun read(method: HealthMethod): List<HealthPoint> = HealthSeries.decode(prefs.getString(method.name, null))

    /** Stored points of every device method. */
    fun readAll(): Map<HealthMethod, List<HealthPoint>> =
        HealthSeries.ORDER.filterNot(HealthSeries::isOwnEstimate).associateWith(::read)

    /** The newest stored point of [method], or null. */
    fun latest(method: HealthMethod): HealthPoint? = read(method).lastOrNull()

    /** Records [pct] measured at [atMs]; a later value the same (local) day replaces the earlier one. */
    @Synchronized
    fun record(method: HealthMethod, pct: Double, atMs: Long) {
        val current = read(method)
        val next = HealthSeries.addPoint(current, atMs, pct, TimeZone.getDefault().getOffset(atMs).toLong())
        if (next != current) prefs.edit().putString(method.name, HealthSeries.encode(next)).apply()
    }
}
