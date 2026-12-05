package com.rehansyed.batterysync.monitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.rehansyed.batterysync.shared.PollBackoff
import java.util.UUID

/**
 * Fallback for bonded devices that are connected but report no level through the system
 * (`BluetoothDevice.getBatteryLevel` / the battery broadcast): reads the standard BLE Battery
 * Service (0x180F, characteristic 0x2A19) over GATT. Needs BLUETOOTH_CONNECT only (no location).
 *
 * Reads once on connect and again every 15 min while the device stays connected (the gap doubles, up to 2 h, while reads give nothing; a device with no battery service is left alone until it reconnects). When the
 * characteristic supports notifications the GATT link is kept for them; otherwise it is closed
 * right after each read. Everything is closed on [forget] (ACL disconnect) and [stop].
 */
class BleBatteryReader(
    private val context: Context,
    /** The level the system already reports for [BluetoothDevice]; non-null means no GATT needed. */
    private val systemLevel: (BluetoothDevice) -> Int?,
    private val onLevel: (BluetoothDevice, Int) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val sessions = mutableMapOf<String, Session>()

    private inner class Session(val device: BluetoothDevice) {
        var gatt: BluetoothGatt? = null
        var timeout: Runnable? = null
        var next: Runnable? = null
        var notifying = false
        /** Reads in a row that gave no level (a timeout, an error); a level resets it. Stretches the gap to the next read. */
        var failures = 0
        var gotLevel = false
        /** The device has no battery service: reading it again cannot help until it reconnects (a new session). */
        var noService = false

        /** Ends this attempt without a level: counts it, then closes. */
        fun failed() {
            if (!gotLevel) failures++
            closeGatt()
        }

        @SuppressLint("MissingPermission")
        fun closeGatt() {
            notifying = false
            timeout?.let(handler::removeCallbacks)
            timeout = null
            gatt?.let { g -> runCatching { g.disconnect() }; runCatching { g.close() } }
            gatt = null
        }

        fun cancelAll() {
            closeGatt()
            next?.let(handler::removeCallbacks)
            next = null
        }
    }

    /** Starts (once) reading [device] if the system gives no level for it. Safe to call often. */
    fun ensure(device: BluetoothDevice, delayMs: Long = 0) {
        handler.postDelayed({
            if (sessions.containsKey(device.address)) return@postDelayed
            val s = Session(device)
            sessions[device.address] = s
            attempt(s)
        }, delayMs)
    }

    /** The device disconnected: stop reading it. */
    fun forget(address: String) {
        handler.post { sessions.remove(address)?.cancelAll() }
    }

    fun stop() {
        handler.post {
            sessions.values.forEach(Session::cancelAll)
            sessions.clear()
        }
    }

    @SuppressLint("MissingPermission")
    private fun attempt(s: Session) {
        if (sessions[s.device.address] !== s || s.noService) return
        s.next?.let(handler::removeCallbacks)
        s.next = Runnable { attempt(s) }.also { handler.postDelayed(it, PollBackoff.bleReadGapMs(s.failures)) }
        s.gotLevel = false
        // The system may have started reporting a level since: then it is the better source.
        if (systemLevel(s.device) != null) return
        if (s.gatt != null) {
            // Link kept for notifications: re-read on it.
            s.gatt?.let { g -> g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)?.let { runCatching { g.readCharacteristic(it) } } }
            return
        }
        s.closeGatt()
        val callback = Callback(s)
        s.gatt = runCatching {
            if (Build.VERSION.SDK_INT >= 23) s.device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            else s.device.connectGatt(context, false, callback)
        }.onFailure { Log.w(TAG, "connectGatt failed: ${it.message}") }.getOrNull()
        s.timeout = Runnable { Log.d(TAG, "gatt timeout ${s.device.address}"); s.failed() }.also { handler.postDelayed(it, TIMEOUT_MS) }
    }

    @SuppressLint("MissingPermission")
    private inner class Callback(val s: Session) : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                runCatching { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                handler.post { if (s.gatt === gatt) s.failed() else runCatching { gatt.close() } }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val c = gatt.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)
            if (status != BluetoothGatt.GATT_SUCCESS || c == null) {
                Log.d(TAG, "no battery service on ${s.device.address}")
                handler.post {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        // Services read fine and there is no battery one: stop asking until the device reconnects.
                        s.noService = true
                        s.next?.let(handler::removeCallbacks)
                        s.next = null
                        s.closeGatt()
                    } else s.failed()
                }
                return
            }
            runCatching { gatt.readCharacteristic(c) }
        }

        @Deprecated("API < 33 callback")
        override fun onCharacteristicRead(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION") val v = c.value
            handleRead(gatt, c, v, status)
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            handleRead(gatt, c, value, status)

        @Deprecated("API < 33 callback")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val v = c.value
            publish(c, v)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = publish(c, value)

        override fun onDescriptorWrite(gatt: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) handler.post { s.failed() }
        }

        private fun handleRead(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { handler.post { s.failed() }; return }
            publish(c, value)
            if (s.notifying || (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 && enableNotifications(gatt, c))) {
                s.notifying = true
                handler.post { s.timeout?.let(handler::removeCallbacks); s.timeout = null } // keep the link for notifications
            } else {
                handler.post { s.closeGatt() }
            }
        }

        private fun publish(c: BluetoothGattCharacteristic, value: ByteArray?) {
            if (c.uuid != BATTERY_LEVEL) return
            val level = value?.firstOrNull()?.toInt()?.and(0xFF) ?: return
            Log.d(TAG, "ble level ${s.device.address} = $level")
            if (level in 0..100) handler.post { s.gotLevel = true; s.failures = 0; onLevel(s.device, level) }
        }

        private fun enableNotifications(gatt: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean = runCatching {
            if (!gatt.setCharacteristicNotification(c, true)) return@runCatching false
            val cccd = c.getDescriptor(CCCD) ?: return@runCatching false
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") run {
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(cccd)
                }
            }
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "BleBatteryReader"
        private const val TIMEOUT_MS = 20_000L
        private val BATTERY_SERVICE: UUID = UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")
        private val BATTERY_LEVEL: UUID = UUID.fromString("00002A19-0000-1000-8000-00805F9B34FB")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
