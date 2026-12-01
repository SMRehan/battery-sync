package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.shared.DeviceLinks
import kotlinx.coroutines.flow.Flow

/** Per-device settings kept on the device row: rated life, design capacity, alert, widgets, hidden. */
class DeviceSettings private constructor(context: Context) {
    private val dao = BatteryDatabase.get(context).dao()

    /** The device row, including a hidden device (the Devices list leaves those out). */
    fun observe(id: String): Flow<DeviceEntity?> = dao.observeDevice(id)

    /** Rated battery life per charge in hours (accessories); null clears it. */
    suspend fun setRatedHours(id: String, hours: Double?) = dao.setRatedHours(id, hours?.takeIf { it > 0 })

    /** Design capacity in mAh; null clears it. Accessories only display it. */
    suspend fun setDesignCapacityMah(id: String, mah: Double?) = dao.setDesignCapacity(id, mah?.takeIf { it > 0 })

    suspend fun setAlertEnabled(id: String, enabled: Boolean) = dao.setAlertEnabled(id, enabled)

    /** Low-level alert for this device; null = the global default. */
    suspend fun setAlertLevel(id: String, level: Int?) = dao.setAlertLevel(id, level?.coerceIn(5, 50))

    suspend fun setShowOnWidgets(id: String, show: Boolean) = dao.setShowOnWidgets(id, show)

    /** Hides (or shows) a device; a linked device is one, so every row of its group follows. */
    suspend fun setHidden(id: String, hidden: Boolean) {
        val links = dao.links().associate { it.deviceId to it.leadId }
        DeviceLinks.membersOf(id, links).forEach { dao.setHidden(it, hidden) }
    }

    companion object {
        @Volatile private var instance: DeviceSettings? = null
        fun get(context: Context): DeviceSettings = instance ?: synchronized(this) {
            instance ?: DeviceSettings(context.applicationContext).also { instance = it }
        }
    }
}
