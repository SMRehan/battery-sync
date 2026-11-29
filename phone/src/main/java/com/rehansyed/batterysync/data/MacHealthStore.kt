package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.shared.MacHealth
import com.rehansyed.batterysync.shared.MacHealthPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Mac's battery health per local day (cycles, health %, full and design capacity), per Mac device id: from its history's
 * daily health records and from each snapshot. App-private prefs `mac_health` (in the app backup like the phone's own
 * [HealthHistory]); a few hundred short points, so no Room table.
 */
class MacHealthStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mac_health", Context.MODE_PRIVATE)
    private val flows = HashMap<String, MutableStateFlow<List<MacHealthPoint>>>()

    fun read(deviceId: String): List<MacHealthPoint> = MacHealth.decode(prefs.getString(deviceId, null))

    /** The stored points of [deviceId], updated as points arrive. */
    @Synchronized
    fun observe(deviceId: String): StateFlow<List<MacHealthPoint>> = flows.getOrPut(deviceId) { MutableStateFlow(read(deviceId)) }

    /** Adds [points] (one per local day, the latest of a day wins). */
    @Synchronized
    fun add(deviceId: String, points: List<MacHealthPoint>) {
        if (points.isEmpty()) return
        val current = read(deviceId)
        val next = points.fold(current) { acc, p -> MacHealth.add(acc, p) }
        if (next == current) return
        prefs.edit().putString(deviceId, MacHealth.encode(next)).apply()
        flows[deviceId]?.value = next
    }

    companion object {
        @Volatile @android.annotation.SuppressLint("StaticFieldLeak") // holds the application context only
        private var instance: MacHealthStore? = null

        fun get(context: Context): MacHealthStore = instance ?: synchronized(this) {
            instance ?: MacHealthStore(context).also { instance = it }
        }
    }
}
