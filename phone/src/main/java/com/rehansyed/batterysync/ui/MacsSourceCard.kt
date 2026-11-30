package com.rehansyed.batterysync.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.mac.BleMacTransport
import com.rehansyed.batterysync.mac.MacLinkFailure
import com.rehansyed.batterysync.mac.MacSync
import com.rehansyed.batterysync.shared.MacSettingsText
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.delay

/** The card title on the Data source screen. */
internal const val MACS_CARD_TITLE = "Macs"

/** Data source › Macs: "Add Mac" while none is paired; each paired Mac's name, last sync and Forget, then "Add another Mac". */
@Composable
internal fun MacsSourceCard(onAddMac: () -> Unit) {
    val context = LocalContext.current
    val sync = remember { MacSync.get(context) }
    val status by sync.status.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
    var confirmForget by remember { mutableStateOf<com.rehansyed.batterysync.mac.MacLink?>(null) }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        sync.setForeground(true) // starts the held link again now that the permission may be there
        sync.refresh()
    }

    SourceCard(R.drawable.ic_bs_laptop, MACS_CARD_TITLE) {
        Text(MacSettingsText.ADD_SUB, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!status.paired) {
            FilledTonalButton(onClick = onAddMac) { Text(MacSettingsText.ADD) }
        } else {
            // One block per paired Mac: its name and last sync, why the last try failed, and Add again / Forget for that Mac.
            status.macs.forEach { mac ->
                val problem = mac.failure?.takeIf { it.terminal }
                Column(Modifier.fillMaxWidth()) {
                    Text(MacSettingsText.line(mac.name, mac.lastSyncMs, now), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (problem != null) Text(problem.message, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (problem == MacLinkFailure.AUTH_REJECTED) TextButton(onClick = onAddMac) { Text("Add again") }
                        if (problem == MacLinkFailure.NO_PERMISSION && BleMacTransport.supported()) TextButton(onClick = { allow.launch(BleMacTransport.permissions) }) { Text("Allow") }
                        TextButton(onClick = { confirmForget = mac }) { Text(MacSettingsText.FORGET) }
                    }
                }
            }
            FilledTonalButton(onClick = onAddMac) { Text("Add another Mac") }
        }
    }
    confirmForget?.let { mac ->
        AlertDialog(
            onDismissRequest = { confirmForget = null },
            title = { Text(MacSettingsText.forgetTitle(mac.name)) },
            text = { Text(MacSettingsText.FORGET_BODY) },
            confirmButton = { TextButton(onClick = { confirmForget = null; sync.forget(mac.macId ?: mac.slot) }) { Text(MacSettingsText.FORGET) } },
            dismissButton = { TextButton(onClick = { confirmForget = null }) { Text("Keep") } },
        )
    }
}
