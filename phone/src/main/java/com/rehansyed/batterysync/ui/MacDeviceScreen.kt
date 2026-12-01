package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.data.MacHealthStore
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.HealthLine
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthPoint
import com.rehansyed.batterysync.shared.MacHealth
import com.rehansyed.batterysync.shared.MacHealthPoint
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.ui.theme.BatteryType

/** The Mac itself (`mac:<id>`): its level and history like any device, and a Health section with the figures macOS reports. */
@Composable
fun MacDeviceScreen(vm: AppViewModel, deviceId: String, onBack: () -> Unit, nav: DeviceNav = DeviceNav()) {
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val entity by rememberDeviceEntity(deviceId)
    val s = devices.firstOrNull { it.deviceId == deviceId } ?: return
    val week by vm.readings(deviceId, remember { System.currentTimeMillis() - 7 * 24 * 3_600_000L }).collectAsState(emptyList())
    val context = LocalContext.current
    val daily by remember(deviceId) { MacHealthStore.get(context).observe(deviceId) }.collectAsState()

    LazyColumn(contentPadding = deviceScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { DeviceHero(s, now) }
        item { DeviceSourceNotes(s) }
        item { DeviceHistoryCard(deviceId, s.name) { nav.onHistory(deviceId) } }
        item { DeviceSection("Power") }
        item { MacPowerTiles(s) }
        item { DeviceSection("Health") }
        item { MacHealthTiles(s) }
        item { MacRatedLife(s) }
        item { MacHealthHistory(daily) }
        item { DeviceSection("Last 7 days") }
        item { WeekLows(week) }
        item { DeviceSection("Settings for this device") }
        item { DeviceSettingsGroup(deviceId, entity, s.kind, week.lastOrNull()?.source, showTypeAndSource = true, onHidden = onBack) }
    }
}

/** The maker's rated battery life for this Mac's model (web browsing), when the built-in table has it; nothing otherwise. */
@Composable
private fun MacRatedLife(s: BatteryState) {
    val hours = remember(s.model) { com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.resolve(com.rehansyed.batterysync.shared.SpecQuery.of(s)).hours }
    val value = hours.value ?: return
    Text(
        "Rated ${com.rehansyed.batterysync.shared.RatedLifeTable.hoursText(value)} h of web browsing" + (hours.sourceText?.let { " · $it" } ?: ""),
        style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Health %, cycles, full charge of design capacity and temperature, as the Mac read them. */
@Composable
private fun MacHealthTiles(s: BatteryState) {
    val units = com.rehansyed.batterysync.data.rememberDisplayUnits()
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Health", s.healthPct?.let { "%.0f".format(it) } ?: "–", "%", MacHealth.conditionText(s.batteryCondition) ?: "From macOS", Modifier.weight(1f))
        StatTile("Cycles", s.cycleCount?.toString() ?: "–", "", "Charge cycles", Modifier.weight(1f))
    }
    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Full charge", s.fullCapacityMah?.let { "%,d".format(java.util.Locale.ENGLISH, it) } ?: "–", "mAh",
            s.designCapacityMah?.let { "Design %,d mAh".format(java.util.Locale.ENGLISH, it) }, Modifier.weight(1f))
        StatTile("Temperature", s.temperatureC?.let { units.tempValue(it) } ?: "–", units.tempLabel, null, Modifier.weight(1f))
    }
}

/** Battery power (+ charging, − on battery), the adapter's rating and what the whole Mac draws. */
@Composable
private fun MacPowerTiles(s: BatteryState) {
    val battery = MacHealth.batteryWatts(s.voltageMv, s.currentMa)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Battery", battery?.let { MacHealth.watts(it).removeSuffix(" W") } ?: "–", "W",
            s.currentMa?.let { "%,d mA".format(java.util.Locale.ENGLISH, it) }, Modifier.weight(1f))
        StatTile("This Mac draws", s.systemPowerW?.let { "%.1f".format(java.util.Locale.ENGLISH, it) } ?: "–", "W",
            s.adapterWatts?.let { "Adapter $it W" } ?: "On battery", Modifier.weight(1f))
    }
}

/** Health over the days the Mac reported it: a line once there are two days, and the change in health and cycles. */
@Composable
private fun MacHealthHistory(points: List<MacHealthPoint>) {
    val line = remember(points) { points.mapNotNull { p -> p.healthPct?.let { HealthPoint(p.atMs, it.toDouble()) } } }
    if (line.size < 2) {
        Text("A line appears once your Mac has reported its health on two different days. It sends one figure a day, also while the phone is away.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    HealthHistoryChart(listOf(HealthLine(HealthMethod.SYSTEM_STATE_OF_HEALTH, line)), labelOf = { "Health from macOS" })
    MacHealth.trend(points)?.let {
        Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
    }
}

/** The Mac's cycles and health after its row's status line ("On battery · Health 94% · 212 cycles"); null for any other device. */
fun macRowFacts(s: BatteryState): String? = if (s.deviceId.startsWith(MacMerge.MAC_PREFIX)) MacHealth.rowFacts(s) else null
