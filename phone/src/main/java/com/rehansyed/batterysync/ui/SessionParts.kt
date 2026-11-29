package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.ui.theme.BatteryType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** "Today", "Yesterday" or "Fri 21 Nov". */
internal fun sessionDayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(dayFmt)
}

/** "today 07:20", "yesterday 23:41" or "Fri 21 Nov 19:24". */
internal fun sessionWhen(ms: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val d = when (day) { today -> "today"; today.minusDays(1) -> "yesterday"; else -> day.format(dayFmt) }
    return "$d ${SessionsData.clock(ms, zone)}"
}

@Composable
internal fun SessionSectionTitle(text: String, aside: String? = null) {
    Row(Modifier.padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        aside?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun SessionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
internal fun SessionSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, label ->
            SegmentedButton(
                selected = selected == i, onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.height(48.dp),
            ) { Text(label) }
        }
    }
}

/** A colour key for a chart legend: [dot] for a scatter dot, else a short bar. */
@Composable
internal fun SessionLegendKey(color: Color, label: String, dot: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot) Column(Modifier.size(10.dp).clip(CircleShape).background(color)) {}
        else Column(Modifier.width(14.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color)) {}
        Text(label, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** 12 000 becomes "12,000"; fixed locale so digits never change with the phone's language. */
internal fun sessionInt(v: Double): String = "%,.0f".format(Locale.ENGLISH, v)
