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
 * A foreground service of a few seconds that reads the accelerometer for the charging screen's Auto turn
 * ([ChargingScreenRotation.senseOrientation]), applies the result and stops. It exists because Android
 * delivers no motion sensor events to an app in the background. Started from the charging worker or the
 * phone's setting change; Android allows that only while the app is exempt from battery optimisation.
 * Its notification never shows: Android holds a foreground service's notification back for 10 s.
 */
class OrientationSenseService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(ID, notification())
        }
        if (started.isFailure) {
            Log.w(TAG, "could not go foreground", started.exceptionOrNull())
            ChargingScreenRotation.sync(this)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                ChargingScreenRotation.senseOrientation(this@OrientationSenseService)
                ChargingScreenRotation.sync(this@OrientationSenseService)
                WearState.reportWatch(this@OrientationSenseService)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    /** A short service that runs past its 3-minute limit: stop (the read takes seconds, so this is a hang). */
    override fun onTimeout(startId: Int) {
        stopSelf(startId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Charging screen", NotificationManager.IMPORTANCE_MIN))
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bs_watch)
            .setContentTitle("Checking how the watch sits on its charger")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "ChargingRotation"
        private const val CHANNEL = "charging-screen"
        private const val ID = 4201

        /** Starts a read; false when Android refuses (no battery optimisation exemption), so the caller applies without one. */
        fun start(c: Context): Boolean = runCatching {
            c.startForegroundService(Intent(c, OrientationSenseService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "orientation read not started: ${it.message}")
            false
        }
    }
}
