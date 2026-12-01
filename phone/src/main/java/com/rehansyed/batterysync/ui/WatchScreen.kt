package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.DeviceSettings
import com.rehansyed.batterysync.shared.AccessoryHealth
import com.rehansyed.batterysync.shared.WatchHealth
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.launch

/** The watch: stats, health from its own charge counter, runtime per charge, settings. */
@Composable
fun WatchScreen(vm: AppViewModel, deviceId: String, onBack: () -> Unit, nav: DeviceNav = DeviceNav()) {
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val entity by rememberDeviceEntity(deviceId)
    val s = devices.firstOrNull { it.deviceId == deviceId } ?: return
    val points by rememberLevelPoints(deviceId, s.timestampMs)
    val week by vm.readings(deviceId, remember { System.currentTimeMillis() - 7 * 24 * 3_600_000L }).collectAsState(emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    val cycles = remember(points) { AccessoryHealth().cycles(points) }
    val monthAgo = now - 30 * 24 * 3_600_000L
    val perCharge = cycles.filter { it.endedAtMs >= monthAgo }.map { it.hoursPerFullCharge }.takeIf { it.isNotEmpty() }?.average()
    // The user's design capacity wins; else the maker's spec for the watch's model.
    val designFigure = remember(s.name, s.model, entity?.designCapacityMah) {
        com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.resolve(com.rehansyed.batterysync.shared.SpecQuery.of(s), userMah = entity?.designCapacityMah).mah
    }
    val design = designFigure.value
    val capacity = s.capacityMah
    // The watch reports healthPct itself only if it ever learns its design capacity; otherwise the phone divides.
    val health = s.healthPct?.toDouble() ?: if (capacity != null && design != null && design > 0) capacity / design * 100 else null
    val samples = s.capacitySamples ?: 0
    val learning = "Learning: ${(7 - ((now - (points.firstOrNull()?.timestampMs ?: now)) / (24 * 3_600_000L)).toInt()).coerceAtLeast(1)} more days"

    LazyColumn(contentPadding = deviceScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { DeviceHero(s, now) }
        item { SourceNote(com.rehansyed.batterysync.shared.ReadingSource.SYNC, "From the battery-sync watch app.", "Level, charging, temperature, voltage, health and history.") }
        item { HaFillNote(deviceId) }
        item { DeviceHistoryCard(deviceId, s.name) { nav.onHistory(deviceId) } }
        item { DeviceSection("Charges") }
        item { DeviceChargesSection(s, nav, s.timestampMs) }
        item {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val units = com.rehansyed.batterysync.data.rememberDisplayUnits()
                StatTile("Temperature", s.temperatureC?.let { units.tempValue(it) } ?: "–", units.tempLabel, null, Modifier.weight(1f))
                StatTile("Voltage", s.voltageMv?.let { "%.2f".format(it / 1000.0) } ?: "–", "V", null, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Health", health?.let { "%.0f".format(it) } ?: "–", "%", capacity?.let { "%.0f mAh measured".format(it) }, Modifier.weight(1f))
                StatTile("Per charge", perCharge?.let { "%.1f".format(it) } ?: "–", "h", "Average, 30 days", Modifier.weight(1f))
            }
        }
        item { DeviceSection("Coming up") }
        item { PredictionRow(R.drawable.ic_bs_clock, s.nextPrediction ?: "No prediction yet", null, learning) }
        item { DeviceSection("Health") }
        item {
            InfoCard {
                when {
                    capacity == null -> {
                        Text("First number after ${WatchHealth.MIN_SAMPLES} full charges", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        LinearProgressIndicator(progress = { samples.coerceAtMost(WatchHealth.MIN_SAMPLES) / WatchHealth.MIN_SAMPLES.toFloat() },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$samples of ${WatchHealth.MIN_SAMPLES} full charges" },
                            drawStopIndicator = {})
                        Text("$samples of ${WatchHealth.MIN_SAMPLES} full charges", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("The watch times charges that cover 60% or more of the battery and reads its own charge counter.",
                            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    health == null -> {
                        Text("%.0f mAh measured".format(capacity), style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("The watch doesn't report its design capacity. Enter it in mAh to see health as a percentage.",
                            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { sheet = true }) { Text("Add design capacity") }
                    }
                    else -> {
                        Text("%.0f%%".format(health), style = BatteryType.numeralLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text("Charge counter over full charges ÷ design capacity", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("%.0f mAh measured of %.0f mAh · %d full charges".format(capacity, design ?: capacity / health * 100, samples),
                            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (design != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Design capacity %.0f mAh".format(design), style = BatteryType.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { sheet = true }) { Text("Edit") }
                }
            }
        }
        item { CycleChart(cycles, null, "Runtime per charge") }
        item { DeviceSection("Last 7 days") }
        item { WeekLows(week) }
        item { DeviceSection("On this phone") }
        item { FindWatchRow() }
        item {
            val settings by vm.settings.collectAsState()
            SettingsGroup {
                WatchChargingScreenRule(com.rehansyed.batterysync.shared.ChargingRotation.Mode.parse(settings.watchChargingRotation), s) { m ->
                    vm.updateSettings { it.copy(watchChargingRotation = m.name) }
                }
            }
        }
        item { DeviceSettingsGroup(deviceId, entity, s.kind, week.lastOrNull()?.source, showTypeAndSource = false, onHidden = onBack) }
    }
    if (sheet) DesignCapacitySheet(
        sourceText = designFigure.sourceText,
        deviceName = s.name, designMah = design,
        onSave = { mah ->
            // The spec's own figure keeps following the spec instead of being stored as the user's value.
            val specMah = com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.lookup(com.rehansyed.batterysync.shared.SpecQuery.of(s))?.spec?.designCapacityMah
            scope.launch { DeviceSettings.get(context).setDesignCapacityMah(deviceId, mah.takeIf { it != specMah }) }
            sheet = false
        },
        onDismiss = { sheet = false },
    )
}
