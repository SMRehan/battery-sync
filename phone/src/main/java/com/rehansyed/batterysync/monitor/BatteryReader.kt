package com.rehansyed.batterysync.monitor

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.ChargeStateRules
import com.rehansyed.batterysync.shared.CurrentCalibration
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceNaming
import kotlin.math.roundToInt

/** A raw phone reading plus fields that are not part of the Data Layer payload. */
data class PhoneReading(
    val state: BatteryState,
    val chargeCounterUah: Long?,
    val currentUa: Long?,
    val cycleCount: Int?,
    val systemHealthPct: Int?,
)

/**
 * Reads the phone's battery from the sticky ACTION_BATTERY_CHANGED intent and BatteryManager.
 *
 * Current: CURRENT_NOW normalised with a learned [CurrentCalibration] (units and sign vary by
 * device). Charge counter: CHARGE_COUNTER in µAh, used for session capacity when sane.
 * State of health: BatteryManager property 10, only readable after the optional
 * `pm grant <pkg> android.permission.BATTERY_STATS`.
 */
class BatteryReader(private val context: Context) {
    private val bm = context.getSystemService(BatteryManager::class.java)
    private val prefs = context.getSharedPreferences("battery-reader", Context.MODE_PRIVATE)
    private val calibrationSamples = mutableListOf<Long>()
    private var loggedPrivileged = false

    /** When this reader first saw the phone on power (null while unplugged, and when the app started with it already plugged in: unknown). */
    private var pluggedSinceMs: Long? = null
    private var lastPlugged: Boolean? = null

    var calibration: CurrentCalibration = loadCalibration()
        private set

    fun stickyIntent(): Intent? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    fun read(intent: Intent? = stickyIntent(), nowMs: Long = System.currentTimeMillis()): PhoneReading? {
        intent ?: return null
        val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
        if (rawLevel < 0) return null
        val level = (rawLevel * 100f / scale).roundToInt().coerceIn(0, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val reportedState = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> ChargeState.CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> ChargeState.FULL
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> if (plugged) ChargeState.NOT_CHARGING else ChargeState.DISCHARGING
            BatteryManager.BATTERY_STATUS_DISCHARGING -> ChargeState.DISCHARGING
            else -> if (plugged) ChargeState.CHARGING else ChargeState.DISCHARGING
        }
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            .takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 }
            ?.let { if (it < 50) it * 1000 else it }
        val rawCurrent = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            .takeIf { it != Long.MIN_VALUE && it != 0L }
        rawCurrent?.let { learnCalibration(it, reportedState) }
        val currentUa = rawCurrent?.let { calibration.toMicroAmps(it) }
        // Plugged in but the battery is giving current (adaptive charging hold, dock flapping): not charging. Not in the first
        // minutes after plug-in, when the current is still ramping up and Android already says charging (ChargeStateRules).
        if (plugged && lastPlugged == false) pluggedSinceMs = nowMs else if (!plugged) pluggedSinceMs = null
        lastPlugged = plugged
        val chargeState = ChargeStateRules.shown(reportedState, plugged, currentUa, pluggedSinceMs?.let { nowMs - it })
        val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            .takeIf { it != Int.MIN_VALUE && it > 0 }?.toLong()
        val cycles = cycleCountOf(intent)
        val soh = if (hasBatteryStats()) {
            val raw = runCatching { bm.getIntProperty(PROPERTY_STATE_OF_HEALTH) }
            if (!loggedPrivileged) {
                loggedPrivileged = true
                val dates = listOf(7, 8).map { p -> runCatching { bm.getLongProperty(p) } }
                android.util.Log.i("BatteryReader", "privileged probe: soh=$raw manufacture=${dates[0]} firstUse=${dates[1]}")
            }
            raw.getOrNull()?.takeIf { it in 1..100 }
        } else null

        val phoneNames = DeviceNaming.resolve(
            alias = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull(),
            systemName = Build.MODEL,
        )
        val state = BatteryState(
            deviceId = PHONE_ID,
            name = phoneNames.name,
            model = phoneNames.model,
            kind = DeviceKind.PHONE,
            level = level,
            chargeState = chargeState,
            currentMa = currentUa?.let { (it / 1000).toInt() },
            temperatureC = tempC,
            voltageMv = voltage,
            healthPct = soh?.toFloat(),
            connected = true,
            timestampMs = nowMs,
        )
        return PhoneReading(state, counter, currentUa, cycles, soh)
    }

    /** Android's own time to full in ms (BatteryManager.computeChargeTimeRemaining, API 28+); null when it does not know (-1). */
    fun chargeTimeRemainingMs(): Long? =
        runCatching { bm.computeChargeTimeRemaining() }.getOrNull()?.takeIf { it > 0 } // Pixel returns 0 (not -1) when unknown

    /** Whether the optional privileged grant is in place. */
    fun hasBatteryStats(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BATTERY_STATS) == PackageManager.PERMISSION_GRANTED

    /**
     * Design capacity from the hidden PowerProfile class (what AccuBattery and Energy Monitor
     * do). Non-SDK API: may be blocked on future Android versions, so it can return null.
     */
    fun designCapacityMah(): Double? = runCatching {
        val cls = Class.forName("com.android.internal.os.PowerProfile")
        val profile = cls.getConstructor(Context::class.java).newInstance(context)
        (cls.getMethod("getBatteryCapacity").invoke(profile) as Double).takeIf { it > 500 }
    }.getOrNull()
        // Android would not say: the maker's spec for this model, when the built-in table has it.
        ?: com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.lookup(com.rehansyed.batterysync.shared.SpecQuery(model = android.os.Build.MODEL))?.spec?.designCapacityMah

    /** Learns units and sign once from the first readings taken while discharging. */
    private fun learnCalibration(raw: Long, state: ChargeState) {
        if (prefs.contains(KEY_MULT)) return
        if (state != ChargeState.DISCHARGING && state != ChargeState.CHARGING) return
        calibrationSamples += raw
        val learned = CurrentCalibration.calibrate(calibrationSamples, charging = state == ChargeState.CHARGING) ?: return
        calibration = learned
        prefs.edit().putInt(KEY_MULT, learned.multiplierToMicroAmps).putBoolean(KEY_INVERT, learned.invertSign).apply()
    }

    private fun loadCalibration(): CurrentCalibration =
        if (prefs.contains(KEY_MULT)) CurrentCalibration(prefs.getInt(KEY_MULT, 1), prefs.getBoolean(KEY_INVERT, false))
        else CurrentCalibration.DEFAULT

    companion object {
        const val PHONE_ID = "phone"

        /** Android's own cycle count (EXTRA_CYCLE_COUNT of the battery-changed broadcast, API 34+, no privilege); null below API 34 or when absent. */
        fun cycleCountOf(intent: Intent?): Int? =
            if (intent != null && Build.VERSION.SDK_INT >= 34) intent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 } else null

        /** BatteryManager.BATTERY_PROPERTY_STATE_OF_HEALTH (system API, needs BATTERY_STATS). */
        private const val PROPERTY_STATE_OF_HEALTH = 10
        private const val KEY_MULT = "current_multiplier"
        private const val KEY_INVERT = "current_invert"
    }
}
