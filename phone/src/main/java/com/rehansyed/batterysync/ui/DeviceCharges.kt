package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceSessions
import com.rehansyed.batterysync.ui.theme.BatteryType

/** Rows of the page's own navigation that a device page offers: the History tab on this device, a session, all of its charges. */
class DeviceNav(
    val onHistory: (deviceId: String) -> Unit = {},
    val onSession: (id: String) -> Unit = {},
    val onAllCharges: (subjectKey: String) -> Unit = {},
)

/** How many charges a device page lists per part. */
private const val RECENT_CHARGES = 3

/**
 * "Charges" on a device page: the last few charges built from the stored readings (a watch's backlog included), with
 * the totals, one block per earbuds part. [key] reloads the list when a new reading arrives.
 */
@Composable
fun DeviceChargesSection(s: BatteryState, nav: DeviceNav, key: Any?) {
    val ctx = LocalContext.current
    val blocks by produceState<List<SubjectCharges>?>(null, s.deviceId, key) {
        value = SessionsData.loadDeviceCharges(ctx, s.deviceId, s.name, s.kind, System.currentTimeMillis(), longWhen = true)
    }
    val list = blocks
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list == null) return@Column
        if (list.all { it.rows.isEmpty() }) {
            InfoCard {
                Text("No charges yet", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("A charge shows up here once the readings this phone stored for ${s.name} show it charging.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        list.forEach { c ->
            if (c.rows.isEmpty()) return@forEach
            if (list.size > 1) Text(c.label, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 4.dp))
            Text(DeviceSessions.totalsText(c.totals) + " in $DEVICE_SESSION_DAYS days", style = BatteryType.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            c.rows.take(RECENT_CHARGES).forEach { ChargeRowCard(it) { nav.onSession(it.openId) } }
            if (c.rows.size > RECENT_CHARGES) TextButton(onClick = { nav.onAllCharges(c.subject.key) }, modifier = Modifier.align(Alignment.End)) {
                Text("All ${c.rows.size} charges ›")
            }
        }
        if (list.none { it.rows.size > RECENT_CHARGES }) TextButton(onClick = { nav.onAllCharges(list.first().subject.key) }, modifier = Modifier.align(Alignment.End)) {
            Text("Charge statistics ›")
        }
    }
}

@Composable
private fun ChargeRowCard(row: SessionRowUi, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClickLabel = "Open charge", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clearAndSetSemantics { contentDescription = "${row.title}, ${row.sub}, ${row.whenText}" },
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_bs_bolt), null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(row.title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(row.sub, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(row.whenText, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
