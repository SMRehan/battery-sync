package com.rehansyed.batterysync.wear

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.rehansyed.batterysync.shared.PowerEventRetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reports the watch's charge state the moment it is plugged in or taken off its charger, while the app process is alive.
 *
 * Power broadcasts cannot be declared in the manifest (implicit broadcast limits), so before this the only trigger was
 * the charging-constraint worker ([ChargeWatchWorker]), which the system starts when it gets to it (standby buckets can
 * make that minutes). A receiver registered at process start reacts immediately whenever the process is up (complications,
 * tiles, the listener service and the app keep it up); the worker stays as the fallback for when it is not. The same
 * events drive the charging screen turn ([ChargingScreenRotation]), so the display turns back the instant the watch comes off.
 *
 * Logs (tag "WatchPower") give the timestamps for measuring the plug-in to phone latency: the power event, each report,
 * and, in [WearState.reportWatch], every charge-state change sent.
 */
object WatchPowerWatcher {
    private const val TAG = "WatchPower"
    private val scope = CoroutineScope(Dispatchers.IO)

    /** When the last power event arrived (epoch ms), for the latency log in [WearState.reportWatch]. */
    @Volatile var lastEventMs: Long = 0L
        private set

    fun register(app: Application) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val expected = PowerEventRetry.expectedCharging(intent.action) ?: return
                val at = System.currentTimeMillis()
                lastEventMs = at
                Log.i(TAG, "power event ${intent.action} at $at")
                // The charging screen turn follows the same events (one receiver; ChargeWatchWorker is the fallback):
                // on the charger read the orientation and turn, off it put the user's rotation back at once.
                if (expected) ChargingScreenRotation.onCharging(context) else ChargingScreenRotation.sync(context, unplugged = true)
                val pending = goAsync()
                scope.launch {
                    try {
                        var attempts = 0
                        while (true) {
                            WearState.reportWatch(context, force = true)
                            attempts++
                            val actual = WearState.watchState(context)?.let { com.rehansyed.batterysync.shared.WatchPower.onPower(it) }
                            Log.i(TAG, "report $attempts sent ${System.currentTimeMillis() - at} ms after the event, charging=$actual expected=$expected")
                            if (!PowerEventRetry.shouldRetry(expected, actual, attempts)) break
                            delay(PowerEventRetry.DELAY_MS)
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }, filter)
    }
}
