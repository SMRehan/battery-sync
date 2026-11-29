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
 * The display turns only inside [ChargingScreenService], a foreground service that holds the app out of the cached
 * state for as long as the screen is turned: Android holds power broadcasts back from a cached app until it is next
 * active, which in v0.1.5 left the display turned on the wrist after unplugging. With the service up,
 * [WatchPowerWatcher] hears the unplug at once and [sync] puts the user's rotation back. The service also reads the
 * accelerometer for Auto (a background app gets no motion sensor events).
 *
 * Runs from [WatchPowerWatcher] (power events), [ChargeWatchWorker] (fallback, about 12 s after the watch goes on its
 * charger), the phone changing the setting, and app start and the periodic worker as a safety net. Any [sync] outside
 * the service, or after it is gone, puts the display back, so it is never left turned without the hold.
 *
 * Grants: WRITE_SETTINGS (a tap in the watch app opens Wear OS's "Modify system settings?" screen, [openAllowScreen];
 * [ChargingRotation.ALLOW_ROTATION_COMMAND] is the adb fallback) and the battery optimisation exemption, without which
 * Android refuses to start the service from the background ([ChargingRotation.ALLOW_BACKGROUND_COMMAND]; Wear OS has
 * no screen for it, its request intent goes to a stub).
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

    /**
     * Opens Wear OS's "Modify system settings?" screen for this app (the same intent phone apps use). Must come from a
     * tap in the open app: Android blocks a background app from opening Settings. False if the watch has no such screen.
     */
    fun openAllowScreen(c: Context): Boolean = runCatching {
        c.startActivity(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${c.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrElse {
        Log.w(TAG, "no Modify system settings screen: ${it.message}")
        false
    }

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
     * The watch is (or may be) charging: start the keep-alive service, which reads the orientation for Auto, turns
     * the display and stays up while it is turned. If Android refuses the service, nothing turns ([sync] without the hold).
     */
    fun onCharging(c: Context) {
        val app = c.applicationContext
        if (mode(app) != Mode.OFF && isPlugged(app) && canWrite(app) && ChargingScreenService.start(app)) return
        sync(app)
    }

    /** Auto on the charger: read how the watch sits (call from [ChargingScreenService], where sensors deliver). */
    suspend fun senseIfAuto(c: Context) {
        if (mode(c) == Mode.AUTO && isPlugged(c.applicationContext)) senseOrientation(c)
    }

    /**
     * Brings the display in line with the choice, the charger and the last orientation read. [unplugged]
     * is set when the caller knows the watch just came off (the power receiver, or the charging worker stopped
     * for its constraint), so a sticky battery intent that has not caught up yet cannot keep the display turned.
     * The display turns only while [ChargingScreenService] is up; putting it back also stops the service.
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
        val held = ChargingScreenService.running
        val step = ChargingRotation.next(mode(app), plugged, canWrite(app), held, current, auto, saved(app), sensed)
        if (step == Step.None) {
            // Off the charger with nothing turned: the hold has no job (the service stops itself in other cases).
            if (!plugged) ChargingScreenService.stop(app)
            return
        }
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
                    Log.i(TAG, "display restored to rotation ${step.saved.rotation}" + if (held) "" else " (no keep-alive)")
                    ChargingScreenService.stop(app)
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
