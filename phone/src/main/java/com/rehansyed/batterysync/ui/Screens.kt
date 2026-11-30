package com.rehansyed.batterysync.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.privileged.PrivilegedBattery
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.AutomateStatus
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingFill
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthText
import com.rehansyed.batterysync.shared.StatusCheck
import com.rehansyed.batterysync.monitor.StatusChecker
import com.rehansyed.batterysync.data.LastHealth
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val screenPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
private val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hhmm)

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
fun DevicesScreen(
    vm: AppViewModel,
    onOpen: (BatteryState) -> Unit,
    permissionBanner: (@Composable () -> Unit)?,
    onStatusCheck: () -> Unit = {},
    onDataSettings: () -> Unit = {},
    scrollToTop: Int = 0,
    onHomeAssistant: () -> Unit = onDataSettings,
) {
    RefreshOnOpen()
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val phone = devices.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
    val others = devices.filter { it.deviceId != BatteryReader.PHONE_ID }
    val predictions by rememberPredictions()
    val statusContext = LocalContext.current
    val statusFailing = rememberStatusFailing(statusContext)
    var sourcesSheet by remember { mutableStateOf(false) }
    if (sourcesSheet) SourcesSheet(showHomeAssistant = others.any { com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(it.deviceId) }) { sourcesSheet = false }
    // Readings grouped by where they come from (This phone, each paired Mac with its own devices nested, Home Assistant).
    val groups = rememberSourceGroups(devices, now)
    // The "update is out" notification opens this tab at the top, where the update card is.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(scrollToTop) { if (scrollToTop > 0) listState.scrollToItem(0) }
    LazyColumn(state = listState, contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        permissionBanner?.let { item { it() } }
        if (statusFailing > 0) item {
            Banner(R.drawable.ic_bs_info, StatusCheck.bannerText(statusFailing), "Review", onStatusCheck)
        }
        item { UpdateCard(vm, onDataSettings) }
        phone?.let { item { PhoneCard(it, now) { onOpen(it) } } }
        groups.forEachIndexed { index, group ->
            item(key = "group:${group.id}") {
                val target = group.opensDeviceId?.let { id -> devices.firstOrNull { it.deviceId == id } }
                val open: (() -> Unit)? = when {
                    group.kind == com.rehansyed.batterysync.shared.SourceGroups.Kind.HOME_ASSISTANT -> onHomeAssistant
                    target != null -> ({ onOpen(target) })
                    else -> null
                }
                SourceGroupHeader(group, open, if (index == 0) ({ sourcesSheet = true }) else null)
            }
            itemsIndexed(group.rows, key = { _, r -> "${group.id}/${r.id}" }) { i, row ->
                SourceGroupRow(row, now, lastNested = row.nested && group.rows.getOrNull(i + 1)?.nested != true, onOpen = onOpen)
            }
        }
        comingUp(others, predictions, now) { SectionTitle(it) }
        if (phone == null && others.isEmpty()) item {
            Text("Waiting for the first reading…", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Subline of the Current tile from the sign of the current; "Holding" when plugged in but not charging. */
internal fun currentContext(milliAmps: Long?, chargeState: String): String = when {
    chargeState == "NOT_CHARGING" -> "Holding"
    milliAmps == null -> "No reading"
    milliAmps < 0 -> "Discharging"
    milliAmps == 0L -> "Idle"
    else -> "Charging"
}

@Composable
fun PhoneScreen(
    vm: AppViewModel,
    onHealth: () -> Unit,
    onSessions: () -> Unit = {},
    onWear: () -> Unit = {},
    onHistory: () -> Unit = {},
) {
    val live by vm.live.collectAsState()
    val devices by vm.devices.collectAsState()
    val settings by vm.settings.collectAsState()
    val now by vm.now.collectAsState()
    val extras by rememberPhoneExtras()
    val reading = live ?: return
    val s = reading.state
    val stored = devices.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
    val roles = LocalBatteryColors.current.roles(DisplayRules.family(s, now))
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FillBox(s.level, roles, RoundedCornerShape(28.dp), Modifier.fillMaxWidth(), stripes = ChargingFill.shows(s, now)) {
                Column(Modifier.padding(20.dp)) {
                    StateIcon(s, now, roles.content, roles.track, 28)
                    Text("${s.level}%", style = BatteryType.numeralHero, color = roles.content)
                    Text(statusLine(s, now), style = BatteryType.bodyLarge, color = roles.content)
                }
            }
        }
        item { HaFillNote(s.deviceId) }
        item { PhoneTodayCard(extras, onHistory) }
        item {
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ma = reading.currentUa?.let { it / 1000 }
                val units = com.rehansyed.batterysync.data.rememberDisplayUnits()
                val cur = ma?.let { units.currentParts(it.toInt(), s.voltageMv) }
                StatTile("Current", cur?.value ?: "--", cur?.unit ?: "mA",
                    currentContext(ma, s.chargeState.name), Modifier.weight(1f))
                StatTile("Temperature", s.temperatureC?.let { units.tempValue(it) } ?: "--", units.tempLabel,
                    if ((s.temperatureC ?: 0f) >= settings.heatAlertC) "Hot" else "Normal", Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Voltage", s.voltageMv?.let { "%.2f".format(it / 1000f) } ?: "--", "V", null, Modifier.weight(1f))
                val lastHealth = remember { LastHealth(vm.getApplication()) }.read()
                val stale = lastHealth?.takeIf { !it.live(now) }
                val cycleHeadline by rememberCycleHeadline()
                StatTile("Health", stored?.healthPct?.let { "%.0f".format(it) } ?: "--", "%",
                    stale?.let { HealthText.sourceAge(it.label, now - it.atMs) } ?: cycleHeadline ?: "Tap for details",
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).semantics { contentDescription = "Battery health" }
                        .let { m -> m.then(Modifier) },
                )
            }
        }
        item { OutlinedButton(onClick = onHealth, modifier = Modifier.fillMaxWidth()) { Text("Battery health") } }
        extras.lasts?.let { item { FullBatterySection(it) } }
        item { SectionTitle("Predictions") }
        item {
            PhonePredictions(BatteryReader.PHONE_ID, now) {
                PredictionRow(R.drawable.ic_bs_clock, "Learning your usage", null, "Learning: a few more hours")
            }
        }
        if (s.isCharging) com.rehansyed.batterysync.shared.WearText.chargeCost(s.level)?.let { line ->
            item { Text(line, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        item {
            // Bottom links (HANDOVER "Phone page additions"): Sessions, Wear, Health.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                androidx.compose.material3.TextButton(onClick = onSessions) { Text("Sessions") }
                androidx.compose.material3.TextButton(onClick = onWear) { Text("Wear") }
                androidx.compose.material3.TextButton(onClick = onHealth) { Text("Health") }
            }
        }
    }
}

@Composable
fun HealthScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.refreshHealth(); PrivilegedStore.requestNow(vm.getApplication(), "request") }
    val health by vm.health.collectAsState()
    val context = LocalContext.current
    val privileged = remember { PrivilegedBattery.parse(PrivilegedStore(context).lastPayload) }
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val h = health
        item {
            val picked = h?.picked
            val last = h?.lastKnown
            val nowMs = System.currentTimeMillis()
            Text(picked?.let { "%.0f%%".format(it.healthPct) } ?: last?.let { "%.0f%%".format(it.healthPct) } ?: "--",
                style = BatteryType.numeralHero, color = MaterialTheme.colorScheme.onSurface)
            Text(
                picked?.let {
                    val own = it.method == HealthMethod.CHARGE_COUNTER || it.method == HealthMethod.CURRENT_INTEGRATION
                    "Using ${it.method.label()}" + (if (own) " · ${samples(it.sessionsUsed)}" else "") + (if (h.pick?.overridden == true) " · your choice" else "")
                }
                    ?: last?.let { "Last known · ${HealthText.sourceAge(it.label, nowMs - it.atMs)}" }
                    ?: "Needs a few full charges (20% → 80% or more)",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { SectionTitle("Methods") }
        // Tappable rows: automatic (device data first) or one method for every surface; see HealthMethodPicker.kt.
        healthMethodItems(h, privileged) { vm.chooseHealthMethod(it) }
        // The live estimate for the last known method is missing (source stale): keep its row, marked with its age.
        h?.lastKnown?.takeIf { l -> h.estimates.none { it.method == l.method } }?.let { l ->
            item { MethodLine(l.label, "%.1f%%".format(l.healthPct), "Last known · ${DisplayRules.shortAge(System.currentTimeMillis() - l.atMs)} ago") }
        }
        if ((h?.estimates.isNullOrEmpty()) && h?.lastKnown == null && privileged == null) item {
            Text("No method has enough data yet.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        healthHistoryItems(h)
        item {
            Text(listOfNotNull(
                h?.designCapacityMah?.let { "Design capacity %.0f mAh".format(it) },
            ).joinToString(" · "), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { CyclesSection() }
    }
}

internal fun samples(n: Int): String = if (n == 1) "1 sample" else "$n samples"

private fun HealthMethod.label() = when (this) {
    HealthMethod.CHARGE_COUNTER -> "Charge counter"
    HealthMethod.CURRENT_INTEGRATION -> "Current integration"
    HealthMethod.SYSTEM_STATE_OF_HEALTH -> "Android health index (Google)"
    HealthMethod.PRIVILEGED_LEARNED_CAPACITY -> "Kernel capacity (privileged)"
}

@Composable
private fun MethodLine(name: String, value: String, how: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(how, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun DeviceScreen(vm: AppViewModel, deviceId: String) {
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val s = devices.firstOrNull { it.deviceId == deviceId } ?: return
    val roles = LocalBatteryColors.current.roles(DisplayRules.family(s, now))
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FillBox(s.level, roles, RoundedCornerShape(28.dp), Modifier.fillMaxWidth(), stripes = ChargingFill.shows(s, now)) {
                Column(Modifier.padding(20.dp)) {
                    StateIcon(s, now, roles.content, roles.track, 28)
                    Text(s.name, style = BatteryType.titleLarge, color = roles.content, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    com.rehansyed.batterysync.shared.DeviceNaming.modelLine(s.name, s.model)?.let {
                        Text(it, style = BatteryType.bodyMedium, color = roles.content, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Text("${s.level}%", style = BatteryType.numeralLarge, color = roles.content)
                    Text(withRate(s, now, statusLine(s, now)), style = BatteryType.bodyLarge, color = roles.content)
                }
            }
        }
        item { LevelChart(vm, deviceId) }
    }
}

@Composable
fun HistoryScreen(vm: AppViewModel) = HistoryContent(vm)

/** Level line with charging spans as bands; the sessions list is the text alternative (later). */
@Composable
fun LevelChart(vm: AppViewModel, deviceId: String) {
    val since = remember { System.currentTimeMillis() - 24 * 3_600_000L }
    val readings by vm.readings(deviceId, since).collectAsState(initial = emptyList())
    val line = MaterialTheme.colorScheme.primary
    val band = MaterialTheme.colorScheme.primaryContainer
    val grid = MaterialTheme.colorScheme.outlineVariant
    val now = System.currentTimeMillis()
    Canvas(
        Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)
            .semantics { contentDescription = "Battery level over the last 24 hours, ${readings.size} readings" },
    ) {
        fun x(t: Long) = ((t - since).toFloat() / (now - since)) * size.width
        fun y(level: Int) = size.height * (1 - level / 100f)
        listOf(0, 50, 100).forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), 1f) }
        readings.zipWithNext().forEach { (a, b) ->
            if (a.chargeState == "CHARGING" || a.chargeState == "FULL") {
                drawRect(band, topLeft = Offset(x(a.timestampMs), size.height - 6.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(x(b.timestampMs) - x(a.timestampMs), 6.dp.toPx()))
            }
        }
        if (readings.size >= 2) {
            val path = Path().apply {
                moveTo(x(readings.first().timestampMs), y(readings.first().level))
                readings.drop(1).forEach { lineTo(x(it.timestampMs), y(it.level)) }
            }
            drawPath(path, line, style = Stroke(width = 3.dp.toPx()))
        }
    }
}

/** Alerts tab; the screen lives in [AlertsScreenV2]. */
@Composable
fun AlertsScreen(vm: AppViewModel, onShowAll: () -> Unit) = AlertsScreenV2(vm, onShowAll)

@Composable
fun DataSourceScreen(vm: AppViewModel, onHomeAssistant: () -> Unit = {}, onAddMac: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { PrivilegedStore(context) }
    var token by remember { mutableStateOf(store.token) }
    // Live check: the request time; the card says "Checking…" until a newer valid broadcast arrives.
    var requestedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(requestedAt) {
        PrivilegedStore.requestNow(context)
        while (true) { now = System.currentTimeMillis(); delay(1_000) }
    }
    val devices by vm.devices.collectAsState()
    val grantMissing = !vm.hasPrivilegedGrant()
    val status = store.status(now, grantMissing, requestedAt)
    val checkResult = AutomateStatus.checkResult(requestedAt, store.lastValidMs, now)
    val actions = remember(store) {
        AutomateCardActions(
            onOpenAutomate = {
                val launch = context.packageManager.getLaunchIntentForPackage("com.llamalab.automate")
                if (launch != null) context.startActivity(launch) else openFlowPage(context)
            },
            onSendNow = { requestedAt = System.currentTimeMillis() },
            onCopyToken = { copy(context, token) },
            onNewToken = { token = store.regenerateToken() },
            onGetFlow = { openFlowPage(context) },
            onHowItWorks = { openFlowPage(context) },
        )
    }
    val phone = devices.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Where readings come from. Use more than one and each reading is tagged with its source, so History can compare them.",
                style = BatteryType.bodyLarge, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
        item {
            SourceCard(R.drawable.ic_bs_phone, "Own recording") {
                Text("Measures every 2 s while charging or while the app is open, every minute otherwise. Works on every phone.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Running" + (phone?.let { " · last reading ${clock(it.timestampMs)}" } ?: ""),
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SourceCard(R.drawable.ic_bs_key, "Privileged: Shizuku") {
                Text("A one-time grant through Shizuku. Adds Android's own health number, first-use date and per-app battery use.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ShizukuCard()
            }
        }
        item {
            AutomateCard(
                status, AutomateStatus.detail(status, now, ::clock, checkResult), AutomateStatus.lastGoodLine(status, ::clock),
                AutomateStatus.facts(status, now, ::clock), token, actions,
            )
        }
        item { HomeAssistantSourceCard(onHomeAssistant) }
        item { MacsSourceCard(onAddMac) }
        item {
            SourceCard(R.drawable.ic_bs_watch, "Watch app") {
                Text(watchLine(devices.firstOrNull { it.kind == com.rehansyed.batterysync.shared.DeviceKind.WATCH }, now),
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Text("The privileged sources are optional and meant for people comfortable with Shizuku or Automate. battery-sync never asks for root.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        }
    }
}

/** "Pixel Watch 2 · connected · app 1.0.0 · last sync 19:24". */
internal fun watchLine(watch: BatteryState?, nowMs: Long): String {
    if (watch == null) return "Not installed on a watch yet"
    return listOfNotNull(
        watch.name,
        if (DisplayRules.isStale(watch, nowMs)) "not connected" else "connected",
        watch.appVersionName?.let { "app $it" },
        "last sync ${clock(watch.timestampMs)}",
    ).joinToString(" · ")
}

private const val FLOW_PAGE = "https://github.com/SMRehan/battery-sync"

/** The flow and its explanation live on the project page; opened in the browser. */
private fun openFlowPage(context: Context) {
    runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(FLOW_PAGE))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("battery-sync token", text))
}
