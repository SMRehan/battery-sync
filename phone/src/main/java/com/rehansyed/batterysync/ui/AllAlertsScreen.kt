package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.shared.AlertGroup
import com.rehansyed.batterysync.shared.AlertGrouping
import com.rehansyed.batterysync.ui.theme.BatteryType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private class DayGroup(val day: String, val items: List<AlertGroup>)

private fun dayLabel(d: LocalDate, today: LocalDate): String = when {
    d == today -> "Today"
    d == today.minusDays(1) -> "Yesterday"
    else -> d.format(DateTimeFormatter.ofPattern(if (d.isAfter(today.minusDays(7))) "EEEE" else "EEE d MMM", Locale.getDefault()))
}

/** Every stored alert, grouped by day, repeats within a day collapsed. Opened from "Show all". */
@Composable
fun AllAlertsScreen(vm: AppViewModel) {
    val alerts by rememberAlerts()
    val now by vm.now.collectAsState()
    val days = remember(alerts, now) {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        alerts.groupBy { Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate() }
            .toSortedMap(compareByDescending { it })
            .map { (d, list) -> DayGroup(dayLabel(d, today), AlertGrouping.collapse(list.map { it.toLine() })) }
    }
    LazyColumn(contentPadding = screenInsets, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (days.isEmpty()) item {
            Text("No alerts yet. They show up here and as notifications.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        days.forEach { g ->
            item(key = "h" + g.day) { GroupLabel(g.day) }
            item(key = "g" + g.day) {
                SettingsGroup {
                    g.items.forEachIndexed { i, a ->
                        if (i > 0) RuleDivider()
                        FullRow(a, now)
                    }
                }
            }
        }
    }
}

@Composable
private fun FullRow(a: AlertGroup, nowMs: Long) {
    val error = a.type == "low" || a.type == "heat"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${a.title}, ${shortWhen(a.timeMs, nowMs)}" + if (a.count > 1) ", ${a.count} times" else "" },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(iconForAlert(a.type)), null, Modifier.size(20.dp),
            tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(a.title, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (a.text.isNotBlank()) Text(a.text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(shortWhen(a.timeMs, nowMs), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (a.count > 1) CountBadge(a.count)
        }
    }
}
