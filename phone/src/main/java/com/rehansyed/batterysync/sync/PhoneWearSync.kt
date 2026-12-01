package com.rehansyed.batterysync.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingRotation
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.tasks.await

/**
 * Phone → watch over the Wear Data Layer.
 *
 * The phone's own battery is written urgent (delivered right away instead of within the
 * default ~30 min batching) on every charge-state change and every 1 % step, which is
 * what keeps the watch complication within a minute. Other devices go non-urgent.
 */
object PhoneWearSync {
    private const val TAG = "PhoneWearSync"

    suspend fun pushPhone(context: Context, state: BatteryState, urgent: Boolean) {
        put(context, Protocol.PATH_PHONE_BATTERY, Protocol.encode(state), urgent)
    }

    suspend fun pushDevices(context: Context, states: List<BatteryState>) {
        // Kinds an older watch build can't decode (LAPTOP, KEYBOARD, MOUSE) go out as OTHER: see Protocol.forWire.
        put(context, Protocol.PATH_DEVICES, Protocol.encodeDevices(states), urgent = false)
    }

    /**
     * The watch's charging screen turn. Urgent so a change made while the watch is on its charger applies at once;
     * the Data Layer skips the write when the item is unchanged, and keeps it for a watch that is away.
     */
    suspend fun pushWatchSettings(context: Context, mode: ChargingRotation.Mode) {
        put(context, Protocol.PATH_WATCH_SETTINGS, ChargingRotation.encodeSettings(ChargingRotation.WatchSettings(mode.name)), urgent = true)
    }

    private suspend fun put(context: Context, path: String, payload: ByteArray, urgent: Boolean) {
        val request = PutDataMapRequest.create(path).apply {
            dataMap.putByteArray(Protocol.KEY_PAYLOAD, payload)
        }.asPutDataRequest()
        if (urgent) request.setUrgent()
        runCatching { Wearable.getDataClient(context).putDataItem(request).await() }
            .onFailure { Log.w(TAG, "putDataItem $path failed: ${it.message}") }
    }
}
