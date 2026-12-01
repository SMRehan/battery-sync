package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.DeviceLinks
import kotlinx.coroutines.flow.first
import com.rehansyed.batterysync.data.loadDisplayUnits
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceChoice
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.shared.DevicePriority
import com.rehansyed.batterysync.shared.PhonePolicy
import com.rehansyed.batterysync.shared.SourceLegend
import com.rehansyed.batterysync.shared.WidgetSettings
import com.rehansyed.batterysync.shared.WidgetSlots
import com.rehansyed.batterysync.ui.theme.BatterySyncTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The widget's settings screen (`android:configure` in each provider XML), after the AWidgetConfig board: a top bar with
 * close and Done, a live preview of this widget with the devices reporting now, and the options stored per widget id:
 * Earbuds (Combined / Left, Case, Right), Phone (When there's room / Always / Never) and Devices (Automatic / Choose with a
 * checklist). The launcher opens it when a widget is placed (before Android 12) and from the widget's long-press menu
 * ("reconfigurable"); with `configuration_optional` placing works without it.
 *
 * The preview is the real [WidgetRenderer] output, inflated with `RemoteViews.apply` into a frame at the widget's size, so
 * it is what the launcher will draw (taps on it are swallowed). Dismissing the screen still returns RESULT_OK, so a widget
 * is never lost for not choosing; the widget is redrawn whenever the screen closes, which is also the first draw on
 * launchers that wait for it. Close leaves the settings as they were; Done saves them.
 */
class WidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var valid = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Only a widget of ours that exists: anything else (a stray intent) closes at once.
        val info = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId) else null
        valid = info?.provider?.packageName == packageName
        if (!valid) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        val kind = kindOf(info?.provider?.className)
        val config = WidgetConfig.of(this)
        val initial = config.settings(appWidgetId)
        setContent {
            BatterySyncTheme {
                WidgetConfigScreen(kind, initial, onClose = { finish() }, onDone = { settings ->
                    config.save(appWidgetId, settings)
                    finish()
                })
            }
        }
    }

    override fun finish() {
        if (valid) WidgetUpdater.updateFromSystem(this, null)
        super.finish()
    }

    private companion object {
        /** The size of the widget this screen is for, from its provider class (the tall list when it cannot tell). */
        fun kindOf(className: String?): WidgetKind = when (className?.substringAfterLast('.')) {
            "OneWidgetProvider" -> WidgetKind.ONE
            "SmallWidgetProvider" -> WidgetKind.SMALL
            "PairWidgetProvider" -> WidgetKind.PAIR
            "RowWidgetProvider" -> WidgetKind.ROW
            "GridWidgetProvider" -> WidgetKind.GRID
            "HeroWidgetProvider" -> WidgetKind.HERO
            "WideWidgetProvider" -> WidgetKind.WIDE
            else -> WidgetKind.TALL
        }
    }
}

/** A device in the Choose checklist: the id the choice stores, and its alias. */
private data class KnownDevice(val id: String, val name: String)

/** What the screen needs from the app: the states widgets draw from, the units, and the devices to choose from. */
private class ConfigData(val states: List<BatteryState>, val units: DisplayUnits, val devices: List<KnownDevice>, val signals: DevicePriority.Signals = DevicePriority.Signals.NONE, val links: Map<String, String> = emptyMap())

/** Preview size per widget (dp), as on the boards; the width is capped to the screen. */
private fun previewSize(kind: WidgetKind): Pair<Int, Int> = when (kind) {
    WidgetKind.ONE -> 88 to 88
    WidgetKind.SMALL -> 184 to 84
    WidgetKind.PAIR -> 184 to 88
    WidgetKind.ROW -> 384 to 84
    WidgetKind.GRID -> 184 to 184
    WidgetKind.HERO, WidgetKind.WIDE -> 384 to 184
    WidgetKind.TALL -> 184 to 264
}

@Composable
private fun WidgetConfigScreen(kind: WidgetKind, initial: WidgetSettings, onClose: () -> Unit, onDone: (WidgetSettings) -> Unit) {
    val ctx = LocalContext.current
    val data by produceState<ConfigData?>(null) {
        value = withContext(Dispatchers.IO) { loadConfigData(ctx) }
    }
    var earbuds by rememberSaveable { mutableStateOf(initial.earbuds) }
    var phone by rememberSaveable { mutableStateOf(initial.phone) }
    var choose by rememberSaveable { mutableStateOf(initial.devices is DeviceChoice.Chosen) }
    var chosen by rememberSaveable { mutableStateOf(LinkedHashSet((initial.devices as? DeviceChoice.Chosen)?.ids.orEmpty())) }
    var touched by rememberSaveable { mutableStateOf(initial.devices is DeviceChoice.Chosen) }
    // Choosing devices for the first time starts with every known device ticked, so nothing disappears until it is cleared.
    LaunchedEffect(data, choose) {
        val known = data?.devices ?: return@LaunchedEffect
        // A device chosen before it was linked is now part of its lead: show the lead ticked.
        data?.links?.takeIf { it.isNotEmpty() }?.let { l -> chosen = LinkedHashSet(chosen.map { DeviceLinks.leadOf(it, l) }) }
        if (choose && !touched) {
            touched = true
            chosen = LinkedHashSet(known.map { it.id })
        }
    }
    val settings = WidgetSettings(earbuds, phone, if (choose) DeviceChoice.Chosen(chosen.toSet()) else DeviceChoice.Automatic)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_bs_close), contentDescription = stringResource(R.string.widget_config_close))
            }
            Text(
                stringResource(R.string.widget_config_bar), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            Button(onClick = { onDone(settings) }) { Text(stringResource(R.string.widget_config_done)) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Preview(kind, data, settings)
            Text(
                stringResource(R.string.widget_config_preview_caption), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Option(
                        R.string.widget_config_earbuds, R.string.widget_config_earbuds_sub,
                        labels = listOf(R.string.widget_config_combined, R.string.widget_config_split),
                        selected = EarbudsMode.entries.indexOf(earbuds),
                    ) { earbuds = EarbudsMode.entries[it] }
                    Option(
                        R.string.widget_config_phone, R.string.widget_config_phone_sub,
                        labels = listOf(R.string.widget_config_phone_room, R.string.widget_config_phone_always, R.string.widget_config_phone_never),
                        selected = PhonePolicy.entries.indexOf(phone),
                    ) { phone = PhonePolicy.entries[it] }
                    Option(
                        R.string.widget_config_devices, R.string.widget_config_devices_sub,
                        labels = listOf(R.string.widget_config_devices_auto, R.string.widget_config_devices_choose),
                        selected = if (choose) 1 else 0,
                    ) { choose = it == 1 }
                    if (choose) {
                        Checklist(data?.devices.orEmpty(), chosen) { id, on ->
                            touched = true
                            chosen = LinkedHashSet(if (on) chosen + id else chosen - id)
                        }
                    }
                }
            }
            SourceLegendCard()
            Text(
                stringResource(R.string.widget_config_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The live preview: the widget's real RemoteViews at its own size, in a rounded frame standing in for the home screen. */
@Composable
private fun Preview(kind: WidgetKind, data: ConfigData?, settings: WidgetSettings) {
    val (w, h) = previewSize(kind)
    val width = minOf(w, LocalConfiguration.current.screenWidthDp - 32 - 24)
    Box(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(28.dp)).padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (data == null) Spacer(Modifier.size(width.dp, h.dp)) else Box {
            AndroidView(
                modifier = Modifier.size(width.dp, h.dp),
                factory = { FrameLayout(it) },
                update = { frame ->
                    frame.removeAllViews()
                    val ctx = frame.context
                    val rv = WidgetRenderer.render(
                        ctx, kind, data.states, WidgetUpdater.lowLevel(ctx), settings, width, System.currentTimeMillis(),
                        forceRowPills = WidgetSlots.rowSlotsFor(width), units = data.units, signals = data.signals,
                    )
                    frame.addView(rv.apply(ctx, frame))
                },
            )
            // The preview is not a button: swallow taps so the widget's own tap (open Devices) does not fire.
            Box(Modifier.size(width.dp, h.dp).pointerInput(Unit) { detectTapGestures { } })
        }
    }
}

/**
 * "Where readings come from": the small legend of the data-path glyphs a cell carries (sync, Bluetooth, laptop, desktop, home, phone),
 * glyph and label per row ([SourceLegend], the boards' `srcleg`). Decorative glyphs: each row reads as its label.
 */
@Composable
private fun SourceLegendCard() {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(SourceLegend.TITLE, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            SourceLegend.rows.forEach { row ->
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(
                        painterResource(WidgetRenderer.sourceRes(row.glyph)), contentDescription = null,
                        modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(row.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** One option: title, one line of help and a segmented choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Option(title: Int, sub: Int, labels: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(sub), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, label ->
                SegmentedButton(
                    selected = i == selected, onClick = { onSelect(i) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = labels.size),
                    label = { Text(stringResource(label), maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}

/** The Choose checklist: every known device except the phone, ticked when this widget may draw it. */
@Composable
private fun Checklist(devices: List<KnownDevice>, chosen: Set<String>, onToggle: (String, Boolean) -> Unit) {
    Column {
        Text(stringResource(R.string.widget_config_choose_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        if (devices.isEmpty()) {
            Text(stringResource(R.string.widget_config_choose_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        devices.forEach { d ->
            val on = d.id in chosen
            Row(
                Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle(d.id, it) }).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = on, onCheckedChange = null)
                Text(d.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The states widgets draw from now, the units, and the devices the checklist offers (those allowed on widgets, without the phone). */
private suspend fun loadConfigData(ctx: Context): ConfigData {
    val states = WidgetUpdater.loadStates(ctx, System.currentTimeMillis())
    val repo = Repository.get(ctx)
    val devices = runCatching {
        // Linked rows are one device in the checklist, under the lead's id.
        repo.widgetStates()
            .filter { it.deviceId != BatteryReader.PHONE_ID }
            .map { KnownDevice(it.deviceId, it.name) }
            .sortedBy { it.name.lowercase() }
    }.getOrDefault(emptyList())
    val links = runCatching { repo.links.first() }.getOrDefault(emptyMap())
    val signals = runCatching { PrioritySignals.load(ctx, states, System.currentTimeMillis()) }.getOrDefault(DevicePriority.Signals.NONE)
    return ConfigData(states, runCatching { loadDisplayUnits(ctx) }.getOrDefault(DisplayUnits()), devices, signals, links)
}
