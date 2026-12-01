package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.DeviceSettings
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.AccessoryHealth
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingFill
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DischargeCycle
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.LevelPoint
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.roundToInt
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Layout and pieces shared by the Earbuds, Watch and Other device screens. */
internal val deviceScreenPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

/** How far back accessory health looks (the readings table keeps 120 days). */
private const val HEALTH_DAYS = 120L
private const val DAY_MS = 24 * 3_600_000L

/** Default low-level alert shown for a device that has none of its own. */
internal const val DEFAULT_ALERT_LEVEL = 20

@Composable
internal fun DeviceSection(text: String) {
    Text(text, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
internal fun InfoCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** The device's level as a fill card, with name and status line. */
@Composable
internal fun DeviceHero(s: BatteryState, now: Long) {
    val roles = LocalBatteryColors.current.roles(DisplayRules.family(s, now))
    FillBox(s.level, roles, RoundedCornerShape(28.dp), Modifier.fillMaxWidth(), stripes = ChargingFill.shows(s, now)) {
        Column(Modifier.padding(20.dp)) {
            StateIcon(s, now, roles.content, roles.track, 28)
            Text(s.name, style = BatteryType.titleLarge, color = roles.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
            com.rehansyed.batterysync.shared.DeviceNaming.modelLine(s.name, s.model)?.let {
                Text(it, style = BatteryType.bodyMedium, color = roles.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${s.level}%", style = BatteryType.numeralLarge, color = roles.content)
            Text(withRate(s, now, statusLine(s, now)), style = BatteryType.bodyLarge, color = roles.content)
        }
    }
}

/** Level history for health, loaded once per new reading. */
@Composable
internal fun rememberLevelPoints(deviceId: String, key: Any?): State<List<LevelPoint>> {
    val context = LocalContext.current
    return produceState(emptyList(), deviceId, key) {
        value = Repository.get(context).levelPoints(deviceId, System.currentTimeMillis() - HEALTH_DAYS * DAY_MS)
    }
}

@Composable
internal fun rememberDeviceEntity(deviceId: String): State<DeviceEntity?> {
    val context = LocalContext.current
    val flow = remember(deviceId) { DeviceSettings.get(context).observe(deviceId) }
    return androidx.compose.runtime.produceState<DeviceEntity?>(null, flow) { flow.collect { value = it } }
}

/** "26 h 20 min", "45 min"; from 72 h on in days ("70 d": a mouse rated for 1,680 h, a keyboard for 17,520 h). */
internal fun hoursMinutes(hours: Double): String {
    if (hours >= 72) return "${(hours / 24).roundToInt()} d"
    val total = (hours * 60).toLong()
    val h = total / 60
    val m = total % 60
    return if (h == 0L) "$m min" else "$h h $m min"
}

/** Health of an accessory against its rated battery life, with the method and progress to the first number. */
@Composable
internal fun AccessoryHealthCard(points: List<LevelPoint>, ratedHours: Double?, designMah: Double?, source: String? = null, onEdit: () -> Unit) {
    val cycles = remember(points) { AccessoryHealth().cycles(points) }
    val estimate = remember(points, ratedHours) { ratedHours?.let { AccessoryHealth().estimate(points, it) } }
    InfoCard {
        when {
            ratedHours == null -> {
                Text("Tell battery-sync how long a full charge should last. It times real charges and shows health as a percentage of that.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onEdit) { Text("Add rated battery life") }
            }
            estimate == null -> {
                val done = cycles.size.coerceAtMost(3)
                Text("First number after 3 full charges", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                LinearProgressIndicator(progress = { done / 3f }, modifier = Modifier.fillMaxWidth()
                    .semantics { contentDescription = "$done of 3 full charges" },
                    drawStopIndicator = {})
                Text("$done of 3 full charges", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("A full charge is 90% or more down to 20% or less, with no charging in between.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RatedLifeLine(ratedHours, designMah, source, onEdit)
            }
            else -> {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("%.0f".format(estimate.healthPct), style = BatteryType.numeralLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text("%", style = BatteryType.numeralMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                }
                Text("Use time per full charge ÷ rated life", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("${hoursMinutes(estimate.hoursPerFullCharge)} per charge of a rated ${hoursMinutes(ratedHours)} · ${estimate.cycles} full charges",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RatedLifeLine(ratedHours, designMah, source, onEdit)
            }
        }
    }
}

@Composable
private fun RatedLifeLine(ratedHours: Double, designMah: Double?, source: String?, onEdit: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Rated ${hoursMinutes(ratedHours)}" + (designMah?.let { " · %.0f mAh".format(it) } ?: ""),
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Where the figure came from: "Your value" or "From the maker's spec (Model)".
            source?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        OutlinedButton(onClick = onEdit) { Text("Edit") }
    }
}

/** Bars of use time per full charge, one per recent full discharge, against the rated life line. */
@Composable
internal fun CycleChart(cycles: List<DischargeCycle>, ratedHours: Double?, title: String) {
    val recent = remember(cycles) { cycles.sortedBy { it.endedAtMs }.takeLast(12) }
    val bar = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val max = maxOf(recent.maxOfOrNull { it.hoursPerFullCharge } ?: 0.0, ratedHours ?: 0.0, 1.0) * 1.1
    val summary = if (recent.isEmpty()) "$title: no full charges yet"
    else "$title: ${recent.size} full charges, latest ${hoursMinutes(recent.last().hoursPerFullCharge)}"
    InfoCard {
        Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        if (recent.isEmpty()) {
            Text("Appears after the first full charge: 90% or more down to 20% or less.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = summary }) {
                val slot = size.width / 12
                recent.forEachIndexed { i, c ->
                    val h = (c.hoursPerFullCharge / max * size.height).toFloat()
                    drawRoundRect(track, Offset(i * slot + slot * 0.15f, 0f), Size(slot * 0.7f, size.height), CornerRadius(4.dp.toPx()))
                    drawRoundRect(bar, Offset(i * slot + slot * 0.15f, size.height - h), Size(slot * 0.7f, h), CornerRadius(4.dp.toPx()))
                }
                if (ratedHours != null) {
                    val y = size.height - (ratedHours / max * size.height).toFloat()
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                }
            }
            Text(if (ratedHours != null) "Line: rated ${hoursMinutes(ratedHours)}" else "Hours per full charge, newest on the right",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Lowest level on each of the last 7 days. */
@Composable
internal fun WeekLows(readings: List<ReadingEntity>) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
    val lows = remember(readings) {
        val byDay = readings.groupBy { Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate() }
        days.map { d -> byDay[d]?.minOf { it.level } }
    }
    val bar = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val summary = "Lowest level each day: " + days.zip(lows).joinToString(", ") {
        "${it.first.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${it.second?.let { l -> "$l%" } ?: "no data"}"
    }
    InfoCard {
        Text("Last 7 days", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = summary }) {
            val slot = size.width / 7
            lows.forEachIndexed { i, low ->
                val x = i * slot + slot * 0.2f
                drawRoundRect(track, Offset(x, 0f), Size(slot * 0.6f, size.height), CornerRadius(6.dp.toPx()))
                if (low != null) {
                    val h = size.height * low / 100f
                    drawRoundRect(bar, Offset(x, size.height - h), Size(slot * 0.6f, h), CornerRadius(6.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            days.forEach { d ->
                Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = BatteryType.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Text("Lowest level each day", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun kindLabel(kind: DeviceKind): String = when (kind) {
    DeviceKind.PHONE -> "Phone"
    DeviceKind.WATCH -> "Watch"
    DeviceKind.EARBUDS -> "Earbuds"
    DeviceKind.HEADPHONES -> "Headphones"
    DeviceKind.SPEAKER -> "Speaker"
    DeviceKind.CAR -> "Car"
    DeviceKind.CONTROLLER -> "Game controller"
    DeviceKind.STYLUS -> "Stylus"
    DeviceKind.OTHER -> "Bluetooth device"
    DeviceKind.LAPTOP -> "Laptop"
    DeviceKind.KEYBOARD -> "Keyboard"
    DeviceKind.MOUSE -> "Mouse"
}

internal fun sourceLabel(source: String?): String = when (source) {
    Source.BLUETOOTH.name -> "Bluetooth battery level"
    Source.HOME_ASSISTANT.name -> "Home Assistant"
    Source.AUTOMATE.name -> "Automate (privileged)"
    Source.SHIZUKU.name -> "Shizuku (privileged)"
    Source.WATCH.name -> "The watch app"
    Source.MAC.name -> "From your Mac"
    Source.OWN.name -> "This phone"
    else -> "Not known yet"
}

@Composable
private fun SwitchRow(title: String, supporting: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            supporting?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}) {
        Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(value, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * "Settings for this device": low-level alert, widgets, type, level source and hide.
 * [showTypeAndSource] is off for the watch, which has neither a Bluetooth class nor a choice of source.
 */
@Composable
internal fun DeviceSettingsGroup(
    deviceId: String,
    entity: DeviceEntity?,
    kind: DeviceKind,
    source: String?,
    showTypeAndSource: Boolean,
    onHidden: () -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { DeviceSettings.get(context) }
    val scope = rememberCoroutineScope()
    val alertOn = entity?.alertEnabled ?: true
    val saved = entity?.alertLevel ?: DEFAULT_ALERT_LEVEL
    var level by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    InfoCard {
        SwitchRow("Alert at ${level.toInt()}%", "A short heads-up when this device reaches the level", alertOn) {
            scope.launch { settings.setAlertEnabled(deviceId, it) }
        }
        if (alertOn) {
            Slider(
                value = level, onValueChange = { level = it }, valueRange = 5f..50f, steps = 8,
                onValueChangeFinished = { scope.launch { settings.setAlertLevel(deviceId, level.toInt()) } },
                modifier = Modifier.semantics { contentDescription = "Alert level, ${level.toInt()} percent" },
            )
        }
        SwitchRow("Show on widgets", null, entity?.showOnWidgets ?: true) {
            scope.launch { settings.setShowOnWidgets(deviceId, it) }
        }
        if (showTypeAndSource) {
            val haEntity = com.rehansyed.batterysync.shared.HomeAssistant.entityOf(deviceId)
            if (haEntity != null) InfoRow("Home Assistant entity", haEntity)
            else InfoRow("Device type", if (source == Source.MAC.name) kindLabel(kind) else "${kindLabel(kind)} · from its Bluetooth class and name")
            InfoRow("Battery level source", sourceLabel(source))
        }
        OutlinedButton(onClick = { scope.launch { settings.setHidden(deviceId, true); onHidden() } }) { Text("Hide this device") }
    }
}
