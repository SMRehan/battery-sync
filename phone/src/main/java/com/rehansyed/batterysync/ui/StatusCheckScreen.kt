package com.rehansyed.batterysync.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.monitor.StatusChecker
import com.rehansyed.batterysync.perapp.UsageAccess
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.CheckFix
import com.rehansyed.batterysync.shared.CheckRow
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.StatusCheck
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.launch

/**
 * Status check (HANDOVER §4): what battery-sync needs to keep recording, and what is optional.
 * Failing rows carry their fix as a tonal button; the page re-checks when it opens, on return
 * from Android settings and on "Check again".
 */
@Composable
fun StatusCheckScreen(vm: AppViewModel, onDataSource: () -> Unit, onOpenDevice: (BatteryState) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val devices by vm.devices.collectAsState()
    var rows by remember { mutableStateOf<List<CheckRow>?>(null) }
    var checkedAt by remember { mutableStateOf("") }
    var disclosure by remember { mutableStateOf(false) }
    var installHelp by remember { mutableStateOf(false) }

    fun recheck() {
        scope.launch {
            rows = StatusChecker.current(context)
            checkedAt = StatusChecker.clock(System.currentTimeMillis())
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { recheck() }

    fun appSettings(action: String = Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
        val intent = if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
            Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(action, Uri.parse("package:${context.packageName}"))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorService.requestPush(context, urgent = false); recheck()
    }
    val nearbyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorService.requestPush(context, urgent = false); recheck()
    }

    // The disclosure always comes before Android's usage-access page; the page is never opened directly.
    BackHandler(enabled = disclosure) { disclosure = false }
    if (disclosure) {
        UsageDisclosure(
            onAgree = { disclosure = false; UsageAccess.openSettings(context) },
            onNotNow = { disclosure = false },
        )
        return
    }

    fun fix(row: CheckRow) {
        when (row.fix) {
            CheckFix.NONE -> Unit
            CheckFix.START_RECORDING -> { MonitorService.start(context); MonitorService.requestPush(context, urgent = true); recheck() }
            CheckFix.ALLOW_NOTIFICATIONS ->
                if (Build.VERSION.SDK_INT >= 33 && !StatusChecker.askedBefore(context, "notifications")) {
                    StatusChecker.markAsked(context, "notifications")
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else appSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            CheckFix.ALLOW_NEARBY ->
                if (Build.VERSION.SDK_INT >= 31 && !StatusChecker.askedBefore(context, "nearby")) {
                    StatusChecker.markAsked(context, "nearby")
                    nearbyLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else appSettings()
            // The app's own page (Battery > Unrestricted), never the system "ignore optimisations" popup.
            CheckFix.BATTERY_SETTINGS -> appSettings()
            CheckFix.USAGE_DISCLOSURE -> disclosure = true
            CheckFix.DATA_SOURCE -> onDataSource()
            CheckFix.INSTALL_WATCH -> devices.firstOrNull { it.kind == DeviceKind.WATCH }?.let(onOpenDevice) ?: run { installHelp = true }
        }
    }

    val shown = rows
    LazyColumn(contentPadding = deviceScreenPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (shown == null) return@LazyColumn
        val failing = StatusCheck.failing(shown)
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(StatusCheck.headline(failing), style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(StatusCheck.subline(failing, checkedAt), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { CheckLabel("Needed") }
        val needed = shown.filter { it.needed }
        items(needed.size) { CheckRowItem(needed[it], needed.size, it, ::fix) }
        item { CheckLabel("Optional") }
        val optional = shown.filter { !it.needed }
        items(optional.size) { CheckRowItem(optional[it], optional.size, it, ::fix) }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = ::recheck) {
                    Icon(painterResource(R.drawable.ic_bs_refresh), null, Modifier.size(18.dp))
                    Text("Check again", Modifier.padding(start = 8.dp))
                }
            }
        }
    }

    if (installHelp) AlertDialog(
        onDismissRequest = { installHelp = false },
        title = { Text("Install battery-sync on the watch") },
        text = { Text("Install battery-sync on the watch to see your phone's battery in a complication and a tile, and to record the watch's own battery.") },
        confirmButton = { TextButton(onClick = { installHelp = false }) { Text("Got it") } },
    )
}

/** One check: status icon, label and state text, and the fix button when it fails. Rows in a group share rounded outer corners. */
@Composable
private fun CheckRowItem(row: CheckRow, count: Int, index: Int, onFix: (CheckRow) -> Unit) {
    val m = MaterialTheme.colorScheme
    val big = 20.dp
    val small = 4.dp
    val shape = RoundedCornerShape(
        topStart = if (index == 0) big else small, topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small, bottomEnd = if (index == count - 1) big else small,
    )
    val (iconBg, iconFg) = when {
        row.ok -> m.primaryContainer to m.onPrimaryContainer
        row.needed -> m.errorContainer to m.onErrorContainer
        else -> m.surfaceContainerHighest to m.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(m.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${row.title}: ${row.sub}" },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            painterResource(if (row.ok) R.drawable.ic_bs_check else if (row.needed) R.drawable.ic_bs_close else R.drawable.ic_bs_info), null,
            tint = iconFg, modifier = Modifier.padding(top = 1.dp).size(24.dp).background(iconBg, CircleShape).padding(4.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(row.title, style = BatteryType.titleMedium, color = m.onSurface)
            Text(row.sub, style = BatteryType.bodyMedium, color = m.onSurfaceVariant)
            if (!row.ok && row.fixLabel != null) FilledTonalButton(onClick = { onFix(row) }, Modifier.padding(top = 8.dp)) { Text(row.fixLabel!!) }
        }
    }
}

@Composable
private fun CheckLabel(text: String) {
    Text(text, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp))
}

/**
 * The failing count for the Devices banner and the Settings row: evaluated live with
 * [StatusChecker.current] when the screen opens and on every resume; the stored count only
 * stands in while that runs.
 */
@Composable
internal fun rememberStatusFailing(context: android.content.Context): Int {
    val stored by remember { StatusChecker.failing(context) }.collectAsState()
    var live by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch { live = StatusCheck.failing(StatusChecker.current(context)) }
    }
    return StatusCheck.shownCount(live, stored)
}

/** The Settings row: "Status check" with the live result ("All good", "2 need attention"). */
@Composable
internal fun StatusCheckRule(onClick: () -> Unit) {
    val failing = rememberStatusFailing(LocalContext.current)
    ValueRule("Status check", StatusCheck.settingsLine(failing), null, onClick)
}
