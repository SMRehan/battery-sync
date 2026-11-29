package com.rehansyed.batterysync.monitor

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.perapp.UsageAccess
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.CheckRow
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.StatusCheck
import com.rehansyed.batterysync.shared.StatusInputs
import com.rehansyed.batterysync.sync.WatchLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Gathers the Status check facts from Android and runs the shared rules. [current] is the one
 * live evaluation: the Status check page, the Devices banner and the Settings row all call it (on
 * open and on resume) and the service calls it hourly. The count of failing Needed rows it stores
 * is only a fallback for the banner while the live check is running, and it is rewritten (cleared
 * when everything passes) on every evaluation.
 */
object StatusChecker {
    private const val PREFS = "status_check"
    private const val KEY_FAILING = "failing"
    private const val KEY_CHECKED = "checkedMs"
    private val failingFlow = MutableStateFlow(UNLOADED)
    private const val UNLOADED = -2

    /** Needed rows failing at the last check; -1 before the first check. */
    fun failing(context: Context): StateFlow<Int> {
        if (failingFlow.value == UNLOADED) {
            failingFlow.value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_FAILING, -1)
        }
        return failingFlow
    }

    fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    /** Whether Android exempts this app from battery optimisation, read live (the exemption can be reset by a reinstall). */
    fun batteryUnrestricted(context: Context): Boolean =
        context.applicationContext.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.applicationContext.packageName) ?: false

    /** Evaluates every check now, stores the failing count (0 clears an old failure at once) and returns the rows. */
    suspend fun current(context: Context): List<CheckRow> {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val devices = Repository.get(app).devices.first()
        val phone = devices.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
        val watch = devices.firstOrNull { it.kind == DeviceKind.WATCH }
        val automate = PrivilegedStore(app).let { it.status(now, grantMissing = !BatteryReader(app).hasBatteryStats()) }
        val inputs = StatusInputs(
            nowMs = now,
            lastReadingMs = phone?.timestampMs,
            notificationsAllowed = app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true,
            batteryUnrestricted = batteryUnrestricted(app),
            nearbyAllowed = Build.VERSION.SDK_INT < 31 ||
                ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED,
            usageAccess = UsageAccess.isGranted(app),
            automate = automate.state,
            automateLastMs = automate.lastDataMs,
            watchName = watch?.name,
            watchReportMs = watch?.takeIf { it.appVersionCode != null }?.timestampMs,
            watchReachable = WatchLink.isReachable(app),
        )
        val rows = StatusCheck.rows(inputs, ::clock)
        val failing = StatusCheck.failing(rows)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_FAILING, failing).putLong(KEY_CHECKED, now).apply()
        failingFlow.value = failing
        return rows
    }

    /** First request of a permission shows Android's dialog; after that the only way is the settings page. */
    fun askedBefore(context: Context, key: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("asked_$key", false)

    fun markAsked(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("asked_$key", true).apply()
    }
}
