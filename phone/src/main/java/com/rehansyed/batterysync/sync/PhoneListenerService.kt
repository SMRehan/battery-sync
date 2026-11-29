package com.rehansyed.batterysync.sync

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.rehansyed.batterysync.backup.BackupManager
import kotlinx.coroutines.tasks.await
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.perapp.WatchAppsStore
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Watch → phone: the watch's battery, refresh requests, and the watch app appearing. */
class PhoneListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_APPS }.forEach { e ->
            val map = DataMapItem.fromDataItem(e.dataItem).dataMap
            map.getByteArray(Protocol.KEY_PAYLOAD)?.let {
                val store = WatchAppsStore.get(this)
                store.save(it, map.getStringArray(Protocol.KEY_APP_VERSIONS)?.toList())
                runBlocking { store.askMissing() }
            }
        }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_ICONS }.forEach { e ->
            runBlocking {
                val store = WatchAppsStore.get(this@PhoneListenerService)
                runCatching { store.saveIcons(e.dataItem) }
                runCatching { Wearable.getDataClient(this@PhoneListenerService).deleteDataItems(e.dataItem.uri).await() }
                store.askMissing() // more than one batch may be missing
            }
        }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_DEVICES }.forEach { e ->
            DataMapItem.fromDataItem(e.dataItem).dataMap.getByteArray(Protocol.KEY_PAYLOAD)
                ?.let(Protocol::decodeWatchDevices)?.let { runBlocking { recordWatchDevices(it) } }
        }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_BACKUP_DATA }.forEach { e ->
            runBlocking {
                runCatching { BackupManager.readAsset(this@PhoneListenerService, e.dataItem) }.getOrNull()
                    ?.let { (id, bytes) -> BackupManager.onWatchBlob(id, bytes) }
                runCatching { Wearable.getDataClient(this@PhoneListenerService).deleteDataItems(e.dataItem.uri).await() }
            }
        }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_BACKLOG }.forEach { e ->
            runBlocking { runCatching { WatchBacklogReceiver.onBatch(this@PhoneListenerService, e.dataItem) } }
        }
        val states = events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_BATTERY }
            .mapNotNull { e ->
                val map = DataMapItem.fromDataItem(e.dataItem).dataMap
                map.getByteArray(Protocol.KEY_PAYLOAD)?.let(Protocol::decodeState)?.also {
                    // Timing for the plug-in to phone latency: when the watch built the report and when it arrived here.
                    val sent = if (map.containsKey(Protocol.KEY_SENT_AT)) map.getLong(Protocol.KEY_SENT_AT) else it.timestampMs
                    android.util.Log.i("WatchPower", "watch report received at ${System.currentTimeMillis()}, ${System.currentTimeMillis() - sent} ms after it was sent, charge=${it.chargeState}")
                }
            }
        if (states.isEmpty()) return
        // WearableListenerService callbacks run on a background thread; blocking briefly is fine.
        runBlocking { states.forEach { Repository.get(this@PhoneListenerService).record(it, Source.WATCH) } }
        MonitorService.requestPush(this, urgent = false)
    }

    /** Bluetooth devices paired to the watch: shown like other accessories, id "watchbt:<address>". */
    private suspend fun recordWatchDevices(devices: List<BatteryState>) {
        val repo = Repository.get(this)
        val now = System.currentTimeMillis()
        val ids = devices.map { "watchbt:${it.deviceId}" }.toSet()
        devices.forEach { d ->
            val kind = if (d.kind == DeviceKind.OTHER) Protocol.kindFromName(d.name) else d.kind
            repo.record(d.copy(deviceId = "watchbt:${d.deviceId}", kind = kind, connected = true, timestampMs = now), Source.WATCH)
        }
        // A device the watch no longer lists has left: keep its last level, mark it not connected.
        repo.devices.first().filter { it.deviceId.startsWith("watchbt:") && it.deviceId !in ids }
            .forEach { repo.markDisconnected(it.deviceId, now) }
        MonitorService.requestPush(this, urgent = false)
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == Protocol.PATH_REQUEST_REFRESH) MonitorService.requestPush(this, urgent = true)
        if (event.path == Protocol.PATH_UPDATE_STATUS) com.rehansyed.batterysync.update.AppUpdates.onWatchStatus(event.data)
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.nodes.isNotEmpty()) MonitorService.requestPush(this, urgent = true)
    }
}
