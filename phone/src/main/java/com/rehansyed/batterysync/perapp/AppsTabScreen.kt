package com.rehansyed.batterysync.perapp

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.AppsListState
import com.rehansyed.batterysync.shared.AppsTabLogic
import com.rehansyed.batterysync.shared.IconSource
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.WatchAppsLogic
import com.rehansyed.batterysync.shared.WatchAppsStatus
import com.rehansyed.batterysync.ui.AppViewModel
import com.rehansyed.batterysync.ui.OnboardingStore
import com.rehansyed.batterysync.ui.UsageDisclosure
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val dayHhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)

/** One row of either list, whichever device it came from. */
private data class UsageRow(val pkg: String, val label: String, val pct: Double, val foregroundMs: Long)

/** Everything the list below the chips needs, for the phone or the watch. */
private data class Listing(
    val state: AppsListState,
    val measured: Boolean,
    val rows: List<UsageRow>,
    val totalPct: Double,
    val otherPct: Double,
    val splitKnown: Boolean = true,
    val sinceLine: String,
    val footnote: String,
)

/**
 * The Apps tab: phone or watch, 24 hours or 7 days, with the states from the design (no usage access,
 * first hour, watch not set up, watch not connected). Phone numbers come from [AppsViewModel], the watch's
 * from [WatchAppsStore].
 */
@Composable
fun AppsTabScreen(vm: AppViewModel, apps: AppsViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { OnboardingStore(context) }
    val watchStore = remember { WatchAppsStore.get(context) }
    val state by apps.state.collectAsState()
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val watchApps by watchStore.latest.collectAsState()
    var disclosure by remember { mutableStateOf(false) }
    var side by rememberSaveable { mutableStateOf(0) }
    var showAll by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { apps.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { apps.refresh() }
    BackHandler(enabled = disclosure) { disclosure = false }

    // The disclosure always comes before Android's usage-access page; the page is never opened directly.
    if (disclosure) {
        UsageDisclosure(
            onAgree = {
                scope.launch { store.setUsageConsent(true) }
                UsageAccess.openSettings(context)
                disclosure = false
            },
            onNotNow = { scope.launch { store.setUsageConsent(false) }; disclosure = false },
        )
        return
    }

    val watch = devices.firstOrNull { it.kind == DeviceKind.WATCH && it.deviceId == "watch" }
    val onWatch = watch != null && side == 1
    LaunchedEffect(onWatch) { if (onWatch) watchStore.requestFromWatch() }

    val periodHours = if (state.range == AppsRange.DAY) WatchAppsLogic.PERIOD_DAY_H else WatchAppsLogic.PERIOD_WEEK_H
    val listing = if (watch != null && onWatch) watchListing(watch, watchApps, periodHours, state.range) else phoneListing(state, now)
    val iconsHidden = AppsTabLogic.hideIcons(LocalDensity.current.fontScale)
    val watchAway = watch != null && onWatch && (!watch.connected || DisplayRules.isStale(watch, now))
    val lastData = watchApps.maxOfOrNull { it.generatedAtMs }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (watch != null) item("side") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                listOf("Phone" to R.drawable.ic_bs_phone, "Watch" to R.drawable.ic_bs_watch).forEachIndexed { i, (label, icon) ->
                    SegmentedButton(
                        selected = side == i, onClick = { side = i; showAll = false },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        modifier = Modifier.height(48.dp),
                        icon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
                    ) { Text(label) }
                }
            }
        }

        if (watchAway && listing.state != AppsListState.WATCH_NOT_SET_UP) item("away") {
            InfoBanner(
                R.drawable.ic_bs_watchoff,
                "Watch not connected" + (lastData?.let { " · Last data ${fmtClock(it)}" } ?: "") + ". Numbers update when it reconnects.",
            )
        }

        when (listing.state) {
            AppsListState.NO_ACCESS -> item("noaccess") {
                MessageCard("Show which apps use your battery?",
                    "battery-sync needs usage access: which apps were open and when. Nothing inside apps is read.") {
                    Button(onClick = { disclosure = true }) { Text("Continue") }
                }
            }
            AppsListState.WATCH_NOT_SET_UP -> item("setup") { WatchSetupCard(watchStore) }
            AppsListState.NOT_ENOUGH_DATA -> {
                item("meta") { MetaRow(listing.measured, state.range, apps::setRange) }
                item("empty") {
                    MessageCard("Not enough data yet", "The first numbers appear after an hour on battery.")
                }
            }
            AppsListState.WATCH_EMPTY -> {
                item("meta") { MetaRow(listing.measured, state.range, apps::setRange) }
                item("empty") {
                    MessageCard("Not enough data yet", "The watch has not listed any app use yet. Check again after it has been worn for a while.")
                }
            }
            AppsListState.DATA -> {
                item("meta") { MetaRow(listing.measured, state.range, apps::setRange) }
                item("summary") { Summary(listing, onWatch) }
                val visible = AppsTabLogic.visible(listing.rows, showAll)
                val top = listing.rows.maxOfOrNull { it.pct } ?: 0.0
                itemsIndexed(visible, key = { _, r -> "${if (onWatch) "w" else "p"}:${r.pkg}" }) { i, r ->
                    UsageRowView(
                        r, listing.totalPct, top, onWatch, iconsHidden,
                        rowShape(i, visible.size + if (AppsTabLogic.canShowMore(listing.rows.size, showAll)) 1 else 0),
                    )
                }
                if (AppsTabLogic.canShowMore(listing.rows.size, showAll)) item("more") {
                    Box(
                        Modifier.fillMaxWidth().clip(rowShape(visible.size, visible.size + 1)).background(MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        TextButton(onClick = { showAll = true }, modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 8.dp)) {
                            Text(AppsTabLogic.showAllLabel(listing.rows.size))
                        }
                    }
                }
                item("how") {
                    Text(listing.footnote, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp))
                }
            }
        }
    }
}

private fun phoneListing(s: AppsState, now: Long): Listing {
    val rows = s.rows.map { UsageRow(it.pkg, it.label, it.pct, it.foregroundMs) }
    val since = s.sinceMs?.let { fmtSince(it) }
    return Listing(
        state = AppsTabLogic.phoneState(s.accessGranted, s.measured, rows.size, s.sinceMs, now),
        measured = s.measured, rows = rows, totalPct = s.totalPct, otherPct = s.otherPct, splitKnown = s.splitKnown,
        sinceLine = if (s.measured) "used since the last charge" else "used on battery" + (since?.let { " since $it" } ?: ""),
        footnote = if (s.measured) "Measured: Android's own per-app numbers since the last charge, read with the battery permission you granted. They never leave the phone."
        else "Estimate: drain while each app was on screen, split by time. Measured needs Shizuku (Data source).",
    )
}

private fun watchListing(watch: BatteryState, all: List<com.rehansyed.batterysync.shared.WatchAppsSummary>, hours: Int, range: AppsRange): Listing {
    val s = AppsTabLogic.watchSummary(all, hours)
    val rows = s?.apps.orEmpty().map { UsageRow(it.pkg, it.label, it.estimatedPct, it.foregroundMs) }.sortedByDescending { it.pct }
    val total = (s?.totalPct ?: 0.0).takeIf { it > 0 } ?: rows.sumOf { it.pct }
    val measured = s?.status == WatchAppsStatus.MEASURED
    return Listing(
        state = AppsTabLogic.watchState(all, hours),
        measured = measured, rows = rows, totalPct = total, otherPct = (total - rows.sumOf { it.pct }).coerceAtLeast(0.0),
        sinceLine = "${watch.name}, last ${if (range == AppsRange.DAY) "24 hours" else "7 days"}",
        footnote = if (measured) "Measured: Android's own per-app numbers on the watch since its last charge."
        else "Estimate: the watch's battery drop while each app was on screen, split by time.",
    )
}

@Composable
private fun MetaRow(measured: Boolean, range: AppsRange, onRange: (AppsRange) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Badge(measured)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AppsRange.entries.forEach { r -> PeriodChip(r.label, range == r) { onRange(r) } }
        }
    }
}

@Composable
private fun Badge(measured: Boolean) {
    if (measured) {
        // A tonal tag: the numbers come from the system.
        Text("Measured", style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 8.dp, vertical = 4.dp))
    } else {
        // A plain label with an info icon, so it never reads as a tappable chip beside the period chips.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(R.drawable.ic_bs_info), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Estimate", style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A filter chip with a 48 dp tap wrapper that carries the radio role. */
@Composable
private fun PeriodChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 32.dp).clip(shape)
                .then(
                    if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                    else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (selected) Icon(painterResource(R.drawable.ic_bs_check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(label, style = BatteryType.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Summary(l: Listing, onWatch: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The number is big and the words small, so "of the watch battery" never wraps under it.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(AppsTabLogic.pct(l.totalPct), style = BatteryType.numeralMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "of the ${if (onWatch) "watch " else ""}battery", style = BatteryType.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Text(l.sinceLine, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(AppsTabLogic.splitLine(l.rows.sumOf { it.pct }, l.otherPct, l.splitKnown), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** First and last rows of the list get the big corners, the ones between a small one: one grouped card. */
private fun rowShape(index: Int, count: Int): Shape {
    val big = 20.dp
    val small = 4.dp
    return RoundedCornerShape(
        topStart = if (index == 0) big else small, topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small, bottomEnd = if (index == count - 1) big else small,
    )
}

@Composable
private fun UsageRowView(r: UsageRow, totalPct: Double, topPct: Double, onWatch: Boolean, iconsHidden: Boolean, shape: Shape) {
    val line = AppsTabLogic.rowLine(r.foregroundMs, r.pct, totalPct)
    val pct = AppsTabLogic.pct(r.pct)
    val barColor = if (onWatch) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp)
            .clearAndSetSemantics { contentDescription = "${r.label}, $pct, $line" },
        verticalAlignment = if (iconsHidden) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!iconsHidden) AppIcon(r.pkg, onWatch)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.label, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(AppsTabLogic.barFraction(r.pct, topPct)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(barColor))
            }
        }
        Text(pct, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The app's launcher icon (40 dp). Rows on the watch side use the icon the watch sent ([WatchAppsStore.icons]),
 * else the phone's own icon when the same package is installed here, else a generic apps icon; rows on the
 * phone side use the phone's own icon, else the generic one ([IconSource]).
 */
@Composable
private fun AppIcon(pkg: String, onWatch: Boolean) {
    val context = LocalContext.current
    val watchFile = if (onWatch) WatchAppsStore.get(context).icons.collectAsState().value[pkg] else null
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg, watchFile) {
        value = withContext(Dispatchers.IO) {
            // Decoded once per file: produceState reruns only when the package or the file changes.
            val fromWatch = watchFile?.let { f ->
                runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull()
            }
            val fromPhone = if (fromWatch != null) null else {
                runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
            }
            when (IconSource.choose(hasWatchFile = fromWatch != null, installedOnPhone = fromPhone != null)) {
                IconSource.WATCH_FILE -> fromWatch
                IconSource.PHONE_APP -> fromPhone
                IconSource.GENERIC -> null
            }
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val bmp = icon
    if (bmp != null) {
        Image(bmp, contentDescription = null, modifier = Modifier.size(40.dp).clip(shape))
    } else {
        Box(Modifier.size(40.dp).clip(shape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_bs_apps), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun InfoBanner(@DrawableRes icon: Int, text: String) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun MessageCard(title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bs_apps), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

/** Wear OS has no Usage access screen: why, three steps and the command to run from a computer. */
@Composable
private fun WatchSetupCard(store: WatchAppsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val command = AppsTabLogic.watchGrantCommand()
    val steps = listOf(
        "On the watch, turn on Developer options › ADB debugging or Wireless debugging.",
        "Connect it to adb on your computer.",
        "Run this, with your watch's serial in place of <watch>:",
    )
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bs_watch), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Turn on app usage on the watch", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text("Wear OS has no Usage access screen, so this is a one-time grant from a computer with adb.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        steps.forEachIndexed { i, s ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${i + 1}.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        // A command is always left to right, also in Urdu.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                command,
                style = BatteryType.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("adb command", command))
                note = "Command copied."
            }) {
                Icon(painterResource(R.drawable.ic_bs_copy), null, Modifier.size(18.dp))
                Text("Copy", Modifier.padding(start = 8.dp))
            }
            Button(enabled = !checking, onClick = {
                scope.launch {
                    checking = true
                    note = if (store.requestFromWatch()) "Asked the watch. Numbers appear when it replies."
                    else "Can't reach the watch app. Check that the watch is connected."
                    checking = false
                }
            }) { Text("Check again") }
        }
        note?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Only app names and the times each was in use are read. Nothing inside apps.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun fmtSince(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    return t.format(if (t.toLocalDate() == LocalDate.now(t.zone)) hhmm else dayHhmm)
}

private fun fmtClock(ms: Long): String = fmtSince(ms)
