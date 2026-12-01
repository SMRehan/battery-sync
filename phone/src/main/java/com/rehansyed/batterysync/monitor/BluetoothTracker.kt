package com.rehansyed.batterysync.monitor

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.privileged.ShizukuSource
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.DeviceNaming
import com.rehansyed.batterysync.shared.RequestDebounce
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tracks battery levels of paired Bluetooth devices (single level per device).
 *
 * Sources: the system's battery-level broadcast for connected devices (delivered to apps with
 * BLUETOOTH_CONNECT), plus a one-off read of `BluetoothDevice.getBatteryLevel()` for devices
 * already connected when monitoring starts. Both are SystemApi but on the SDK allow-list
 * (research/platform-research.md C). A bonded Wear OS watch is written onto the existing "watch" row
 * (id [Repository.WATCH_ID]); the repository merges it with the watch's Data Layer report by freshest timestamp.
 * Its connect and disconnect are left to the Data Layer.
 */
class BluetoothTracker(
    private val context: Context,
    private val onState: (BatteryState) -> Unit,
    private val onDisconnected: (String) -> Unit,
    private val onConnected: (String) -> Unit = {},
    /** A bonded device's current names (row id, names, whether an alias was readable): called on every scan and connection change, with or without a battery reading. */
    private val onNames: (String, DeviceNaming.Names, Boolean) -> Unit = { _, _, _ -> },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val debounce = RequestDebounce(REQUEST_GAP_MS)

    /** Earbuds addresses connected since their last disconnect that already asked the collector for per-bud levels. */
    private val requested = java.util.Collections.synchronizedSet(HashSet<String>())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val device = intent.bluetoothDevice() ?: return
            reportNames(device)
            when (intent.action) {
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (level in 0..100) stateFor(device, level)?.let(onState)
                    // First battery broadcast of a connection (the connect broadcast can be missed).
                    if (isBuds(device) && requested.add(device.address)) requestBudsData(device.address)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    if (isBuds(device)) {
                        onConnected(device.address)
                        requested.add(device.address)
                        requestBudsData(device.address)
                    }
                    val level = readLevel(device)
                    if (level != null) stateFor(device, level)?.let(onState)
                    else if (!isWatch(device)) ble.ensure(device, delayMs = 8_000) // BLE 0x180F fallback
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (!isWatch(device)) {
                    ble.forget(device.address); requested.remove(device.address); onDisconnected(device.address)
                }
            }
        }
    }

    fun start() {
        if (!hasPermission()) return
        val filter = IntentFilter().apply {
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        scanBonded()
    }

    fun stop() {
        scope.cancel()
        ble.stop()
        runCatching { context.unregisterReceiver(receiver) }
    }

    /** Reads every bonded device once; a level ≥ 0 means it's connected right now. */
    @SuppressLint("MissingPermission")
    fun scanBonded() {
        if (!hasPermission()) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        runCatching { adapter.bondedDevices }.getOrNull().orEmpty().forEach { device ->
            // The bonded list needs no live connection: a device that is away still gets its alias (and a later rename in Android settings).
            reportNames(device)
            val level = readLevel(device)
            if (level != null) stateFor(device, level)?.let(onState)
            else if (isConnected(device) && !isWatch(device)) ble.ensure(device)
        }
    }

    /**
     * Asks the collectors for fresh per-bud levels: the last payload predates this connection, so
     * the app would otherwise show none until the next 15-minute tick. Automate when its flow has
     * ever reported, Shizuku when enabled and ready. One request per device per 30 s, and one retry
     * after 15 s if no payload arrived (the flow drops requests that land during its ~2 s collection).
     */
    private fun requestBudsData(address: String) {
        val now = System.currentTimeMillis()
        if (!debounce.allow(address, now)) return
        if (!sendRequest()) return
        scope.launch {
            delay(RETRY_MS)
            if (address in requested && PrivilegedStore(context).lastPayloadMs < now) sendRequest()
        }
    }

    /** Sends the request to every configured source; false when none is configured. */
    private fun sendRequest(): Boolean {
        var sent = false
        if (PrivilegedStore(context).lastValidMs > 0) {
            PrivilegedStore.requestNow(context, "buds-connected"); sent = true
        }
        val shizuku = ShizukuSource.get(context)
        if (runCatching { shizuku.enabled && shizuku.status() == ShizukuSource.Status.READY }.getOrDefault(false)) {
            scope.launch { shizuku.runOnce() }; sent = true
        }
        return sent
    }

    private fun isBuds(device: BluetoothDevice): Boolean = !isWatch(device) && stateKind(device) == DeviceKind.EARBUDS

    @SuppressLint("MissingPermission")
    private fun stateKind(device: BluetoothDevice): DeviceKind = namesOf(device).let { kindOf(device, "${it.name} ${it.model.orEmpty()}") }

    /** Alias as the title and the system name as the model line ([DeviceNaming]); needs BLUETOOTH_CONNECT. */
    @SuppressLint("MissingPermission")
    private fun namesOf(device: BluetoothDevice): DeviceNaming.Names = DeviceNaming.resolve(
        alias = runCatching { if (Build.VERSION.SDK_INT >= 30) device.alias else null }.getOrNull(),
        systemName = runCatching { device.name }.getOrNull(),
        fallback = device.address,
    )

    /** The alias when one is readable (API 30+, BLUETOOTH_CONNECT); null when it is not, so a failed read never counts as an alias. */
    @SuppressLint("MissingPermission")
    private fun aliasOf(device: BluetoothDevice): String? =
        runCatching { if (Build.VERSION.SDK_INT >= 30) device.alias else null }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun rowId(device: BluetoothDevice): String = if (isWatch(device)) Repository.WATCH_ID else device.address

    private fun reportNames(device: BluetoothDevice) {
        runCatching { onNames(rowId(device), namesOf(device), aliasOf(device) != null) }
    }

    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private val ble = BleBatteryReader(context, systemLevel = ::readLevel) { device, level -> stateFor(device, level)?.let(onState) }

    private fun isConnected(device: BluetoothDevice): Boolean = runCatching {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as Boolean
    }.getOrDefault(false)

    private fun readLevel(device: BluetoothDevice): Int? = runCatching {
        (BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(device) as Int).takeIf { it in 0..100 }
    }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun stateFor(device: BluetoothDevice, level: Int): BatteryState? {
        val names = namesOf(device)
        val name = names.name
        val watch = isWatch(device)
        return BatteryState(
            deviceId = if (watch) Repository.WATCH_ID else device.address,
            name = name,
            model = names.model,
            // Only a readable alias marks the title as the phone's Bluetooth alias; a failed read is just the system name or the address.
            aliasFromBluetooth = if (aliasOf(device) != null) true else null,
            kind = if (watch) DeviceKind.WATCH else kindOf(device, "$name ${names.model.orEmpty()}"),
            level = level,
            chargeState = ChargeState.UNKNOWN,
            connected = true,
            timestampMs = System.currentTimeMillis(),
        )
    }

    @SuppressLint("MissingPermission")
    private fun isWatch(device: BluetoothDevice): Boolean {
        val cls = runCatching { device.bluetoothClass }.getOrNull() ?: return false
        return cls.deviceClass == BluetoothClass.Device.WEARABLE_WRIST_WATCH
    }

    /** Device type from Bluetooth class and name patterns, as Pixel does. */
    @SuppressLint("MissingPermission")
    private fun kindOf(device: BluetoothDevice, name: String): DeviceKind {
        val n = name.lowercase()
        if (BUDS.any { it in n }) return DeviceKind.EARBUDS
        val cls = runCatching { device.bluetoothClass }.getOrNull()
        // Keyboards and mice by their class bits, else by name; the name alone for devices that report no usable class.
        val typing = cls?.let { Protocol.kindFromPeripheralClass(it.deviceClass) }
            ?: Protocol.kindFromName(n).takeIf { it == DeviceKind.KEYBOARD || it == DeviceKind.MOUSE }
        if (typing != null) return typing
        return when (cls?.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (cls.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> DeviceKind.HEADPHONES
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> DeviceKind.SPEAKER
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> if ("car" in n) DeviceKind.CAR else DeviceKind.HEADPHONES
                else -> DeviceKind.HEADPHONES
            }
            BluetoothClass.Device.Major.PERIPHERAL -> if ("pen" in n || "stylus" in n) DeviceKind.STYLUS else DeviceKind.CONTROLLER
            else -> DeviceKind.OTHER
        }
    }

    private fun Intent.bluetoothDevice(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    companion object {
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val REQUEST_GAP_MS = 30_000L
        private const val RETRY_MS = 15_000L
        private val BUDS = listOf("buds", "pods", "earbud", "earfun", "wf-", "tws")
    }
}
