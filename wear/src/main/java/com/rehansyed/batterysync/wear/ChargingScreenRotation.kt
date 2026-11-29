package com.rehansyed.batterysync.wear

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.ChargingRotation
import com.rehansyed.batterysync.shared.ChargingRotation.Mode
import com.rehansyed.batterysync.shared.ChargingRotation.Saved
import com.rehansyed.batterysync.shared.ChargingRotation.Step
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Turns the watch's display while it charges (rules in [ChargingRotation]), for stands that hold the
 * watch sideways or upside down, and puts the user's own rotation back the moment it comes off.
 * The phone owns the choice ([Protocol.PATH_WATCH_SETTINGS]); the watch only applies it.
 *
 * Runs from [ChargeWatchWorker] (started about 12 s after the watch goes on its charger, stopped as soon
 * as it comes off), from the phone changing the setting, and from app start and the periodic worker as a
 * safety net, so the display is never left turned on the wrist.
 *
 * Auto reads the accelerometer in [OrientationSenseService]: a background app gets no motion sensor events,
 * so the read runs in a foreground service of a few seconds, which a background job may start only when the
 * app is exempt from battery optimisation ([ChargingRotation.ALLOW_AUTO_COMMAND]). Changing the rotation needs
 * WRITE_SETTINGS ([ChargingRotation.ALLOW_ROTATION_COMMAND]). Wear OS has no screen for either; both are adb grants.
 */
object ChargingScreenRotation {
    private const val TAG = "ChargingRotation"
    private const val PREFS = "charging-rotation"
    private const val KEY_MODE = "mode"
    private const val KEY_SAVED_ROTATION = "saved_rotation"
    private const val KEY_SAVED_AUTO = "saved_auto"
    private const val KEY_SENSED = "sensed_rotation"

    /** Samples averaged for one reading (about 0.5 s at the game rate). */
    private const val SAMPLES = 12

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(c: Context): Mode = Mode.parse(prefs(c).getString(KEY_MODE, null))

    /** Whether the one-time WRITE_SETTINGS grant is in place. */
    fun canWrite(c: Context): Boolean = Settings.System.canWrite(c)

    /** Whether Auto can start its sensor service from the background (battery optimisation off). */
    fun autoAllowed(c: Context): Boolean =
        c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

    /** Quarter turns clockwise applied for the charging screen right now, null when the display is the user's own. */
    fun appliedTurns(c: Context): Int? {
        val saved = saved(c) ?: return null
        return Math.floorMod(currentRotation(c) - saved.rotation, 4).takeIf { it != 0 }
    }

    /** The phone's choice arrived: keep it and apply it (Auto reads the sensor first if the watch is charging). */
    fun onSettings(c: Context, bytes: ByteArray) {
        val mode = Mode.parse(ChargingRotation.decodeSettings(bytes)?.chargingRotation)
        if (mode == mode(c) && prefs(c).contains(KEY_MODE)) return
        prefs(c).edit().putString(KEY_MODE, mode.name).apply()
        Log.i(TAG, "phone set the charging screen to $mode")
        onCharging(c)
    }

    /** A watch that has never heard the phone's choice (fresh install) reads the stored DataItem. */
    suspend fun loadSettingsIfMissing(c: Context) {
        if (prefs(c).contains(KEY_MODE)) return
        val items = runCatching {
            Wearable.getDataClient(c).getDataItems(Uri.parse("wear://*${Protocol.PATH_WATCH_SETTINGS}")).await()
        }.getOrNull() ?: return
        try {
            items.firstOrNull()?.let { DataMapItem.fromDataItem(it).dataMap.getByteArray(Protocol.KEY_PAYLOAD) }
                ?.let { onSettings(c, it) }
        } finally {
            items.release()
        }
    }

    /**
     * The watch is (or may be) charging: for Auto, read the orientation in the sensor service (it calls
     * [sync] when done); otherwise apply straight away.
     */
    fun onCharging(c: Context) {
        val app = c.applicationContext
        if (mode(app) == Mode.AUTO && isPlugged(app) && canWrite(app) && OrientationSenseService.start(app)) return
        sync(app)
    }

    /**
     * Brings the display in line with the choice, the charger and the last orientation read. [unplugged]
     * is set when the caller knows the watch just came off (the charging worker stopped for its
     * constraint), so a sticky battery intent that has not caught up yet cannot keep the display turned.
     */
    @Synchronized
    fun sync(c: Context, unplugged: Boolean = false) {
        val app = c.applicationContext
        val plugged = !unplugged && isPlugged(app)
        val cr = app.contentResolver
        val current = currentRotation(app)
        val auto = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val sensed = if (plugged) prefs(app).getInt(KEY_SENSED, -1).takeIf { it in 0..3 } else null
        if (!plugged) prefs(app).edit().remove(KEY_SENSED).apply()
        val step = ChargingRotation.next(mode(app), plugged, canWrite(app), current, auto, saved(app), sensed)
        if (step == Step.None) return
        runCatching {
            when (step) {
                is Step.Apply -> {
                    // On disk before the display turns, so a crash right after can still put it back.
                    step.save?.let { s ->
                        prefs(app).edit().putInt(KEY_SAVED_ROTATION, s.rotation).putBoolean(KEY_SAVED_AUTO, s.autoRotate).commit()
                    }
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                    Settings.System.putInt(cr, Settings.System.USER_ROTATION, step.rotation)
                    Log.i(TAG, "charging: display turned to rotation ${step.rotation} (was $current)")
                }
                is Step.Restore -> {
                    Settings.System.putInt(cr, Settings.System.USER_ROTATION, step.saved.rotation)
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if (step.saved.autoRotate) 1 else 0)
                    prefs(app).edit().remove(KEY_SAVED_ROTATION).remove(KEY_SAVED_AUTO).commit()
                    Log.i(TAG, "display restored to rotation ${step.saved.rotation}")
                }
                Step.None -> Unit
            }
        }.onFailure { Log.w(TAG, "could not change the display rotation", it) }
    }

    /**
     * Reads the accelerometer once (needs the app in the foreground or a foreground service) and keeps the
     * upright rotation for [sync]. A watch lying flat clears it; no events within 3 s keeps the last one.
     */
    suspend fun senseOrientation(c: Context) {
        val app = c.applicationContext
        val reading = readAccelerometer(app)
        if (reading == null) {
            Log.w(TAG, "no accelerometer reading (app in the background without its foreground service?)")
            return
        }
        val (x, y, z) = reading
        val sensed = ChargingRotation.rotationFromGravity(x, y, z, current = currentRotation(app))
        Log.i(TAG, "accelerometer %.1f %.1f %.1f → %s".format(x, y, z, sensed?.toString() ?: "flat"))
        prefs(app).edit().apply { if (sensed == null) remove(KEY_SENSED) else putInt(KEY_SENSED, sensed) }.apply()
    }

    private suspend fun readAccelerometer(c: Context): Triple<Float, Float, Float>? = withTimeoutOrNull(3_000) {
        val sm = c.getSystemService(SensorManager::class.java) ?: return@withTimeoutOrNull null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return@withTimeoutOrNull null
        suspendCancellableCoroutine { cont ->
            val sum = FloatArray(3)
            var n = 0
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    sum[0] += e.values[0]; sum[1] += e.values[1]; sum[2] += e.values[2]
                    if (++n >= SAMPLES) {
                        sm.unregisterListener(this)
                        if (cont.isActive) cont.resume(Triple(sum[0] / n, sum[1] / n, sum[2] / n))
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            cont.invokeOnCancellation { sm.unregisterListener(listener) }
        }
    }

    private fun saved(c: Context): Saved? {
        val p = prefs(c)
        if (!p.contains(KEY_SAVED_ROTATION)) return null
        return Saved(p.getInt(KEY_SAVED_ROTATION, 0), p.getBoolean(KEY_SAVED_AUTO, false))
    }

    private fun isPlugged(c: Context): Boolean =
        (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    /** The display's rotation now, falling back to the stored setting. */
    private fun currentRotation(c: Context): Int =
        c.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            ?: Settings.System.getInt(c.contentResolver, Settings.System.USER_ROTATION, 0)
}
