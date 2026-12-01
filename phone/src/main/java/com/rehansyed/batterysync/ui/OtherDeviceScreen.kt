package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.rehansyed.batterysync.data.DeviceSettings
import com.rehansyed.batterysync.shared.DeviceSpecTable
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.SpecQuery
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.launch

/** Headphones, speakers, controllers and any other Bluetooth device (board "Other device"). */
@Composable
fun OtherDeviceScreen(vm: AppViewModel, deviceId: String, onBack: () -> Unit, nav: DeviceNav = DeviceNav()) {
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val entity by rememberDeviceEntity(deviceId)
    val s = devices.firstOrNull { it.deviceId == deviceId } ?: return
    val points by rememberLevelPoints(deviceId, s.timestampMs)
    val week by vm.readings(deviceId, remember { System.currentTimeMillis() - 7 * 24 * 3_600_000L }).collectAsState(emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    // The user's value wins; else the maker's spec by model (vendor and product ID, the model line, the name).
    val spec = remember(s.name, s.model, s.vendorId, s.productId, entity?.ratedHours, entity?.designCapacityMah) {
        DeviceSpecTable.DEFAULT.resolve(SpecQuery.of(s), entity?.ratedHours, entity?.designCapacityMah)
    }

    LazyColumn(contentPadding = deviceScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { DeviceHero(s, now) }
        item { DeviceSourceNotes(s) }
        item { LinkSuggestionCards(deviceId) }
        val fromHa = com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(deviceId)
        item {
            val age = if (DisplayRules.showsAge(s, now)) ", ${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago" else ", now"
            Text("Last level ${s.level}%$age", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { DeviceHistoryCard(deviceId, s.name) { nav.onHistory(deviceId) } }
        if (fromHa) {
            item { DeviceSection("When to charge") }
            item {
                PhonePredictions(deviceId, now) {
                    Text("Learning: needs a few days of falling levels before it can say when this reaches its alert level.",
                        style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { DeviceSection("Health") }
        item { AccessoryHealthCard(points, spec.hours.value, spec.mah.value, spec.hours.sourceText) { sheet = true } }
        item { CycleChart(remember(points) { com.rehansyed.batterysync.shared.AccessoryHealth().cycles(points) }, spec.hours.value, "Use time per full charge") }
        item { DeviceSection("Last 7 days") }
        item { WeekLows(week) }
        item { DeviceSection("Icon and linked devices") }
        item { DeviceIdentityCard(deviceId, s) }
        item { DeviceSection("Settings for this device") }
        item { DeviceSettingsGroup(deviceId, entity, s.kind, week.lastOrNull()?.source, showTypeAndSource = true, onHidden = onBack) }
    }
    if (sheet) RatedLifeSheet(
        deviceName = s.name, ratedHours = spec.hours.value, designMah = spec.mah.value,
        specHours = spec.match?.spec?.ratedHours,
        onSave = { hours, mah ->
            scope.launch {
                // Saving the spec's own figure keeps following the spec instead of storing it as the user's value.
                DeviceSettings.get(context).setRatedHours(deviceId, hours.takeIf { it != spec.match?.spec?.ratedHours })
                DeviceSettings.get(context).setDesignCapacityMah(deviceId, mah.takeIf { it != spec.match?.spec?.designCapacityMah })
            }
            sheet = false
        },
        onDismiss = { sheet = false },
    )
}

/** Picks the device screen by kind: earbuds, watch, the Mac itself, or the other-device screen for everything else. */
@Composable
fun DeviceRoute(vm: AppViewModel, deviceId: String, onBack: () -> Unit, nav: DeviceNav = DeviceNav()) {
    val devices by vm.devices.collectAsState()
    when (devices.firstOrNull { it.deviceId == deviceId }?.kind) {
        com.rehansyed.batterysync.shared.DeviceKind.EARBUDS -> EarbudsScreen(vm, deviceId, onBack, nav)
        com.rehansyed.batterysync.shared.DeviceKind.WATCH -> WatchScreen(vm, deviceId, onBack, nav)
        else -> if (deviceId.startsWith(com.rehansyed.batterysync.shared.MacMerge.MAC_PREFIX)) MacDeviceScreen(vm, deviceId, onBack, nav)
            else OtherDeviceScreen(vm, deviceId, onBack, nav)
    }
}
