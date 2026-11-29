package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.shared.BudPart
import com.rehansyed.batterysync.shared.BudsPartHealth
import com.rehansyed.batterysync.shared.RatedLifeTable
import com.rehansyed.batterysync.shared.StoredReading
import com.rehansyed.batterysync.ui.theme.BatteryType

/** How far back per-part health looks. */
private const val PART_HEALTH_DAYS = 60L

/**
 * "Battery health by part" on the Earbuds page: Left, Right and Case, each from its own discharge cycles, against the
 * rated life (the user's value, else the model's built-in spec). A part without 3 cycles says "Learning: N more cycles".
 */
@Composable
internal fun BudsPartHealthSection(vm: AppViewModel, deviceId: String, deviceName: String, userRatedHours: Double?, onEditRated: () -> Unit) {
    val since = remember { System.currentTimeMillis() - PART_HEALTH_DAYS * 24 * 3_600_000L }
    val readings by vm.readings(deviceId, since).collectAsState(emptyList())
    val rated = remember(deviceName, userRatedHours) { RatedLifeTable.resolve(deviceName, userRatedHours) }
    val parts = remember(readings, rated) {
        BudsPartHealth.estimate(
            readings.map { StoredReading(it.timestampMs, it.level, it.leftLevel, it.rightLevel, it.caseLevel, it.leftCharging, it.rightCharging, it.caseCharging) },
            rated,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DeviceSection("Battery health by part")
        InfoCard {
            if (parts.isEmpty()) {
                Text("Learning: 3 more cycles", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("Appears once the left, right or case levels have been seen.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (p in parts) {
                val value = BudsPartHealth.valueText(p)
                val detail = BudsPartHealth.detailText(p)
                Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${p.part.label} health $value. $detail" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(partName(p.part), style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(detail, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BudsPartHealth.sourceText(rated), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onEditRated) { Text("Edit") }
            }
        }
    }
}

private fun partName(p: BudPart): String = when (p) { BudPart.LEFT -> "Left earbud"; BudPart.RIGHT -> "Right earbud"; BudPart.CASE -> "Case" }
