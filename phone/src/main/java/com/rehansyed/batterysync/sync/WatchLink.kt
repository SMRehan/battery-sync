package com.rehansyed.batterysync.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.tasks.await

/** Phone → watch live link: is the watch app reachable, and "Find watch". */
object WatchLink {
    private const val TAG = "WatchLink"

    /** Watches with the battery-sync app that the phone can talk to right now. */
    suspend fun reachableNodes(context: Context): List<Node> =
        runCatching {
            Wearable.getCapabilityClient(context)
                .getCapability(Protocol.CAPABILITY_WEAR, CapabilityClient.FILTER_REACHABLE).await().nodes.toList()
        }.getOrDefault(emptyList())

    suspend fun isReachable(context: Context): Boolean = reachableNodes(context).isNotEmpty()

    /** Asks every reachable watch to start or stop ringing; false if no watch could be reached. */
    suspend fun sendFind(context: Context, start: Boolean): Boolean {
        val nodes = reachableNodes(context)
        if (nodes.isEmpty()) return false
        val payload = (if (start) Protocol.FIND_START else Protocol.FIND_STOP).encodeToByteArray()
        var sent = false
        for (node in nodes) {
            runCatching { Wearable.getMessageClient(context).sendMessage(node.id, Protocol.PATH_FIND_WATCH, payload).await() }
                .onSuccess { sent = true }
                .onFailure { Log.w(TAG, "find-watch to ${node.id} failed: ${it.message}") }
        }
        return sent
    }
}
