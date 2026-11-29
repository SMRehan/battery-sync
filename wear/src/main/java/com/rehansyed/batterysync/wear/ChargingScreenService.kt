package com.rehansyed.batterysync.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Holds the watch app awake while the charging screen is turned, and does the turn.
 *
 * Why it exists: Android caches a background app, and sends the power broadcasts with the deferral policy
 * "until active", so a cached app hears the unplug only when it is next active (28 s and more on a Pixel Watch 2,
 * in v0.1.5 often not until the app was opened), leaving the display turned on the wrist. A foreground service keeps
 * the app out of the cached state, so [WatchPowerWatcher] hears the unplug at once and puts the display back. It also
 * gives Auto its accelerometer read ([ChargingScreenRotation.senseOrientation]): a background app gets no motion
 * sensor events.
 *
 * Started on the charger ([ChargingScreenRotation.onCharging]); Android lets a background job or receiver start it
 * only while the app is exempt from battery optimisation. It stops itself when nothing is turned, and is stopped
 * when the display is put back. Its notification (minimum importance) shows only while the screen is turned.
 */
class ChargingScreenService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, notification())
        }
        if (started.isFailure) {
            Log.w(TAG, "could not go foreground", started.exceptionOrNull())
            running = false
            ChargingScreenRotation.sync(this)
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            ChargingScreenRotation.senseIfAuto(this@ChargingScreenService)
            ChargingScreenRotation.sync(this@ChargingScreenService)
            WearState.reportWatch(this@ChargingScreenService)
            // Nothing turned (Off, lying flat, upright already, or off the charger): no reason to hold the app awake.
            if (ChargingScreenRotation.appliedTurns(this@ChargingScreenService) == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        // The hold is gone: a display still turned now would miss the unplug, so put it back (no-op if not turned).
        ChargingScreenRotation.sync(this)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Charging screen", NotificationManager.IMPORTANCE_MIN))
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bs_watch)
            .setContentTitle("Charging screen turned")
            .setContentText("Turns back when the watch comes off its charger")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "ChargingRotation"
        private const val CHANNEL = "charging-screen"
        private const val ID = 4201

        /** Whether the service is up in this process: only then may the display turn ([ChargingRotation.next]'s `held`). */
        @Volatile var running: Boolean = false
            private set

        /** Starts (or re-runs) it; false when Android refuses (no battery optimisation exemption). */
        fun start(c: Context): Boolean = runCatching {
            c.startForegroundService(Intent(c, ChargingScreenService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "keep-alive not started: ${it.message}")
            false
        }

        fun stop(c: Context) {
            if (running) c.stopService(Intent(c, ChargingScreenService::class.java))
        }
    }
}
