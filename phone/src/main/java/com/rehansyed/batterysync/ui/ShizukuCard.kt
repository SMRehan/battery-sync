package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.privileged.ShizukuSource
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The Shizuku connector on the Data source screen: status banner, switch, one action. */
@Composable
fun ShizukuCard() {
    val context = LocalContext.current
    val source = remember { ShizukuSource.get(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(source.status()) }
    var enabled by remember { mutableStateOf(source.enabled) }
    var lastRun by remember { mutableLongStateOf(source.lastRunMs) }
    LaunchedEffect(Unit) { while (true) { status = source.status(); lastRun = source.lastRunMs; delay(2_000) } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (status) {
            ShizukuSource.Status.NOT_INSTALLED -> Text(
                "Shizuku is not installed. Install it from its own page, start it, then come back here.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ShizukuSource.Status.NOT_RUNNING -> Banner(R.drawable.ic_bs_shield, "Shizuku isn't running. Open Shizuku and start it.", "Retry") { status = source.status() }
            ShizukuSource.Status.NEEDS_PERMISSION -> Banner(R.drawable.ic_bs_lock, "Allow battery-sync in Shizuku to read battery health and grant the battery permission once.", "Allow") { source.requestPermission() }
            ShizukuSource.Status.READY -> {
                val err = source.lastError
                if (err != null) Banner(R.drawable.ic_bs_clock, "The last Shizuku read failed: $err", "Retry") { scope.launch { source.runOnce() } }
            }
        }
        val installed = status != ShizukuSource.Status.NOT_INSTALLED
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Use Shizuku for battery health", style = BatteryType.bodyLarge,
                    color = if (installed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                )
                if (!installed) Text("Needs Shizuku, which is not installed.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(enabled && installed, { on -> enabled = on; source.enabled = on; if (on && source.status() == ShizukuSource.Status.READY) scope.launch { source.runOnce() } }, enabled = installed)
        }
        Text(
            if (lastRun > 0) "Last read ${Instant.ofEpochMilli(lastRun).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}" else "No read yet",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (status == ShizukuSource.Status.READY) OutlinedButton(onClick = { scope.launch { source.runOnce() } }) { Text("Read now") }
    }
}
