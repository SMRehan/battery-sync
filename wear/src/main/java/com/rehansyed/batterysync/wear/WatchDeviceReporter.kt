package com.rehansyed.batterysync.wear

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceNaming
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Reports Bluetooth devices paired to the watch (earbuds, a bike sensor, ...) to the phone over
 * the Data Layer ([Protocol.PATH_WATCH_DEVICES]), so they show in the phone's device list.
 *
 * Levels come from `BluetoothDevice.getBatteryLevel()` (reflection, same allow-listed route as the
 * phone); a bonded device that is connected but reports nothing is skipped. The list is re-sent when
 * it changes, or once every 6 hours. Needs BLUETOOTH_CONNECT (runtime permission on Wear OS 3+).
 */
object WatchDeviceReporter {
    private const val PREFS = "watch-devices"
    private const val KEY_LAST = "last_key"
    private const val KEY_LAST_MS = "last_ms"
    private const val RESEND_MS = 6 * 3_600_000L

    fun hasPermission(c: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Bonded devices that report a level right now (the rest are left to the phone to mark as gone). */
    @SuppressLint("MissingPermission")
    fun collect(c: Context): List<BatteryState> {
        if (!hasPermission(c)) return emptyList()
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        val now = System.currentTimeMillis()
        return runCatching { adapter.bondedDevices }.getOrNull().orEmpty().mapNotNull { d ->
            val cls = runCatching { d.bluetoothClass }.getOrNull()
            // The phone (and other phones) are not accessories.
            if (cls?.majorDeviceClass == BluetoothClass.Device.Major.PHONE || cls?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER) return@mapNotNull null
            val level = level(d) ?: return@mapNotNull null
            val names = DeviceNaming.resolve(
                alias = runCatching { d.alias }.getOrNull(), systemName = runCatching { d.name }.getOrNull(), fallback = d.address,
            )
            val name = names.name
            BatteryState(
                deviceId = d.address,
                name = name,
                model = names.model,
                kind = kindOf(cls, "$name ${names.model.orEmpty()}"),
                level = level,
                chargeState = ChargeState.UNKNOWN,
                connected = true,
                timestampMs = now,
            )
        }
    }

    private fun level(d: BluetoothDevice): Int? = runCatching {
        (BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int).takeIf { it in 0..100 }
    }.getOrNull()

    private fun kindOf(cls: BluetoothClass?, name: String): DeviceKind {
        Protocol.kindFromName(name).takeIf { it != DeviceKind.OTHER }?.let { return it }
        cls?.let { Protocol.kindFromPeripheralClass(it.deviceClass) }?.let { return it }
        return when (cls?.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (cls.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> DeviceKind.SPEAKER
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> DeviceKind.CAR
                else -> DeviceKind.HEADPHONES
            }
            else -> DeviceKind.OTHER
        }
    }

    /** Sends the list when it changed (or [force], or the last send is old). Returns whether it sent. */
    suspend fun report(c: Context, force: Boolean = false): Boolean {
        if (!hasPermission(c)) return false
        val list = collect(c).sortedBy { it.deviceId }
        val key = list.joinToString(",") { "${it.deviceId}=${it.level}" }
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && key == p.getString(KEY_LAST, null) && now - p.getLong(KEY_LAST_MS, 0) < RESEND_MS) return false
        val req = PutDataMapRequest.create(Protocol.PATH_WATCH_DEVICES).apply {
            dataMap.putByteArray(Protocol.KEY_PAYLOAD, Protocol.encodeWatchDevices(list))
            // The payload changes only with levels; the timestamp forces a DATA_CHANGED on a resend.
            dataMap.putLong("sentMs", now)
        }.asPutDataRequest()
        return runCatching { Wearable.getDataClient(c).putDataItem(req).await() }.onSuccess {
            p.edit().putString(KEY_LAST, key).putLong(KEY_LAST_MS, now).apply()
        }.isSuccess
    }
}

/** Bluetooth connect / disconnect on the watch: re-report (ACL broadcasts may be manifest-registered). */
class WatchBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                // The system needs a moment to read the level after a connect.
                if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) kotlinx.coroutines.delay(6_000)
                WatchDeviceReporter.report(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
