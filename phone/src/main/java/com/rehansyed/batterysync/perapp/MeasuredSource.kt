package com.rehansyed.batterysync.perapp

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.shared.AppUsageMath
import com.rehansyed.batterysync.shared.MeasuredStats

/**
 * Real per-app numbers from Android's own battery accounting ("Measured"). `BatteryUsageStats` is a
 * hidden API, so this reads `dumpsys batterystats --checkin`, which any app holding BATTERY_STATS and
 * DUMP may run (granted once with `pm grant`, Shizuku or the Automate flow; see Data source).
 */
object MeasuredSource {
    fun available(context: Context): Boolean =
        granted(context, Manifest.permission.BATTERY_STATS) && granted(context, Manifest.permission.DUMP)

    /** Stats since the last full charge, or null when the permissions or the command are not there. */
    fun read(context: Context): MeasuredStats? {
        if (!available(context)) return null
        return runCatching {
            val proc = ProcessBuilder("dumpsys", "batterystats", "--checkin").redirectErrorStream(true).start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            AppUsageMath.parseCheckin(text)
        }.getOrNull()
    }

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
