package com.rehansyed.batterysync.wear

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.runBlocking

/** Phone → watch data, and the phone app appearing or leaving. */
class WearListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        var changed = false
        // The phone's cursor for the offline backlog: keep it, prune, and send the next batch if the cursor moved.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_BACKLOG_ACK }.forEach { e ->
            val map = DataMapItem.fromDataItem(e.dataItem).dataMap
            if (map.containsKey(Protocol.KEY_BACKLOG_ACK)) runBlocking { WatchBacklogSync.onAck(this@WearListenerService, map.getLong(Protocol.KEY_BACKLOG_ACK)) }
        }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Protocol.PATH_WATCH_RESTORE }
            .forEach { e -> runBlocking { WatchBackup.restore(this@WearListenerService, e.dataItem) } }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path != Protocol.PATH_WATCH_RESTORE }.forEach { e ->
            val bytes = DataMapItem.fromDataItem(e.dataItem).dataMap.getByteArray(Protocol.KEY_PAYLOAD) ?: return@forEach
            when (e.dataItem.uri.path) {
                // Only a report that differs from the stored one redraws the complications and tiles.
                Protocol.PATH_PHONE_BATTERY -> if (WearState.savePhone(this, bytes)) changed = true
                Protocol.PATH_DEVICES -> if (WearState.saveDevices(this, bytes)) changed = true
                Protocol.PATH_WATCH_SETTINGS -> ChargingScreenRotation.onSettings(this, bytes)
            }
        }
        if (changed) WearState.refreshComplications(this)
        // Piggyback: when the phone talks to us, report the watch too if it changed. At most once a minute: the checks read the battery
        // and the bonded devices, and the periodic report and the charge worker cover the rest.
        val now = System.currentTimeMillis()
        if (now - lastPiggybackMs >= PIGGYBACK_GAP_MS || now < lastPiggybackMs) {
            lastPiggybackMs = now
            runBlocking { WearState.reportWatch(this@WearListenerService); WatchDeviceReporter.report(this@WearListenerService) }
        }
    }

    /** The phone sending a newer watch build (sideload builds only; the Play build ignores it).
     * Only starts the transfer; Play services writes the file even while this process is frozen. */
    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path.startsWith(WatchUpdates.CHANNEL_PREFIX)) WatchUpdates.receive(this, channel)
    }

    /** The file transfer finished (or broke): the sideload build verifies and stages it. */
    override fun onInputClosed(channel: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
        if (channel.path.startsWith(WatchUpdates.CHANNEL_PREFIX)) {
            WatchUpdates.onInputClosed(this, channel, closeReason, appSpecificErrorCode)
        }
    }

    /** The phone asking for fresh per-app numbers now, or to ring the watch (Find watch). */
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            Protocol.PATH_REQUEST_WATCH_APPS -> runBlocking { WatchAppsReporter.report(this@WearListenerService, force = true) }
            Protocol.PATH_ICONS_REQUEST -> runBlocking { WatchAppsReporter.sendIcons(this@WearListenerService, event.data.decodeToString()) }
            Protocol.PATH_WATCH_BACKUP -> runBlocking { WatchBackup.reply(this@WearListenerService, event.data.decodeToString()) }
            Protocol.PATH_FIND_WATCH ->
                if (event.data.decodeToString() == Protocol.FIND_STOP) FindWatch.stop(this) else FindWatch.start(this)
        }
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        // Phone came or went: the complications switch between live and "not connected".
        WearState.refreshComplications(this)
        // The phone is back: send the readings it missed.
        if (info.nodes.isNotEmpty()) runBlocking { WatchBacklogSync.sync(this@WearListenerService, force = true) }
    }

    private companion object {
        const val PIGGYBACK_GAP_MS = 60_000L
        @Volatile var lastPiggybackMs = 0L
    }
}
