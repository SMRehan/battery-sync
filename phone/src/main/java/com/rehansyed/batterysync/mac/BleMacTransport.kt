package com.rehansyed.batterysync.mac

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.shared.MacProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * The real [MacTransport]: [android.bluetooth.le.BluetoothLeScanner] to find the Mac's service, [BluetoothGatt] as the central.
 *
 * Android allows one GATT operation at a time, so every call goes through [op]: a mutex (the serial queue), a single pending
 * deferred that the matching callback completes, and a timeout. Callbacks arrive on binder threads and only touch that deferred,
 * [incoming] and a few volatile fields. A link drop fails the pending call and closes [incoming].
 *
 * Needs BLUETOOTH_SCAN (declared neverForLocation) and BLUETOOTH_CONNECT, so Android 12 or newer; older versions would need the
 * location permission for scanning, which the app does not ask for ([supported]).
 */
@SuppressLint("MissingPermission")
class BleMacTransport(
    private val context: Context,
    private val scanMode: Int = ScanSettings.SCAN_MODE_BALANCED,
    private val scanTimeoutMs: Long = 10_000,
    private val opTimeoutMs: Long = 10_000,
    /** Addresses of the other paired Macs: passed over while scanning (see [MacScanPicker.pick]). */
    private val avoidAddresses: Set<String> = emptySet(),
    /** Pairing may fall back to an avoided address when nothing else is there (a Mac being added again); a sync never does. */
    private val allowAvoided: Boolean = false,
) : MacTransport {
    override val incoming: Channel<MacIncoming> = Channel(Channel.UNLIMITED)
    override var peerName: String? = null
        private set
    override var peerAddress: String? = null
        private set

    private val queue = Mutex()
    private val pending = AtomicReference<CompletableDeferred<Any>?>(null)
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var linkUp = false
    @Volatile private var dropped = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val current = gatt
            if (current != null && g !== current) return // a link we already gave up on
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                linkUp = true
                complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                Log.d(TAG, "gatt state=$newState status=$status")
                val wasUp = linkUp
                dropped = true
                linkUp = false
                fail(MacLinkException(if (wasUp) mapStatus(status, MacLinkFailure.DISCONNECTED) else MacLinkFailure.CONNECT_FAILED, "status $status"))
                incoming.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(status, Unit)

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) complete(mtu) else complete(23)
        }

        @Deprecated("API < 33 callback")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION") finish(status, c.value?.copyOf() ?: ByteArray(0))
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            finish(status, value.copyOf())

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = finish(status, Unit)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = finish(status, Unit)

        @Deprecated("API < 33 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") incoming.trySend(MacIncoming(c.uuid.toString(), c.value?.copyOf() ?: ByteArray(0)))
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(MacIncoming(c.uuid.toString(), value.copyOf()))
        }
    }

    private fun complete(value: Any) {
        pending.getAndSet(null)?.complete(value)
    }

    private fun fail(e: MacLinkException) {
        pending.getAndSet(null)?.completeExceptionally(e)
    }

    private fun finish(status: Int, value: Any) {
        if (status == BluetoothGatt.GATT_SUCCESS) complete(value)
        else fail(MacLinkException(mapStatus(status, MacLinkFailure.GATT_ERROR), "gatt status $status"))
    }

    /** ATT "insufficient authentication / authorization / encryption" is the Mac refusing an unauthenticated read. */
    private fun mapStatus(status: Int, other: MacLinkFailure): MacLinkFailure =
        if (status == 5 || status == 8 || status == 15) MacLinkFailure.AUTH_REJECTED else other

    /** One GATT operation: queued, started, then answered by the callback (or timed out). */
    private suspend fun op(timeoutMs: Long = opTimeoutMs, start: (BluetoothGatt) -> Boolean): Any = queue.withLock {
        val g = gatt
        if (g == null || dropped) throw MacLinkException(MacLinkFailure.DISCONNECTED)
        val d = CompletableDeferred<Any>()
        pending.set(d)
        if (!start(g)) {
            pending.compareAndSet(d, null)
            throw MacLinkException(MacLinkFailure.GATT_ERROR, "operation rejected by the stack")
        }
        val r = withTimeoutOrNull(timeoutMs) { d.await() }
        if (r == null) {
            pending.compareAndSet(d, null)
            throw MacLinkException(MacLinkFailure.TIMEOUT)
        }
        r
    }

    // ---- MacTransport ----

    override suspend fun connect(preferredAddress: String?) {
        if (!supported()) throw MacLinkException(MacLinkFailure.UNSUPPORTED)
        if (!hasPermissions(context)) throw MacLinkException(MacLinkFailure.NO_PERMISSION)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) throw MacLinkException(MacLinkFailure.BLUETOOTH_OFF)
        val device = scan(adapter, preferredAddress)
        peerAddress = device.address
        var lastError: MacLinkException? = null
        // Status 133 on the first connectGatt is common on Android; one fresh attempt usually works.
        repeat(2) { attempt ->
            try {
                openGatt(device)
                discover()
                return
            } catch (e: MacLinkException) {
                lastError = e
                closeGatt()
                if (e.failure.terminal || attempt == 1) throw e
                delay(300)
            }
        }
        throw lastError ?: MacLinkException(MacLinkFailure.CONNECT_FAILED)
    }

    private suspend fun scan(adapter: android.bluetooth.BluetoothAdapter, preferred: String?): BluetoothDevice {
        val scanner = adapter.bluetoothLeScanner ?: throw MacLinkException(MacLinkFailure.BLUETOOTH_OFF)
        val results = Channel<ScanResult>(Channel.UNLIMITED)
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) { results.trySend(result) }
            override fun onBatchScanResults(list: MutableList<ScanResult>) { list.forEach { results.trySend(it) } }
            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed $errorCode")
                results.close(MacLinkException(MacLinkFailure.CONNECT_FAILED, "scan failed $errorCode"))
            }
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID.fromString(MacProtocol.SERVICE_UUID))).build())
        val settings = ScanSettings.Builder().setScanMode(scanMode).build()
        try {
            scanner.startScan(filters, settings, cb)
        } catch (e: SecurityException) {
            throw MacLinkException(MacLinkFailure.NO_PERMISSION)
        } catch (e: IllegalStateException) {
            throw MacLinkException(MacLinkFailure.BLUETOOTH_OFF)
        }
        val seen = LinkedHashMap<String, ScanResult>()
        val start = SystemClock.elapsedRealtime()
        try {
            val picked = withTimeoutOrNull(scanTimeoutMs) {
                var pick: ScanResult? = null
                while (pick == null) {
                    val r = withTimeoutOrNull(250) { results.receiveCatching() }
                    if (r != null) {
                        val v = r.getOrNull()
                        if (v != null) seen[v.device.address] = v
                        else r.exceptionOrNull()?.let { throw it as? MacLinkException ?: MacLinkException(MacLinkFailure.CONNECT_FAILED) }
                    }
                    val best = MacScanPicker.pick(seen.values.map { MacScanPicker.Candidate(it.device.address, it.rssi) }, preferred, SystemClock.elapsedRealtime() - start, avoidAddresses, allowAvoided)
                    if (best != null) pick = seen[best.address]
                }
                pick
            } ?: throw MacLinkException(MacLinkFailure.NOT_FOUND)
            peerName = picked.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
            return picked.device
        } finally {
            runCatching { scanner.stopScan(cb) }
            results.close()
        }
    }

    private suspend fun openGatt(device: BluetoothDevice) {
        dropped = false
        linkUp = false
        val d = CompletableDeferred<Any>()
        pending.set(d)
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        if (gatt == null) { pending.compareAndSet(d, null); throw MacLinkException(MacLinkFailure.CONNECT_FAILED) }
        val r = withTimeoutOrNull(opTimeoutMs) { d.await() }
        if (r == null) { pending.compareAndSet(d, null); throw MacLinkException(MacLinkFailure.CONNECT_FAILED, "connect timed out") }
    }

    private suspend fun discover() {
        op { it.discoverServices() }
        if (gatt?.getService(UUID.fromString(MacProtocol.SERVICE_UUID)) == null) throw MacLinkException(MacLinkFailure.CONNECT_FAILED, "service missing")
    }

    private fun closeGatt() {
        val g = gatt
        gatt = null
        if (g != null) { runCatching { g.disconnect() }; runCatching { g.close() } }
    }

    override suspend fun requestMtu(mtu: Int): Int = try {
        op { it.requestMtu(mtu) } as? Int ?: 23
    } catch (e: MacLinkException) {
        if (e.failure == MacLinkFailure.DISCONNECTED) throw e
        23
    }

    private fun characteristic(uuid: String): BluetoothGattCharacteristic =
        gatt?.getService(UUID.fromString(MacProtocol.SERVICE_UUID))?.getCharacteristic(UUID.fromString(uuid))
            ?: throw MacLinkException(MacLinkFailure.CONNECT_FAILED, "characteristic $uuid missing")

    override suspend fun read(uuid: String): ByteArray {
        val c = characteristic(uuid)
        return op { it.readCharacteristic(c) } as ByteArray
    }

    override suspend fun write(uuid: String, value: ByteArray) {
        val c = characteristic(uuid)
        op { g ->
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = value
                    g.writeCharacteristic(c)
                }
            }
        }
    }

    override suspend fun subscribe(uuid: String) {
        val c = characteristic(uuid)
        val cccd = c.getDescriptor(CCCD) ?: throw MacLinkException(MacLinkFailure.CONNECT_FAILED, "no CCCD on $uuid")
        val indicate = c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0 && c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
        val enable = if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (gatt?.setCharacteristicNotification(c, true) != true) throw MacLinkException(MacLinkFailure.GATT_ERROR, "setCharacteristicNotification failed")
        op { g ->
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, enable) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") run {
                    cccd.value = enable
                    g.writeDescriptor(cccd)
                }
            }
        }
    }

    override fun close() {
        dropped = true
        fail(MacLinkException(MacLinkFailure.DISCONNECTED))
        closeGatt()
        incoming.close()
    }

    companion object {
        private const val TAG = "MacLink"
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        /** Scanning without the location permission needs Android 12 (BLUETOOTH_SCAN with neverForLocation). */
        fun supported(): Boolean = Build.VERSION.SDK_INT >= 31

        fun hasPermissions(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 31 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** What the Add Mac screen asks for. */
        val permissions: Array<String> get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

        fun bluetoothOn(context: Context): Boolean = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }
}
