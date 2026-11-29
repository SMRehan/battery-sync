package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.privileged.PrivilegedBattery
import com.rehansyed.batterysync.shared.HealthChoice
import com.rehansyed.batterysync.shared.HealthEstimate
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthText
import com.rehansyed.batterysync.ui.theme.BatteryType

private const val STALE_DEVICE_MS = 2 * 60 * 60 * 1000L

/**
 * The "Methods" part of Battery health: the automatic row (device data first, the default), one tappable row per
 * method that has a reading, and the note shown when the chosen method has no reading yet. Tapping a method asks
 * before it becomes the figure every surface shows ([AppViewModel.chooseHealthMethod]).
 */
fun LazyListScope.healthMethodItems(h: HealthSummary?, privileged: PrivilegedBattery?, onChoose: (HealthMethod?) -> Unit) {
    val pick = h?.pick
    pick?.fallbackNote?.let { note ->
        item {
            Text(note, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.semantics { contentDescription = note })
        }
    }
    if (h == null || pick == null) return
    item {
        val auto = pick.automatic
        PickRow(
            title = HealthChoice.AUTOMATIC_LABEL,
            detail = "Kernel capacity, then Android health, then your own estimates",
            value = auto?.let { "%.1f%%".format(it.healthPct) } ?: "--",
            mark = if (pick.override == null || pick.overrideUnavailable) "Selected" else null,
            onClick = { if (pick.override != null) onChoose(null) },
        )
    }
    h.estimates.forEach { e ->
        item(key = e.method.name) {
            var asking by remember { mutableStateOf(false) }
            val shown = pick.chosen?.method == e.method
            val mark = when {
                pick.overridden && shown -> "Showing everywhere"
                !pick.overridden && shown -> "Automatic pick"
                else -> null
            }
            val atMs = h.candidates.firstOrNull { it.method == e.method }?.measuredAtMs
            PickRow(
                title = HealthText.methodLabel(e.method),
                detail = detailFor(e, privileged, atMs),
                value = "%.1f%%".format(e.healthPct),
                mark = mark,
                onClick = { if (!(pick.overridden && shown)) asking = true },
            )
            if (asking) {
                val name = HealthText.methodLabel(e.method)
                AlertDialog(
                    onDismissRequest = { asking = false },
                    title = { Text("Use $name?") },
                    text = { Text("The health card, widgets, watch and notification will all show this method's figure, ${"%.1f".format(e.healthPct)}%. You can go back to automatic here at any time.") },
                    confirmButton = { TextButton(onClick = { asking = false; onChoose(e.method) }) { Text("Use this everywhere") } },
                    dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
                )
            }
        }
    }
}

private fun detailFor(e: HealthEstimate, privileged: PrivilegedBattery?, measuredAtMs: Long?): String {
    val device = e.method == HealthMethod.PRIVILEGED_LEARNED_CAPACITY || e.method == HealthMethod.SYSTEM_STATE_OF_HEALTH
    val base = when {
        e.method == HealthMethod.PRIVILEGED_LEARNED_CAPACITY && privileged?.chargeFullUah != null && privileged.chargeFullDesignUah != null ->
            "${privileged.chargeFullUah / 1000} of ${privileged.chargeFullDesignUah / 1000} mAh" + (privileged.healthIndiCap?.let { " · Google: $it%" } ?: "")
        device -> if (e.method == HealthMethod.SYSTEM_STATE_OF_HEALTH && e.healthPct >= HealthChoice.FLAT_INDEX_PCT) "Flat index, not a capacity" else "Device figure"
        else -> samples(e.sessionsUsed) + (if (e.sessionsUsed > 1) " · ±%.1f%%".format(e.spreadPct) else "")
    }
    val age = measuredAtMs?.let { System.currentTimeMillis() - it }
    return if (device && age != null && age > STALE_DEVICE_MS) base + " · last read ${com.rehansyed.batterysync.shared.DisplayRules.shortAge(age)} ago" else base
}

@Composable
private fun PickRow(title: String, detail: String, value: String, mark: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(if (mark == "Selected" || mark == "Showing everywhere") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (mark != null) Text(mark, style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
        }
        Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
