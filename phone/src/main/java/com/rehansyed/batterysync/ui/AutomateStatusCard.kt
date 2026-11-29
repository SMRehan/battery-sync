package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.AutomateState
import com.rehansyed.batterysync.shared.AutomateStatus
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles

/** A card on the Data source screen: icon and title, then the source's own content. */
@Composable
fun SourceCard(@DrawableRes icon: Int, title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurface)
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        content()
    }
}

/**
 * The state strip of the Automate card (HANDOVER §4): radius 16, padding 12/14, icon 18, headline in
 * `labelLarge`, detail below. Colour by state: connected = primary container, checking and not set up =
 * neutral, privileged off and quiet = the stale family, wrong token and permission missing = error.
 */
@Composable
fun AutomateStateStrip(status: AutomateStatus, detail: String, lastGood: String? = null) {
    val m = MaterialTheme.colorScheme
    val stale = LocalBatteryColors.current.roles(DisplayRules.Family.STALE)
    @DrawableRes val icon: Int
    val container: Color
    val content: Color
    when (status.state) {
        AutomateState.CONNECTED -> { icon = R.drawable.ic_bs_check; container = m.primaryContainer; content = m.onPrimaryContainer }
        AutomateState.CHECKING -> { icon = R.drawable.ic_bs_refresh; container = m.surfaceContainerHighest; content = m.onSurface }
        AutomateState.PRIVILEGED_OFF, AutomateState.QUIET -> { icon = R.drawable.ic_bs_clock; container = stale.track; content = stale.content }
        AutomateState.WRONG_TOKEN, AutomateState.PERMISSION_MISSING -> { icon = R.drawable.ic_bs_key; container = m.errorContainer; content = m.onErrorContainer }
        AutomateState.NOT_SET_UP -> { icon = R.drawable.ic_bs_info; container = m.surfaceContainerHighest; content = m.onSurface }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(container)
            .padding(horizontal = 14.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(AutomateStatus.headline(status), style = BatteryType.labelLarge, color = content)
            Text(detail, style = BatteryType.bodyMedium, color = content)
            lastGood?.let { Text(it, style = BatteryType.bodyMedium, color = content) }
        }
    }
}

/** Two columns of label and value; one column from font scale 1.7. */
@Composable
private fun FactsGrid(facts: List<Pair<String, String>>) {
    val single = LocalDensity.current.fontScale >= 1.7f
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        facts.chunked(if (single) 1 else 2).forEach { rowFacts ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                rowFacts.forEach { (k, v) ->
                    Column(Modifier.weight(1f)) {
                        Text(k, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (rowFacts.size == 1 && !single) Column(Modifier.weight(1f)) {}
            }
        }
    }
}

/** What the Automate card needs from the screen. */
class AutomateCardActions(
    val onOpenAutomate: () -> Unit,
    val onSendNow: () -> Unit,
    val onCopyToken: () -> Unit,
    val onNewToken: () -> Unit,
    val onGetFlow: () -> Unit,
    val onHowItWorks: () -> Unit,
)

/**
 * "Privileged: Automate" card: title row, state strip, then by state either the intro and the
 * Get the flow / How it works buttons (not set up) or the facts, the token and Open Automate with Send now / Copy token.
 */
@Composable
fun AutomateCard(
    status: AutomateStatus, detail: String, lastGood: String?, facts: List<Pair<String, String>>,
    token: String, actions: AutomateCardActions,
) {
    SourceCard(R.drawable.ic_bs_shield, "Privileged: Automate") {
        AutomateStateStrip(status, detail, lastGood)
        if (status.state == AutomateState.NOT_SET_UP) {
            Text(
                "An Automate flow re-grants access and sends what the grant alone can't read: full capacity from the kernel and per-bud levels. Every 15 min and when you open the app.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = actions.onGetFlow) { Text("Get the flow") }
                TextButton(onClick = actions.onHowItWorks) { Text("How it works") }
            }
        } else {
            FactsGrid(facts)
            val wrong = status.state == AutomateState.WRONG_TOKEN
            var confirmReplace by remember { mutableStateOf(false) }
            if (confirmReplace) AlertDialog(
                onDismissRequest = { confirmReplace = false },
                title = { Text("Replace the token?") },
                text = { Text("The Automate flow stops working until you paste the new one into it.") },
                confirmButton = { TextButton(onClick = { confirmReplace = false; actions.onNewToken() }) { Text("Replace") } },
                dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("Cancel") } },
            )
            OutlinedTextField(
                value = token, onValueChange = {}, readOnly = true, singleLine = true, isError = wrong,
                modifier = Modifier.fillMaxWidth(), label = { Text("Token for this phone") },
                textStyle = BatteryType.titleMedium,
                trailingIcon = {
                    Row {
                        IconButton(onClick = actions.onCopyToken) { Icon(painterResource(R.drawable.ic_bs_copy), "Copy token") }
                        IconButton(onClick = { if (AutomateStatus.needsConfirm(status)) confirmReplace = true else actions.onNewToken() }) { Icon(painterResource(R.drawable.ic_bs_refresh), "Make a new token") }
                    }
                },
                supportingText = { Text("Paste it into the flow's first block. A new token stops the old flow.") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = actions.onOpenAutomate) {
                    Icon(painterResource(R.drawable.ic_bs_external), null, modifier = Modifier.size(18.dp))
                    Text("Open Automate", modifier = Modifier.padding(start = 8.dp))
                }
                if (wrong) TextButton(onClick = actions.onCopyToken) { Text("Copy token") }
                else TextButton(onClick = actions.onSendNow) { Text("Send now") }
            }
        }
    }
}
