package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.AutomateStatus
import com.rehansyed.batterysync.shared.ChargingRotation
import com.rehansyed.batterysync.shared.UpdateStatusText
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.update.AppUpdates
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val screenInsets = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

/** Group heading above a [SettingsGroup] (Charging, Warnings, ...). */
@Composable
internal fun GroupLabel(text: String) {
    Text(text, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
}

/** Rounded card holding rows; the caller adds [RuleDivider] between rows. */
@Composable
internal fun SettingsGroup(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) { content() }
}

@Composable
internal fun RuleDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun RuleText(title: String, sub: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        if (sub != null) Text(sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val ruleModifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)

/** Row with a switch; the whole row toggles. */
@Composable
internal fun ToggleRule(title: String, sub: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).then(ruleModifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RuleText(title, sub, Modifier.weight(1f))
        Switch(checked, null, enabled = enabled)
    }
}

/** Row with a current value and a chevron; opens a sheet or screen. */
@Composable
internal fun ValueRule(title: String, sub: String?, value: String?, onClick: () -> Unit) {
    Row(
        Modifier.clickable(role = Role.Button, onClick = onClick).then(ruleModifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RuleText(title, sub, Modifier.weight(1f))
        if (value != null) Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Icon(painterResource(R.drawable.ic_bs_chevron), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Sideload only: "Check now" runs a forced GitHub check and shows the outcome in the row. */
@Composable
private fun CheckNowRule(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf<String?>(null) }
    Row(ruleModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RuleText("Check for updates now", line ?: "Looks at the latest GitHub release.", Modifier.weight(1f))
        FilledTonalButton(enabled = !checking, onClick = {
            scope.launch {
                checking = true
                line = "Checking…"
                AppUpdates.refreshWatch(context)
                val watch = AppUpdates.watch.value
                val check = AppUpdates.checkIfDue(context, force = true)
                // The actions under this row also cover a watch that is away, so "available" counts it too.
                val actions = check?.release?.let {
                    buildUpdateModel(it, watch, vm.devices.value.firstOrNull { d -> d.deviceId == "watch" }, AppUpdates.signingMismatch.value)
                }
                line = if (check == null) null else UpdateStatusText.line(
                    UpdateStatusText.result(check, AppUpdates.installedCode, watch != null, watch?.code, extraBehind = actions?.visible == true),
                ) { ms -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")) }
                checking = false
            }
        }) { Text(if (checking) "Checking…" else "Check now") }
    }
}

/** Settings: updates, data source, welcome. Opened from the Devices and Alerts top bars. */
@Composable
fun SettingsScreen(vm: AppViewModel, onDataSource: () -> Unit, onDataSettings: () -> Unit = {}, onStatusCheck: () -> Unit = {}, onAddMac: () -> Unit = {}) {
    val settings by vm.settings.collectAsState()
    val devices by vm.devices.collectAsState()
    val context = LocalContext.current
    val store = remember { OnboardingStore(context) }
    val scope = rememberCoroutineScope()
    // Live Automate status, refreshed every 30 s while the screen is shown.
    var automateLine by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val privileged = PrivilegedStore(context)
        while (true) {
            val now = System.currentTimeMillis()
            val status = privileged.status(now, !vm.hasPrivilegedGrant())
            automateLine = AutomateStatus.settingsLine(status, now) { ms ->
                Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            }
            delay(30_000)
        }
    }
    LazyColumn(contentPadding = screenInsets, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (AppUpdates.SUPPORTED) {
            item { GroupLabel("Updates") }
            item {
                SettingsGroup {
                    ToggleRule("Check GitHub for new versions", "When the app opens, at most every 6 hours. GitHub sees your IP address.", settings.updateCheck) { on ->
                        vm.updateSettings { it.copy(updateCheck = on) }
                    }
                    RuleDivider()
                    CheckNowRule(vm)
                    // The same actions as the Devices card, right where the check said "available".
                    val update = rememberUpdateView(vm)
                    if (update != null) {
                        RuleDivider()
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("battery-sync ${update.release.versionName} is out", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            UpdateActions(update, MaterialTheme.colorScheme.onSurface, onDataSettings)
                        }
                    }
                }
            }
        }
        item { MacSettingsGroup(onAddMac) }
        // Shown once a watch has reported: the phone holds the watch's charging screen turn.
        val watch = devices.firstOrNull { it.deviceId == "watch" }
        if (watch != null) {
            item { GroupLabel("Watch") }
            item {
                SettingsGroup {
                    WatchChargingScreenRule(ChargingRotation.Mode.parse(settings.watchChargingRotation), watch) { m ->
                        vm.updateSettings { it.copy(watchChargingRotation = m.name) }
                    }
                }
            }
        }
        item { GroupLabel("Data") }
        item {
            SettingsGroup {
                StatusCheckRule(onStatusCheck)
                RuleDivider()
                ValueRule("Data source", automateLine.ifEmpty { null }, null, onDataSource)
                RuleDivider()
                ValueRule("Data, units and charts", "Units, chart options, summaries, export and history", null, onDataSettings)
                RuleDivider()
                ValueRule("Show welcome again", "Opens the first-run screens the next time you come back", null) { scope.launch { store.showAgain() } }
            }
        }
    }
}
