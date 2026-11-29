package com.rehansyed.batterysync.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.DisplayUnits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The units setting as [DisplayUnits]; [capacityMah] is the design capacity (setting, else the system's). */
fun AppSettings.units(capacityMah: Double?): DisplayUnits = DisplayUnits(tempUnit, currentUnit, capacityMah)

/** Design capacity for % per hour: the user's override, else what the system reports; null if neither. */
fun AppSettings.capacityOrSystem(reader: BatteryReader): Double? = designCapacityMah.takeIf { it > 0 } ?: reader.designCapacityMah()

/** Live [DisplayUnits] for a composable: follows the settings; the system capacity is read once. */
@Composable
fun rememberDisplayUnits(): DisplayUnits {
    val context = LocalContext.current
    val settings by remember { SettingsStore(context).settings }.collectAsState(AppSettings())
    var system by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(Unit) { system = withContext(Dispatchers.IO) { BatteryReader(context).designCapacityMah() } }
    return settings.units(settings.designCapacityMah.takeIf { it > 0 } ?: system)
}

/**
 * The unit setting alone as [DisplayUnits] (no capacity: the system capacity is the phone's and costs a hidden-API read), for rows and pages
 * of other devices, whose rate text takes its capacity from the device's own state ([com.rehansyed.batterysync.shared.RateText]).
 */
@Composable
fun rememberRateUnits(): DisplayUnits {
    val context = LocalContext.current
    val settings by remember { SettingsStore(context).settings }.collectAsState(AppSettings())
    return settings.units(null)
}

/** Blocking-free one-shot version for non-UI code. */
suspend fun loadDisplayUnits(context: Context): DisplayUnits = withContext(Dispatchers.IO) {
    val s = SettingsStore(context).current()
    s.units(s.capacityOrSystem(BatteryReader(context)))
}
