package com.rehansyed.batterysync.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.backup.BackupManager
import com.rehansyed.batterysync.backup.RestartActivity
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.BackupException
import com.rehansyed.batterysync.shared.CurrentUnit
import com.rehansyed.batterysync.shared.ExportReading
import com.rehansyed.batterysync.shared.ExportSession
import com.rehansyed.batterysync.shared.HistoryExport
import com.rehansyed.batterysync.shared.HistoryKeep
import com.rehansyed.batterysync.shared.TempUnit
import com.rehansyed.batterysync.shared.TodayRange
import com.rehansyed.batterysync.summary.SummaryWork
import com.rehansyed.batterysync.sync.WatchLink
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A row with a title, a hint and a single choice among [options] shown as chips. */
@Composable
private fun <T> ChoiceRule(title: String, sub: String?, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text(title, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (sub != null) Text(sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected, onClick = { onSelect(value) },
                    label = { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Data, units and charts: units, chart options, summaries and history (HANDOVER §4). */
@Composable
fun DataSettingsScreen(vm: AppViewModel) {
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Backup and restore: a busy line while it runs, the verified backup awaiting the user's yes, a watch blob kept for later.
    var busy by remember { mutableStateOf<String?>(null) }
    var toRestore by remember { mutableStateOf<BackupManager.Inspected?>(null) }
    var watchRestoreReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            watchRestoreReady = BackupManager.hasPendingWatch(context) && WatchLink.isReachable(context)
            delay(10_000)
        }
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = "Backing up. This can take up to 20 seconds while the watch answers."
            message = BackupManager.backup(context, uri).text
            busy = null
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = "Checking the backup"
            message = try {
                toRestore = BackupManager.inspect(context, uri)
                null
            } catch (e: BackupException) {
                e.message
            } catch (e: Exception) {
                "Could not read the backup: ${e.message ?: e.javaClass.simpleName}"
            }
            busy = null
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            message = if (exportHistory(context, uri)) "History saved" else "Could not save the file"
        }
    }
    fun change(f: (AppSettings) -> AppSettings) {
        vm.updateSettings(f)
    }
    fun summaries(f: (AppSettings) -> AppSettings) {
        change(f)
        val next = f(settings)
        if (next.dailySummary || next.weeklySummary) SummaryWork.ensureChannels(context)
        SummaryWork.sync(context, next, replace = true)
    }

    LazyColumn(contentPadding = screenInsets, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { GroupLabel("Units") }
        item {
            SettingsGroup {
                ChoiceRule("Temperature", null, listOf(TempUnit.CELSIUS to "°C", TempUnit.FAHRENHEIT to "°F"), settings.tempUnit) { v -> change { s -> s.copy(tempUnit = v) } }
                RuleDivider()
                ChoiceRule(
                    "Charge speed", "Watts use the battery voltage; % per hour needs the battery capacity.",
                    listOf(CurrentUnit.MA to "mA", CurrentUnit.WATT to "W", CurrentUnit.PERCENT_PER_HOUR to "% per hour"), settings.currentUnit,
                ) { v -> change { s -> s.copy(currentUnit = v) } }
            }
        }
        item { GroupLabel("Charts") }
        item {
            SettingsGroup {
                ChoiceRule("Phone page chart", null, TodayRange.entries.map { it.hours to it.label }, settings.todayRangeHours) { v -> change { s -> s.copy(todayRangeHours = v) } }
                RuleDivider()
                ToggleRule("Temperature line", "On the phone and history charts", settings.showTempLine) { v -> change { s -> s.copy(showTempLine = v) } }
                RuleDivider()
                ToggleRule("Screen-on band", "Along the bottom of the chart", settings.showScreenBand) { v -> change { s -> s.copy(showScreenBand = v) } }
            }
        }
        item { GroupLabel("Widget") }
        item {
            SettingsGroup {
                ToggleRule("Hide disconnected devices", "Leave devices that are not connected out of the home-screen widget. The app's list keeps them.", settings.hideDisconnectedOnWidget) { v -> change { s -> s.copy(hideDisconnectedOnWidget = v) } }
            }
        }
        item { GroupLabel("Summaries") }
        item {
            SettingsGroup {
                ToggleRule("Daily summary at 21:00", "Used, charged and screen time, as a notification", settings.dailySummary) { v -> summaries { s -> s.copy(dailySummary = v) } }
                RuleDivider()
                ToggleRule("Weekly summary, Friday 18:00", "The week against the one before, and the wear", settings.weeklySummary) { v -> summaries { s -> s.copy(weeklySummary = v) } }
                RuleDivider()
                ToggleRule("Silent notifications", "No sound or vibration", settings.silentSummaries) { v -> change { s -> s.copy(silentSummaries = v) } }
            }
        }
        item { GroupLabel("History") }
        item {
            SettingsGroup {
                ChoiceRule(
                    "Keep history for", "Older readings are deleted overnight. Sessions and health stay.",
                    HistoryKeep.entries.map { it to it.label }, settings.historyKeep,
                ) { v -> change { s -> s.copy(historyKeep = v) } }
                RuleDivider()
                ValueRule("Export history", "CSV of readings and sessions, saved where you choose", null) { export.launch("battery-sync-history.csv") }
                RuleDivider()
                ValueRule("Delete all data", "Asks first. Cannot be undone.", null) { confirmDelete = true }
            }
        }
        item { GroupLabel("Google Drive backup") }
        item {
            val backupState = remember { com.rehansyed.batterysync.backup.AutoBackupState.read(context) }
            SettingsGroup {
                ValueRule(
                    "Automatic backup to Google Drive",
                    com.rehansyed.batterysync.shared.AutoBackupLogic.statusLine(backupState, System.currentTimeMillis()),
                    null,
                ) {
                    // Android's own backup page: this app has no switch of its own, it uses the system backup.
                    runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_PRIVACY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                }
            }
        }
        item {
            Text(
                "Uses Android's own Google backup (no sign-in or network access by this app). It saves the reading history, settings, device names, Mac pairings and the Automate token, and only when the backup can be encrypted with your screen lock. A restored phone gets them back; the Home Assistant link is set up again. Tap to open Android's backup settings.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }
        item { GroupLabel("Backup and restore") }
        item {
            SettingsGroup {
                ValueRule("Back up all data", "One zip: battery history, device names and Bluetooth addresses, settings and the Automate token. The watch is included when it is connected.", null) {
                    if (busy == null) backup.launch("battery-sync-backup-${java.time.LocalDate.now()}.zip")
                }
                RuleDivider()
                ValueRule("Restore from backup", "Replaces everything on this phone with a backup made by this app.", null) {
                    if (busy == null) restore.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }
                if (watchRestoreReady) {
                    RuleDivider()
                    ValueRule("Restore watch data", "The backup held watch data and the watch is connected now.", null) {
                        if (busy == null) scope.launch {
                            busy = "Sending to the watch"
                            message = if (BackupManager.sendPendingWatch(context)) "Watch data sent. The watch restarts its app to load it." else "Could not reach the watch"
                            busy = null
                        }
                    }
                }
            }
        }
        item {
            Text(
                "The backup stays wherever you save it. It is not uploaded anywhere, and nothing here uses the network. Keep it private: it holds your Automate token.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }
        busy?.let { item { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) } }
        message?.let { item { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) } }
    }

    toRestore?.let { found ->
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(found.createdMs))
        AlertDialog(
            onDismissRequest = { toRestore = null; BackupManager.discard(context) },
            title = { Text("Restore from backup?") },
            text = {
                Text(
                    "Replace all data on this phone with the backup from $date? The app restarts afterwards." +
                        if (found.hasWatch) " The backup also holds watch data, which is sent to the watch." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    toRestore = null
                    scope.launch {
                        busy = "Restoring"
                        val failure = BackupManager.apply(context, found)
                        busy = null
                        if (failure != null) message = failure else RestartActivity.restart(context)
                    }
                }) { Text("Replace data") }
            },
            dismissButton = { TextButton(onClick = { toRestore = null; BackupManager.discard(context) }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete all data?") },
            text = {
                Text(
                    "This deletes every stored reading, charge session, prediction and alert, and resets the settings of each device " +
                        "(rated life, design capacity, hidden, alert level). Your app settings and data source stay. It cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { Repository.get(context).deleteAllData() }
                        message = "All data deleted"
                    }
                }) { Text("Delete all data") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Writes readings (in pages, so memory stays flat) and charge sessions to [uri] as CSV. */
private suspend fun exportHistory(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val repo = Repository.get(context)
        val out = context.contentResolver.openOutputStream(uri, "w") ?: return@runCatching false
        out.bufferedWriter(Charsets.UTF_8).use { w ->
            w.append("# readings\r\n").append(HistoryExport.READINGS_HEADER).append("\r\n")
            var after = 0L
            while (true) {
                val page = repo.readingPage(after)
                if (page.isEmpty()) break
                page.forEach {
                    w.append(HistoryExport.readingLine(ExportReading(it.deviceId, it.timestampMs, it.level, it.chargeState, it.currentMa, it.voltageMv, it.temperatureC, it.screenOn, it.source))).append("\r\n")
                }
                after = page.last().id
            }
            w.append("\r\n# charge sessions\r\n").append(HistoryExport.SESSIONS_HEADER).append("\r\n")
            repo.allSessions().forEach {
                w.append(HistoryExport.sessionLine(ExportSession(it.deviceId, it.method, it.startMs, it.endMs, it.startLevel, it.endLevel, it.chargedMah))).append("\r\n")
            }
        }
        true
    }.getOrDefault(false)
}
