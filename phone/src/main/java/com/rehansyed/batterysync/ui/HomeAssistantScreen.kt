package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.ha.HaClient
import com.rehansyed.batterysync.ha.HaStore
import com.rehansyed.batterysync.ha.HaSync
import com.rehansyed.batterysync.ha.HaTokenStore
import com.rehansyed.batterysync.shared.BudsRow
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun hhmm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

/** "Last sync 14:05", the last problem, or how to start; for this screen and the Data source card. */
internal fun haStatusLine(config: com.rehansyed.batterysync.ha.HaConfig, hasToken: Boolean): String = when {
    !config.configured || !hasToken -> "Not set up"
    config.selections.isEmpty() -> "Connected · no devices chosen yet"
    config.lastError != null && config.lastErrorMs >= config.lastOkMs -> "Last sync failed at ${hhmm(config.lastErrorMs)}: ${config.lastError}"
    config.lastOkMs > 0 -> "${config.selections.size} ${if (config.selections.size == 1) "device" else "devices"} · last sync ${hhmm(config.lastOkMs)}"
    else -> "${config.selections.size} ${if (config.selections.size == 1) "device" else "devices"} · waiting for the first sync"
}

/** Settings → Data source → Home Assistant: address, token, connection test, the sensors to show, removal. */
@Composable
fun HomeAssistantScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { HaStore.get(context) }
    val tokens = remember { HaTokenStore(context) }
    val config by store.config.collectAsState()

    var address by remember { mutableStateOf(config.baseUrl) }
    // The typed token lives only in this screen's memory until it is saved encrypted; it is never shown back.
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(tokens.hasToken) }
    var replacing by remember { mutableStateOf(!tokens.hasToken) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var loading by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf<HomeAssistant.Listing?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }
    var ticked by remember { mutableStateOf(config.selections.map { it.entityId }.toSet()) }
    var saving by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    fun testAndSave() {
        val url = when (val c = HomeAssistant.checkUrl(address)) {
            is HomeAssistant.UrlCheck.Bad -> { result = false to c.message; return }
            is HomeAssistant.UrlCheck.Ok -> c.baseUrl
        }
        val candidate = token.trim().ifEmpty { tokens.load() }
        if (candidate.isNullOrEmpty()) { result = false to HomeAssistant.problemText(HomeAssistant.Problem.NO_TOKEN, ""); return }
        scope.launch {
            testing = true
            result = null
            when (val r = HaClient(url, candidate).check()) {
                is HaClient.Result.Ok -> {
                    if (token.isNotBlank()) tokens.save(candidate)
                    val changedServer = config.baseUrl.isNotEmpty() && config.baseUrl != url
                    store.update { it.copy(baseUrl = url, lastError = null) }
                    if (changedServer) listing = null
                    address = url
                    token = ""
                    hasToken = true
                    replacing = false
                    result = true to "Connected: Home Assistant answered \"API running\"."
                    HaSync.schedule(context)
                }
                is HaClient.Result.Failed -> result = false to r.message
            }
            testing = false
        }
    }

    fun loadDevices() {
        val token = tokens.load() ?: return
        scope.launch {
            loading = true
            listError = null
            val client = HaClient(store.current().baseUrl, token)
            when (val r = client.states()) {
                is HaClient.Result.Ok -> listing = HomeAssistant.listing(r.value, client.registry())
                is HaClient.Result.Failed -> listError = r.message
            }
            loading = false
        }
    }

    fun saveDevices() {
        val all = listing?.all ?: return
        scope.launch {
            saving = true
            val repo = Repository.get(context)
            val before = store.current().selections
            // A sensor Home Assistant no longer has isn't listed, so it can't stay ticked: saving drops it.
            val listed = all.map { it.entityId }.toSet()
            val kept = before.filter { it.entityId in ticked && it.entityId in listed }
            before.filter { it !in kept }.forEach { HaSync.forget(repo, it) }
            val added = all.filter { it.entityId in ticked && kept.none { k -> k.entityId == it.entityId } }.map(HomeAssistant::selectionOf)
            // Names and charging sensors follow Home Assistant; whether the history was read stays.
            val refreshed = kept.map { k -> all.firstOrNull { it.entityId == k.entityId }?.let { HomeAssistant.selectionOf(it).copy(backfilled = k.backfilled) } ?: k }
            store.update { it.copy(selections = refreshed + added) }
            HaSync.schedule(context)
            listing = null
            when (val o = HaSync.syncNow(context)) {
                is HaSync.Outcome.Failed -> result = false to o.message
                is HaSync.Outcome.Done -> result = true to "Saved. ${o.devices} ${if (o.devices == 1) "device" else "devices"} read."
                HaSync.Outcome.NotSetUp -> result = true to "Saved. Nothing is shown until you tick a device."
            }
            saving = false
        }
    }

    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Show batteries your Home Assistant knows about, such as a battery doorbell, cameras or sensors. battery-sync talks only to your Home Assistant, and the token stays on this phone.",
                style = BatteryType.bodyLarge, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
        item {
            SourceCard(R.drawable.ic_bs_home, "Connection") {
                OutlinedTextField(
                    value = address, onValueChange = { address = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Address") }, placeholder = { Text("http://homeassistant.local:8123") },
                    supportingText = { Text("Local, Tailscale or Nabu Casa address. Plain http only on your own network.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                if (hasToken && !replacing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Access token saved on this phone", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { replacing = true }) { Text("Replace") }
                    }
                } else {
                    OutlinedTextField(
                        value = token, onValueChange = { token = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Long-lived access token") },
                        supportingText = { Text("In Home Assistant: your profile, Security, Long-lived access tokens, Create token.") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(enabled = !testing, onClick = ::testAndSave) { Text(if (testing) "Testing…" else "Test connection") }
                    if (hasToken && replacing) TextButton(onClick = { replacing = false; token = "" }) { Text("Keep saved token") }
                }
                result?.let { (ok, text) ->
                    Text(text, style = BatteryType.bodyMedium, color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                }
                Text(haStatusLine(config, hasToken), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (config.configured && hasToken) {
            item { GroupLabel("Devices to show") }
            val shown = listing
            if (shown == null) {
                item {
                    SettingsGroup {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (config.selections.isEmpty()) "Nothing is shown until you tick a device."
                                else config.selections.joinToString(", ") { it.name },
                                style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
                            )
                            listError?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.error) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(enabled = !loading, onClick = ::loadDevices) { Text(if (loading) "Loading…" else "Choose devices") }
                                if (config.selections.isNotEmpty()) TextButton(enabled = !saving, onClick = {
                                    scope.launch {
                                        saving = true
                                        result = when (val o = HaSync.syncNow(context)) {
                                            is HaSync.Outcome.Failed -> false to o.message
                                            is HaSync.Outcome.Done -> true to "Synced ${o.devices} ${if (o.devices == 1) "device" else "devices"}."
                                            HaSync.Outcome.NotSetUp -> null
                                        }
                                        saving = false
                                    }
                                }) { Text(if (saving) "Syncing…" else "Sync now") }
                            }
                        }
                    }
                }
            } else {
                if (shown.groups.isEmpty()) item {
                    Text("Home Assistant has no battery sensors with a level.", style = BatteryType.bodyLarge, modifier = Modifier.padding(horizontal = 4.dp))
                }
                shown.groups.forEach { group ->
                    item { Text(group.title, style = BatteryType.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    item {
                        SettingsGroup {
                            group.items.forEachIndexed { i, c ->
                                if (i > 0) RuleDivider()
                                CandidateRow(c, c.entityId in ticked, now) { on -> ticked = if (on) ticked + c.entityId else ticked - c.entityId }
                            }
                        }
                    }
                }
                item {
                    val notes = listOfNotNull(
                        "Areas aren't available from this Home Assistant user, so sensors are listed by name.".takeIf { !shown.grouped && shown.groups.isNotEmpty() },
                        "${shown.lowOnlyCount} low-or-OK battery ${if (shown.lowOnlyCount == 1) "sensor isn't" else "sensors aren't"} listed: they report no level.".takeIf { shown.lowOnlyCount > 0 },
                    )
                    if (notes.isNotEmpty()) Text(notes.joinToString(" "), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        TextButton(onClick = { listing = null; ticked = config.selections.map { it.entityId }.toSet() }) { Text("Cancel") }
                        Button(enabled = !saving, onClick = ::saveDevices) { Text(if (saving) "Saving…" else "Save") }
                    }
                }
            }
        }
        if (config.configured || hasToken) {
            item {
                Text(
                    "Readings keep Home Assistant's own times. battery-sync reads them every 15 minutes and when you open the app; a battery camera that reports rarely shows how old its reading is.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
            item {
                TextButton(onClick = { confirmRemove = true }) { Text("Remove Home Assistant", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove Home Assistant?") },
        text = { Text("Deletes the token, the address and the Home Assistant devices with their history from battery-sync. Nothing changes in Home Assistant.") },
        confirmButton = {
            TextButton(onClick = {
                confirmRemove = false
                scope.launch {
                    HaSync.remove(context)
                    address = ""; token = ""; hasToken = false; replacing = true; listing = null; ticked = emptySet(); result = null
                }
            }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
    )
}

/** One battery sensor in the picker: checkbox, name, level and age, entity id. The whole row toggles. */
@Composable
private fun CandidateRow(c: HomeAssistant.Candidate, checked: Boolean, nowMs: Long, onChange: (Boolean) -> Unit) {
    val detail = listOfNotNull(
        if (c.available && c.level != null) "${c.level}%" else "unavailable",
        c.readingAtMs?.let { "updated ${BudsRow.ago(nowMs - it)}" },
        "reports charging".takeIf { c.chargingEntityId != null },
    ).joinToString(" · ")
    Row(
        Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange).fillMaxWidth().heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, null)
        Column(Modifier.weight(1f)) {
            Text(c.name, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(c.entityId, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The Home Assistant card on the Data source screen: what it is, its state, and the way in. */
@Composable
fun HomeAssistantSourceCard(onOpen: () -> Unit) {
    val context = LocalContext.current
    val config by remember { HaStore.get(context) }.config.collectAsState()
    val hasToken = remember(config) { HaTokenStore(context).hasToken }
    val set = config.configured && hasToken
    SourceCard(R.drawable.ic_bs_home, "Home Assistant") {
        Text("Batteries your Home Assistant knows about, such as a battery doorbell, cameras or sensors. Talks only to your own Home Assistant.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (set) Text(haStatusLine(config, true), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = onOpen) { Text(if (set) "Manage" else "Set up") }
    }
}
