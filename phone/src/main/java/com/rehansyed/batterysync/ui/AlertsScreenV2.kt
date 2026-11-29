package com.rehansyed.batterysync.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.AlertEntity
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.shared.AlertGroup
import com.rehansyed.batterysync.shared.AlertGrouping
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.LiveMode
import com.rehansyed.batterysync.shared.LiveNotification
import com.rehansyed.batterysync.shared.QuietHours
import com.rehansyed.batterysync.ui.theme.BatteryType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class QuietTime { FROM, TO }

private const val MAX_ROWS = 5
private const val WEEK_MS = 7 * 24 * 3_600_000L

private enum class Sheet(val title: String, val unit: String, val min: Int, val max: Int, val step: Int) {
    ALARM("Alarm at", "%", 50, 100, 5),
    AGAIN("Charge again at", "%", 10, 50, 5),
    HEAT("Heat warning", " °C", 35, 45, 1),
}

/** Alerts: the alert settings first, the recent alerts as a compact table last. */
@Composable
fun AlertsScreenV2(vm: AppViewModel, onShowAll: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val alerts by rememberAlerts()
    val now by vm.now.collectAsState()
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var timeSheet by rememberSaveable { mutableStateOf<QuietTime?>(null) }
    var dismissedTip by rememberSaveable { mutableStateOf(0L) }
    val tip = alerts.firstOrNull { it.type == "tip" && now - it.timeMs <= WEEK_MS && it.id != dismissedTip }
    val groups = remember(alerts) { AlertGrouping.collapse(alerts.map { it.toLine() }) }
    val weekCount = remember(alerts, now) { alerts.count { now - it.timeMs <= WEEK_MS } }

    LazyColumn(contentPadding = screenInsets, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { GroupLabel("Charging") }
        item {
            SettingsGroup {
                ToggleRule("Charge alarm", QuietHours.subtitle(settings.quietHoursEnabled, settings.quietStartMin, settings.quietEndMin),
                    settings.chargeAlarmEnabled) { on -> vm.updateSettings { it.copy(chargeAlarmEnabled = on) } }
                RuleDivider()
                ToggleRule("Quiet hours", "Charge alarm and heat warnings wait until morning", settings.quietHoursEnabled) { on ->
                    vm.updateSettings { it.copy(quietHoursEnabled = on) }
                }
                if (settings.quietHoursEnabled) {
                    RuleDivider()
                    ValueRule("From", null, QuietHours.clock(settings.quietStartMin)) { timeSheet = QuietTime.FROM }
                    RuleDivider()
                    ValueRule("To", null, QuietHours.clock(settings.quietEndMin)) { timeSheet = QuietTime.TO }
                }
                RuleDivider()
                ValueRule("Alarm at", "Charge alarm level", "${settings.chargeAlarmLevel}%") { sheet = Sheet.ALARM }
                RuleDivider()
                ValueRule("Charge again at", "Reminder to plug in", "${settings.chargeAgainLevel}%") { sheet = Sheet.AGAIN }
            }
        }
        item { GroupLabel("Warnings") }
        item {
            SettingsGroup {
                ValueRule("Heat warning", "Warn when the phone gets this hot", "${settings.heatAlertC} °C") { sheet = Sheet.HEAT }
                RuleDivider()
                ToggleRule("High drain", "Faster than your usual for this hour", settings.highDrainAlert) { on -> vm.updateSettings { it.copy(highDrainAlert = on) } }
                RuleDivider()
                ToggleRule("Accessory low", "Earbuds, controllers and others at ${DisplayRules.DEFAULT_LOW_LEVEL}% unless set per device", settings.accessoryLowAlert) { on ->
                    vm.updateSettings { it.copy(accessoryLowAlert = on) }
                }
                RuleDivider()
                ToggleRule("Data source goes quiet", "When Automate stops reporting", settings.sourceQuietAlert) { on -> vm.updateSettings { it.copy(sourceQuietAlert = on) } }
            }
        }
        item { GroupLabel("Notification and watch") }
        item {
            SettingsGroup {
                if (android.os.Build.VERSION.SDK_INT >= LiveNotification.MIN_SDK) {
                    LiveModeRule(settings.liveMode) { mode -> vm.updateSettings { it.copy(liveMode = mode) } }
                    RuleDivider()
                }
                ToggleRule("Combined phone + watch", "On watch faces that support it", settings.combinedComplication) { on ->
                    vm.updateSettings { it.copy(combinedComplication = on) }
                }
            }
        }
        if (tip != null) item { TipCard(tip, onNotNow = { dismissedTip = tip.id }) }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                Text("Recent", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (weekCount > 0) Text("$weekCount this week", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { RecentTable(groups, now, AlertGrouping.total(groups), onShowAll) }
    }

    timeSheet?.let { which ->
        val from = which == QuietTime.FROM
        val initial = if (from) settings.quietStartMin else settings.quietEndMin
        QuietTimeDialog(if (from) "Quiet hours start" else "Quiet hours end", initial, onDismiss = { timeSheet = null }) { minute ->
            vm.updateSettings {
                if (from) it.copy(quietStartHour = minute / 60, quietStartMinute = minute % 60)
                else it.copy(quietEndHour = minute / 60, quietEndMinute = minute % 60)
            }
            timeSheet = null
        }
    }

    sheet?.let { s ->
        val current = when (s) { Sheet.ALARM -> settings.chargeAlarmLevel; Sheet.AGAIN -> settings.chargeAgainLevel; Sheet.HEAT -> settings.heatAlertC }
        SliderSheet(s.title, s.unit, current, s.min, s.max, s.step, onDismiss = { sheet = null }) { v ->
            vm.updateSettings {
                when (s) {
                    Sheet.ALARM -> it.copy(chargeAlarmLevel = v)
                    Sheet.AGAIN -> it.copy(chargeAgainLevel = v)
                    Sheet.HEAT -> it.copy(heatAlertC = v)
                }
            }
        }
    }
}

/** 24 h time picker in a dialog; [onPick] gets minutes of the day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuietTimeDialog(title: String, initialMinute: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(initialMinute / 60, initialMinute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = { TextButton({ onPick(QuietHours.minutes(state.hour, state.minute)) }) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Slider in a bottom sheet; saves when the finger lifts and closes with Done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SliderSheet(title: String, unit: String, value: Int, min: Int, max: Int, step: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var v by remember { mutableFloatStateOf(value.toFloat()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text("${v.toInt()}$unit", style = BatteryType.numeralMedium, color = MaterialTheme.colorScheme.onSurface)
            Slider(
                v, { v = it }, valueRange = min.toFloat()..max.toFloat(), steps = (max - min) / step - 1,
                onValueChangeFinished = { onSave(v.toInt()) },
                modifier = Modifier.semantics { contentDescription = "$title, ${v.toInt()}${unit.trim()}" },
            )
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { onSave(v.toInt()); onDismiss() }) { Text("Done") }
            }
        }
    }
}

/** Live notification as a 3-way segmented control; warns when Android blocks promoted notifications. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveModeRule(mode: LiveMode, onChange: (LiveMode) -> Unit) {
    val context = LocalContext.current
    val allowed = rememberCanPostPromoted()
    val options = listOf(LiveMode.OFF to "Off", LiveMode.CHARGING to "Charging", LiveMode.ALWAYS to "Always")
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Live notification", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(
            when (mode) {
                LiveMode.OFF -> "The notification keeps its device table and never shows a chip."
                LiveMode.CHARGING -> "Time to the alarm in the status bar"
                LiveMode.ALWAYS -> "The status bar always shows the battery level. The device table is not shown."
            },
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (m, label) ->
                SegmentedButton(
                    selected = mode == m, onClick = { onChange(m) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (!allowed && mode != LiveMode.OFF) {
            Text("Live notifications are turned off for battery-sync in Android's settings, so the chip is not shown.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.error)
            TextButton({
                runCatching {
                    context.startActivity(
                        Intent(ACTION_MANAGE_APP_PROMOTED_NOTIFICATIONS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }) { Text("Open live notification settings") }
        }
    }
}

@Composable
private fun TipCard(tip: AlertEntity, onNotNow: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 18.dp, end = 10.dp, top = 16.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(end = 8.dp)) {
            Icon(painterResource(R.drawable.ic_bs_tip), "Tip", tint = MaterialTheme.colorScheme.primary)
            Text(tip.title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(tip.text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onNotNow) { Text("Not now") }
            val target = remember(tip.title) { TipActions.targetFor(context, tip.title) }
            TextButton({ TipActions.open(context, target) }) { Text(target.label) }
        }
    }
}

private val clockTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** "18:57" today, "Thu" within the week, "12 Nov" before that. */
internal fun shortWhen(ms: Long, nowMs: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val d = t.toLocalDate()
    return when {
        d == today -> t.format(clockTime)
        d.isAfter(today.minusDays(7)) -> t.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))
        else -> t.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }
}

private fun isErrorTone(type: String) = type == "low" || type == "heat"

@Composable
private fun RecentTable(groups: List<AlertGroup>, nowMs: Long, total: Int, onShowAll: () -> Unit) {
    SettingsGroup {
        if (groups.isEmpty()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_bs_bell), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("No alerts yet. They show up here and as notifications.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            return@SettingsGroup
        }
        groups.take(MAX_ROWS).forEachIndexed { i, g ->
            if (i > 0) RuleDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${g.title}, ${shortWhen(g.timeMs, nowMs)}" + if (g.count > 1) ", ${g.count} times" else ""
                    },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(painterResource(iconForAlert(g.type)), null, Modifier.size(20.dp),
                    tint = if (isErrorTone(g.type)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(g.title, style = BatteryType.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (g.count > 1) CountBadge(g.count)
                Text(shortWhen(g.timeMs, nowMs), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (groups.size > MAX_ROWS) {
            RuleDivider()
            TextButton(onShowAll, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Show all $total") }
        }
    }
}

@Composable
internal fun CountBadge(n: Int) {
    Text("×$n", style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 7.dp, vertical = 1.dp))
}
