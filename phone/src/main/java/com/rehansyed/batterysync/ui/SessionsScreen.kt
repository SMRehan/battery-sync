package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.DayBar
import com.rehansyed.batterysync.shared.DeviceSessions
import com.rehansyed.batterysync.shared.SessionKind
import com.rehansyed.batterysync.shared.WeekSummary
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val listPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
private val weekdayFmt = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/**
 * Sessions page (HANDOVER §4 "New pages"). The phone shows All / Charges / Discharges, last-7-days bars and rows by day.
 * A device selector adds the watch and each earbuds part (left, right, case): their charges are built from the stored
 * readings. [onOpen] gets a session id; [initialSubject] is a [com.rehansyed.batterysync.shared.SessionSubject] key.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SessionsScreen(vm: AppViewModel, initialSubject: String? = null, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    var ui by remember { mutableStateOf<SessionsUi?>(null) }
    val devices by vm.devices.collectAsState()
    val deviceKey = devices.joinToString("|") { it.deviceId }
    var others by remember { mutableStateOf<List<SubjectCharges>>(emptyList()) }
    LaunchedEffect(Unit) {
        while (true) {
            ui = SessionsData.loadList(ctx, System.currentTimeMillis())
            delay(60_000)
        }
    }
    LaunchedEffect(deviceKey) {
        while (true) {
            others = SessionsData.loadOtherCharges(ctx, devices, System.currentTimeMillis())
            delay(60_000)
        }
    }
    var filter by rememberSaveable { mutableStateOf(0) }
    var selected by rememberSaveable { mutableStateOf(initialSubject ?: PHONE_SUBJECT) }
    val chosen = others.firstOrNull { it.subject.key == selected }
    val data = ui
    LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (others.isNotEmpty()) item("subjects") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = chosen == null, onClick = { selected = PHONE_SUBJECT }, label = { Text("Phone") })
                others.forEach { o ->
                    FilterChip(
                        selected = o === chosen, onClick = { selected = o.subject.key }, modifier = Modifier.widthIn(max = 220.dp),
                        label = { Text(o.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
        if (chosen != null) {
            deviceSessions(chosen, onOpen)
            return@LazyColumn
        }
        item { SessionSegmented(listOf("All", "Charges", "Discharges"), filter) { filter = it } }
        if (data == null) return@LazyColumn
        item("week") { SessionSectionTitle("Last 7 days"); SessionWeekCard(data.week) }
        val kind = when (filter) { 1 -> SessionKind.CHARGE; 2 -> SessionKind.DISCHARGE; else -> null }
        val rows = data.rows.filter { kind == null || it.item.kind == kind }
        if (rows.isEmpty()) {
            item("empty") {
                SessionCard {
                    Text("No sessions yet", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text("Charges and discharges show up here after the phone has recorded a few hours.",
                        style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        sessionRowsByDay(rows, data.nowMs, onOpen)
    }
}

private const val PHONE_SUBJECT = "phone"

/** Rows grouped under day headings, newest day first. */
private fun androidx.compose.foundation.lazy.LazyListScope.sessionRowsByDay(rows: List<SessionRowUi>, nowMs: Long, onOpen: (String) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val byDay = rows.groupBy { Instant.ofEpochMilli(it.item.startMs).atZone(zone).toLocalDate() }.toSortedMap(compareByDescending { it })
    byDay.forEach { (day, list) ->
        item("day-$day") { SessionSectionTitle(sessionDayLabel(day, today)) }
        items(list, key = { it.openId }) { SessionRowCard(it) { onOpen(it.openId) } }
    }
}

/** A watch, bluetooth device or earbuds part: totals over the window, then its charges by day. */
private fun androidx.compose.foundation.lazy.LazyListScope.deviceSessions(c: SubjectCharges, onOpen: (String) -> Unit) {
    item("totals") {
        val t = c.totals
        SessionSectionTitle("Last $DEVICE_SESSION_DAYS days")
        SessionCard(Modifier.semantics { contentDescription = "${c.label}: " + DeviceSessions.totalsText(t) }) {
            Text(DeviceSessions.totalsText(t), style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(t.avgRatePerHour?.let { "Usually ${DeviceSessions.rateText(it)} while charging" } ?: "No finished charge long enough for a rate yet.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (c.rows.isEmpty()) item("empty") {
        SessionCard {
            Text("No charges yet", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("Charges are found in the readings this phone stored for ${c.label}. They show up once it has been seen charging.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    sessionRowsByDay(c.rows, c.nowMs, onOpen)
}

@Composable
private fun SessionRowCard(row: SessionRowUi, onClick: () -> Unit) {
    val charge = row.item.kind == SessionKind.CHARGE
    val desc = "${row.title}, ${row.sub}, ${row.delta}, ${row.whenText}"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClickLabel = "Open session", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp).clearAndSetSemantics { contentDescription = desc },
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(if (charge) R.drawable.ic_bs_bolt else R.drawable.ic_bs_down), null,
            tint = if (charge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(row.title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (row.sub.isNotEmpty()) Text(row.sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(row.delta, style = BatteryType.titleMedium, color = if (charge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            Text(row.whenText, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Paired bars per day (charged = chargeFill, used = primary) with the week's totals. */
@Composable
private fun SessionWeekCard(week: WeekSummary) {
    val charged = LocalBatteryColors.current.phone.chargeFill
    val used = MaterialTheme.colorScheme.primary
    val zone = ZoneId.systemDefault()
    val summary = "Last 7 days: charged ${week.chargedPct}%, used ${week.usedPct}%, wear ${"%.2f".format(Locale.ENGLISH, week.wearCycles)} cycles"
    SessionCard(Modifier.semantics { contentDescription = summary }) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SessionLegendKey(charged, "Charged")
            SessionLegendKey(used, "Used")
        }
        val max = (week.bars.maxOfOrNull { maxOf(it.chargedPct, it.usedPct) } ?: 0).coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            week.bars.forEach { bar -> DayBarColumn(bar, max, charged, used, zone, Modifier.weight(1f)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Total("Charged", "${week.chargedPct}%", Modifier.weight(1f))
            Total("Used", "${week.usedPct}%", Modifier.weight(1f))
            Total("Wear", "%.2f".format(Locale.ENGLISH, week.wearCycles) + " cycles", Modifier.weight(1.3f))
        }
    }
}

@Composable
private fun DayBarColumn(bar: DayBar, max: Int, charged: androidx.compose.ui.graphics.Color, used: androidx.compose.ui.graphics.Color, zone: ZoneId, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().height(104.dp)) {
            val gap = 3.dp.toPx()
            val w = (size.width - gap) / 2
            fun bar(i: Int, v: Int, c: androidx.compose.ui.graphics.Color) {
                if (v <= 0) return
                val h = (size.height * v / max).coerceAtLeast(3.dp.toPx())
                drawRoundRect(c, Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(3.dp.toPx()))
            }
            bar(0, bar.chargedPct, charged)
            bar(1, bar.usedPct, used)
        }
        Text(Instant.ofEpochMilli(bar.dayStartMs).atZone(zone).format(weekdayFmt).take(3), style = BatteryType.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
private fun Total(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
