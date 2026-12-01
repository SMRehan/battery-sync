package com.rehansyed.batterysync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceIcon
import com.rehansyed.batterysync.shared.DeviceLinks
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.launch

/** A row of a group told apart from its twin: the last two bytes of a Bluetooth address ("…:AB"), else where it comes from. */
internal fun rowTag(s: BatteryState): String {
    val addr = MacMerge.normalizeAddress(s.deviceId)
    return when {
        addr != null -> "…" + addr.takeLast(5)
        s.deviceId.startsWith(MacMerge.NO_ADDRESS_PREFIX) -> "no address"
        s.deviceId.startsWith("ha:") -> "Home Assistant"
        else -> "other source"
    }
}

/**
 * "Looks like the same device": the pairs [DeviceLinks.suggestions] found that include this device's group, each with Link and "Not the same".
 * Nothing is linked until the user taps Link.
 */
@Composable
internal fun LinkSuggestionCards(deviceId: String) {
    val context = LocalContext.current
    val repo = remember { Repository.get(context) }
    val scope = rememberCoroutineScope()
    val suggestions by repo.suggestions.collectAsState(emptyList())
    val links by repo.links.collectAsState(emptyMap())
    val raw by repo.rawDevices.collectAsState(emptyList())
    val mine = DeviceLinks.membersOf(deviceId, links)
    suggestions.filter { it.a in mine || it.b in mine }.take(1).forEach { sug ->
        val otherId = if (sug.a in mine) sug.b else sug.a
        val other = raw.firstOrNull { it.deviceId == otherId } ?: return@forEach
        InfoCard {
            Text("Looks like the same device", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("${other.name} (${rowTag(other)}) has the same name. ${sug.reason} Link them to show one device with the freshest reading.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { repo.linkDevices(otherId, deviceId) } }) { Text("Link") }
                OutlinedButton(onClick = { scope.launch { repo.dismissSuggestion(sug) } }) { Text("Not the same") }
            }
        }
    }
}

/**
 * The device's icon and its links, in one card: the picked icon with Change, then the rows linked to this device (each with Unlink) and
 * "Link to another device". Links make several rows one device everywhere; the icon is the same everywhere too.
 */
@Composable
internal fun DeviceIdentityCard(deviceId: String, s: BatteryState) {
    val context = LocalContext.current
    val repo = remember { Repository.get(context) }
    val scope = rememberCoroutineScope()
    val links by repo.links.collectAsState(emptyMap())
    val raw by repo.rawDevices.collectAsState(emptyList())
    var iconSheet by remember { mutableStateOf(false) }
    var linkSheet by remember { mutableStateOf(false) }
    val icon = DeviceIcon.resolve(s)
    val members = DeviceLinks.membersOf(deviceId, links).mapNotNull { id -> raw.firstOrNull { it.deviceId == id } }
    val linkable = MacMerge.isMergeCandidate(s)
    InfoCard {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(iconRes(icon)), null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text("Icon", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(if (DeviceIcon.overrides(s) != null) icon.label else "${icon.label} (from its type)",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = { iconSheet = true }) { Text("Change") }
        }
        Text("Used everywhere this device shows: the list, widgets, notification, watch and Mac.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (linkable) {
            Text("Linked devices", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 8.dp))
            if (members.size > 1) {
                Text("One device, shown with the freshest reading of these.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                members.forEach { m ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(rowTag(m) + if (m.deviceId == deviceId) " · main row" else "", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (m.deviceId != deviceId) TextButton(onClick = { scope.launch { repo.unlinkDevice(m.deviceId) } }) { Text("Unlink") }
                    }
                }
            } else {
                Text("The same device seen twice (a mouse that switches between computers, a keyboard read two ways)? Link the rows to show one.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = { linkSheet = true }) { Text("Link to another device") }
        }
    }
    if (iconSheet) IconPickerSheet(
        current = icon,
        onPick = { pick -> scope.launch { repo.setIcon(deviceId, DeviceIcon.keyToStore(pick, s.kind)) }; iconSheet = false },
        onDismiss = { iconSheet = false },
    )
    if (linkSheet) {
        val mine = DeviceLinks.membersOf(deviceId, links)
        val candidates = raw.filter { MacMerge.isMergeCandidate(it) && it.deviceId !in mine }.sortedBy { it.name.lowercase() }
        LinkPickerSheet(
            name = s.name, candidates = candidates,
            onPick = { other -> scope.launch { repo.linkDevices(other.deviceId, deviceId) }; linkSheet = false },
            onDismiss = { linkSheet = false },
        )
    }
}

/** The icons to choose from, four to a row, each a 48dp-plus target with its name; the chosen one has a border and is announced as selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IconPickerSheet(current: DeviceIcon, onPick: (DeviceIcon) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Choose an icon", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 8.dp))
            Text("It replaces the type's icon on every surface.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            DeviceIcon.choices.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { icon ->
                        val chosen = icon == current
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            border = if (chosen) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                            modifier = Modifier.weight(1f).heightIn(min = 84.dp)
                                .selectable(selected = chosen, role = Role.RadioButton) { onPick(icon) }
                                .semantics { contentDescription = icon.label; selected = chosen },
                        ) {
                            Column(Modifier.padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(painterResource(iconRes(icon)), null, tint = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
                                Text(icon.label, style = BatteryType.labelMedium, color = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The other devices of the list to link to; tapping one links it ("Link to another device"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkPickerSheet(name: String, candidates: List<BatteryState>, onPick: (BatteryState) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Link to $name", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text("Pick the row that is the same device. They then show as one, with the freshest reading.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            if (candidates.isEmpty()) Text("No other device to link to.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            candidates.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onPick(c) }
                        .semantics(mergeDescendants = true) { contentDescription = "${c.name}, ${rowTag(c)}, ${c.level}%" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(painterResource(iconRes(DeviceIcon.resolve(c))), null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(rowTag(c), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${c.level}%", style = BatteryType.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
                }
            }
        }
    }
}
