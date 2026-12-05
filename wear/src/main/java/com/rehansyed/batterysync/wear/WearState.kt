package com.rehansyed.batterysync.wear

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.util.Base64
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.CurrentCalibration
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceNaming
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.ReadingStoreRule
import com.rehansyed.batterysync.shared.WatchCurrent
import com.rehansyed.batterysync.wear.complication.CombinedComplicationService
import com.rehansyed.batterysync.wear.complication.LowestComplicationService
import com.rehansyed.batterysync.wear.complication.PhoneComplicationService
import com.rehansyed.batterysync.wear.complication.RingComplicationService
import com.rehansyed.batterysync.wear.complication.WatchComplicationService
import com.rehansyed.batterysync.wear.tile.BatteryTiles
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Cached phone data on the watch, plus the watch's own battery. */
object WearState {
    private const val PREFS = "wear-state"
    private const val KEY_PHONE = "phone"
    private const val KEY_DEVICES = "devices"
    private const val KEY_LAST_SENT = "last_sent"
    private const val KEY_LAST_SENT_MS = "last_sent_ms"
    private const val KEY_CUR_MULT = "current_multiplier"
    private const val KEY_CUR_INVERT = "current_invert"
    private const val KEY_DEBUG_REACH = "debug_reach"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Stores the phone's report; false when it is the one already stored (nothing to redraw). */
    fun savePhone(c: Context, bytes: ByteArray): Boolean = saveIfChanged(c, KEY_PHONE, bytes)

    /** Stores the phone's device list; false when it is the one already stored. */
    fun saveDevices(c: Context, bytes: ByteArray): Boolean = saveIfChanged(c, KEY_DEVICES, bytes)

    private fun saveIfChanged(c: Context, key: String, bytes: ByteArray): Boolean {
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val p = prefs(c)
        if (p.getString(key, null) == encoded) return false
        p.edit().putString(key, encoded).apply()
        return true
    }

    fun phone(c: Context): BatteryState? =
        prefs(c).getString(KEY_PHONE, null)?.let { Protocol.decodeState(Base64.decode(it, Base64.NO_WRAP)) }

    fun devices(c: Context): List<BatteryState> =
        prefs(c).getString(KEY_DEVICES, null)?.let { Protocol.decodeDevices(Base64.decode(it, Base64.NO_WRAP)) }.orEmpty()

    /** Whether the phone app is reachable right now (bounded wait so complications never hang). */
    suspend fun phoneReachable(c: Context): Boolean = debugReach(c) ?: withTimeoutOrNull(1_500) {
        Wearable.getCapabilityClient(c)
            .getCapability(Protocol.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE).await()
            .nodes.isNotEmpty()
    } ?: false

    /** Debug builds only: the reach a test seeded (`SeedReceiver`), so complications can be checked on an emulator with no phone. */
    private fun debugReach(c: Context): Boolean? =
        if (BuildConfig.DEBUG && prefs(c).contains(KEY_DEBUG_REACH)) prefs(c).getBoolean(KEY_DEBUG_REACH, false) else null

    internal fun setDebugReach(c: Context, reachable: Boolean?) {
        prefs(c).edit().apply { if (reachable == null) remove(KEY_DEBUG_REACH) else putBoolean(KEY_DEBUG_REACH, reachable) }.apply()
    }

    /** The watch's own battery from the sticky intent. */
    fun watchState(c: Context): BatteryState? {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val raw = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1).takeIf { it >= 0 } ?: return null
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val status = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> ChargeState.CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> ChargeState.FULL
            else -> if (plugged) ChargeState.CHARGING else ChargeState.DISCHARGING
        }
        val bm = c.getSystemService(BatteryManager::class.java)
        val rawCurrent = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val currentMa = WatchCurrent.toMa(rawCurrent, status, learnCurrent(c, rawCurrent, status))
        val names = watchNames(c)
        return BatteryState(
            deviceId = "watch",
            name = names.name,
            model = names.model,
            kind = DeviceKind.WATCH,
            level = (raw * 100f / scale).roundToInt(),
            chargeState = status,
            currentMa = currentMa,
            temperatureC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 }?.let { if (it < 50) it * 1000 else it },
            timestampMs = System.currentTimeMillis(),
            appVersionCode = installedVersionCode(c),
            appVersionName = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull(),
            appInstallAllowed = WatchUpdates.installAllowed(c),
            chargingRotationAllowed = ChargingScreenRotation.canWrite(c),
            chargingAutoAllowed = ChargingScreenRotation.autoAllowed(c),
            chargingTurns = ChargingScreenRotation.appliedTurns(c),
        )
    }

    private val currentSamples = mutableListOf<Long>()
    private var currentSamplesCharging: Boolean? = null

    /**
     * The watch's current calibration (units and sign differ between watches): loaded from the preferences, else learned from raw
     * readings taken while the direction is known, like the phone's reader, and saved once learned. Null until then.
     */
    @Synchronized
    private fun learnCurrent(c: Context, raw: Long?, state: ChargeState): CurrentCalibration? {
        val p = prefs(c)
        if (p.contains(KEY_CUR_MULT)) return CurrentCalibration(p.getInt(KEY_CUR_MULT, 1), p.getBoolean(KEY_CUR_INVERT, false))
        if (raw == null || raw == Long.MIN_VALUE || raw == 0L || !WatchCurrent.teaches(state)) return null
        val charging = state == ChargeState.CHARGING
        if (currentSamplesCharging != charging) { currentSamples.clear(); currentSamplesCharging = charging }
        currentSamples += raw
        if (currentSamples.size > WatchCurrent.MAX_SAMPLES) currentSamples.removeAt(0)
        val learned = CurrentCalibration.calibrate(currentSamples, charging) ?: return null
        p.edit().putInt(KEY_CUR_MULT, learned.multiplierToMicroAmps).putBoolean(KEY_CUR_INVERT, learned.invertSign).apply()
        return learned
    }

    /**
     * The watch's own name as the title (Settings.Global device_name, else the Bluetooth adapter name when the app may read it,
     * else the model) and its model as the secondary line ([DeviceNaming.friendlyWatchModel] of Build.MODEL).
     */
    fun watchNames(c: Context): DeviceNaming.Names {
        val model = DeviceNaming.friendlyWatchModel(Build.MODEL)
        // Both settings are tried: a device_name that is just the model must not hide a bluetooth_name the owner set. Neither is the
        // alias the phone shows ("SMR's Watch" is set on the phone), so the phone's Bluetooth alias still beats this text there.
        val alias = listOf(
            runCatching { android.provider.Settings.Global.getString(c.contentResolver, "device_name") }.getOrNull(),
            runCatching { android.provider.Settings.Secure.getString(c.contentResolver, "bluetooth_name") }.getOrNull(),
        ).firstOrNull { !it.isNullOrBlank() && !DeviceNaming.sameText(it, Build.MODEL) && !DeviceNaming.sameText(it, model) }
        return DeviceNaming.resolve(alias = alias, systemName = model)
    }

    /** This watch app's version code (reported so the phone knows when to offer an update). */
    fun installedVersionCode(c: Context): Long =
        runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode }.getOrDefault(0L)

    /**
     * Sends the watch's battery to the phone when the level or charge state changed since the
     * last send, when the last send is [ReadingStoreRule.REPEAT_MS] old (a heartbeat, so the phone's chart has a point
     * at least every 15 minutes while the watch sits at a steady level, e.g. 100 % on its charger), or when [force].
     * Urgent on a charge-state change.
     */
    suspend fun reportWatch(c: Context, force: Boolean = false) {
        val s = watchState(c)?.let { WatchHealthTracker.attach(c, it) } ?: return
        WatchLevelHistory.record(c, s)
        // The version and the install permission are part of the key, so the first report after an update
        // (or after the one-time grant) always goes out.
        // The charging screen's grants and turn too, so the phone's setting row follows them within a report.
        val key = "${s.level}:${s.isCharging}:${s.appVersionCode}:${s.appInstallAllowed}" +
            ":${s.chargingRotationAllowed}:${s.chargingAutoAllowed}:${s.chargingTurns}"
        val last = prefs(c).getString(KEY_LAST_SENT, null)
        val now = System.currentTimeMillis()
        val lastMs = prefs(c).getLong(KEY_LAST_SENT_MS, 0L).takeIf { it > 0 }
        if (!force && key == last && !ReadingStoreRule.repeatDue(lastMs, now)) return
        val chargeChanged = last?.split(':')?.getOrNull(1) != s.isCharging.toString()
        val req = PutDataMapRequest.create(Protocol.PATH_WATCH_BATTERY).apply {
            dataMap.putByteArray(Protocol.KEY_PAYLOAD, Protocol.encode(s))
            // Makes every report a changed item, so the Data Layer delivers a heartbeat too.
            dataMap.putLong(Protocol.KEY_SENT_AT, now)
        }.asPutDataRequest()
        if (chargeChanged || force) req.setUrgent()
        if (chargeChanged) android.util.Log.i("WatchPower", "charge change sent: charging=${s.isCharging} at $now, ${now - WatchPowerWatcher.lastEventMs} ms after the last power event")
        runCatching { Wearable.getDataClient(c).putDataItem(req).await() }
            .onSuccess { prefs(c).edit().putString(KEY_LAST_SENT, key).putLong(KEY_LAST_SENT_MS, now).apply() }
        refreshComplications(c, watchOnly = true)
    }

    /** Asks the system to re-query our complications (push model). */
    fun refreshComplications(c: Context, watchOnly: Boolean = false) {
        val services = if (watchOnly) listOf(WatchComplicationService::class.java, CombinedComplicationService::class.java, RingComplicationService::class.java)
        else listOf(
            PhoneComplicationService::class.java, CombinedComplicationService::class.java,
            WatchComplicationService::class.java, LowestComplicationService::class.java,
            RingComplicationService::class.java,
        )
        services.forEach { ComplicationDataSourceUpdateRequester.create(c, ComponentName(c, it)).requestUpdateAll() }
        BatteryTiles.requestUpdate(c)
    }
}
