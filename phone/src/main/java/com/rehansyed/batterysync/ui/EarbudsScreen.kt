package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.DeviceSettings
import com.rehansyed.batterysync.shared.AccessoryHealth
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.BudPart
import com.rehansyed.batterysync.shared.ConnectionLevel
import com.rehansyed.batterysync.shared.BudsPartFill
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.BudsText
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.DeviceRowShape
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import kotlinx.coroutines.launch

/** One part of the earbuds (left, right, both, case) as a fill pill; [detail] is a second line ("2h ago, last 64%"). */
internal data class Part(val label: String, val level: Int?, val icon: Int, val detail: String? = null, val charge: ChargeDisplay.Kind = ChargeDisplay.Kind.NOT_CHARGING) {
    /** The fill is the charging stripes; the same decision as the words ([ChargeDisplay]). */
    val stripes: Boolean get() = ChargeDisplay.stripes(charge)
}

/**
 * Left and right merge into one pill (the lower level) by the Pixel rule in [DisplayRules.mergeBuds].
 * With one bud known, or once a bud was seen before, both sides show so left and right stay
 * symmetric; a bud with no level reads "Not seen" and, if it was seen before, says when and at
 * what level. A charging flag without a level is ignored.
 */
internal fun budParts(s: BatteryState, now: Long): List<Part> {
    val l = BudsText.level(s, BudPart.LEFT)
    val r = BudsText.level(s, BudPart.RIGHT)
    val parts = mutableListOf<Part>()
    if (l != null && r != null) {
        // Each bud's own charging flag (not the device's, which is unknown for Fast Pair readings) decides the merge and the stripes.
        if (DisplayRules.mergeBuds(l, r, BudsPartFill.charging(s, BudPart.LEFT, now), BudsPartFill.charging(s, BudPart.RIGHT, now))) {
            parts += Part("Earbuds", minOf(l, r), R.drawable.ic_bs_buds, charge = BudsPartFill.mergedDisplay(s, minOf(l, r), now))
        } else {
            parts += Part("Left", l, R.drawable.ic_bs_budl, charge = BudsPartFill.display(s, BudPart.LEFT, now))
            parts += Part("Right", r, R.drawable.ic_bs_budr, charge = BudsPartFill.display(s, BudPart.RIGHT, now))
        }
    } else if (BudsText.hasBudHistory(s)) {
        parts += Part("Left", l, R.drawable.ic_bs_budl, if (l == null) BudsText.lastSeenDetail(s, BudPart.LEFT, now) else null, BudsPartFill.display(s, BudPart.LEFT, now))
        parts += Part("Right", r, R.drawable.ic_bs_budr, if (r == null) BudsText.lastSeenDetail(s, BudPart.RIGHT, now) else null, BudsPartFill.display(s, BudPart.RIGHT, now))
    }
    BudsText.level(s, BudPart.CASE)?.let { parts += Part("Case", it, R.drawable.ic_bs_case, charge = BudsPartFill.display(s, BudPart.CASE, now)) }
    return parts
}

@Composable
private fun PartPill(p: Part, s: BatteryState, now: Long) {
    val level = p.level
    val family = DisplayRules.family(s.copy(level = level ?: s.level), now.takeIf { level != null } ?: Long.MAX_VALUE)
    // A charging part is never "low", as in the Devices row.
    val roles = LocalBatteryColors.current.roles(if (p.stripes && family == DisplayRules.Family.LOW) DisplayRules.Family.of(ConnectionLevel.of(s)) else family)
    FillBox(level ?: 0, roles, DeviceRowShape, Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .clearAndSetSemantics { contentDescription = if (level != null) "${p.label} $level%" + ChargeDisplay.spoken(p.charge) else "${p.label}, not seen" + (p.detail?.let { ", $it" } ?: "") },
        stripes = p.stripes) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(p.icon), null, tint = roles.content)
            Column(Modifier.weight(1f)) {
                Text(p.label, style = BatteryType.titleMedium, color = roles.content)
                // The words come from the same decision as the stripes: "Charging", or "Full · on charger" on a flat fill.
                (p.detail ?: ChargeDisplay.text(p.charge))?.let { Text(it, style = BatteryType.bodyMedium, color = roles.content) }
            }
            Text(BudsText.sideValue(level), style = BatteryType.titleMedium, color = roles.content)
        }
    }
}

/** Earbuds: left, right and case, health against rated life, what is coming up, settings. */
@Composable
fun EarbudsScreen(vm: AppViewModel, deviceId: String, onBack: () -> Unit, nav: DeviceNav = DeviceNav()) {
    RefreshOnOpen()
    val devices by vm.devices.collectAsState()
    val now by vm.now.collectAsState()
    val entity by rememberDeviceEntity(deviceId)
    val s = devices.firstOrNull { it.deviceId == deviceId } ?: return
    val points by rememberLevelPoints(deviceId, s.timestampMs)
    val week by vm.readings(deviceId, remember { System.currentTimeMillis() - 7 * 24 * 3_600_000L }).collectAsState(emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    val parts = budParts(s, now)
    // The user's value, else the model's built-in spec.
    val rated = remember(s.name, s.model, entity?.ratedHours) { com.rehansyed.batterysync.shared.RatedLifeTable.resolve(com.rehansyed.batterysync.shared.DeviceNaming.ratedLifeName(s.name, s.model), entity?.ratedHours) }
    // Battery per earbud in mAh: the user's value, else the maker's (Galaxy Buds+: 85 mAh).
    val design = remember(s.name, s.model, entity?.designCapacityMah) {
        com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.resolve(com.rehansyed.batterysync.shared.SpecQuery.of(s), null, entity?.designCapacityMah).mah.value
    }
    // Placeholder until the prediction track record exists: "Learning: N more days".
    val daysSeen = points.firstOrNull()?.let { ((now - it.timestampMs) / (24 * 3_600_000L)).toInt() } ?: 0
    val learning = "Learning: ${(7 - daysSeen).coerceAtLeast(1)} more days"

    LazyColumn(contentPadding = deviceScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { DeviceHero(s, now) }
        item { DeviceSourceNotes(s) }
        item { LinkSuggestionCards(deviceId) }
        if (parts.isNotEmpty()) items(parts.size) { PartPill(parts[it], s, now) }
        item { DeviceHistoryCard(deviceId, s.name) { nav.onHistory(deviceId) } }
        item { DeviceSection("Charges") }
        item { DeviceChargesSection(s, nav, s.timestampMs) }
        item { DeviceSection("Coming up") }
        item { PredictionRow(R.drawable.ic_bs_clock, s.nextPrediction ?: "No prediction yet", null, learning) }
        item { DeviceSection("Health") }
        item {
            val source = when (rated.source) {
                com.rehansyed.batterysync.shared.RatedSource.SPEC -> "From the maker's spec" + (rated.model?.let { " ($it)" } ?: "")
                com.rehansyed.batterysync.shared.RatedSource.USER -> "Your value"
                else -> null
            }
            AccessoryHealthCard(points, rated.earbudHours, design, source) { sheet = true }
        }
        item { CycleChart(remember(points) { AccessoryHealth().cycles(points) }, rated.earbudHours, "Listening time per full charge") }
        item { BudsPartHealthSection(vm, deviceId, com.rehansyed.batterysync.shared.DeviceNaming.ratedLifeName(s.name, s.model), entity?.ratedHours) { sheet = true } }
        item { DeviceSection("Last 7 days") }
        item { WeekLows(week) }
        item { DeviceSection("Icon and linked devices") }
        item { DeviceIdentityCard(deviceId, s) }
        item { DeviceSection("On this phone") }
        item { DeviceSettingsGroup(deviceId, entity, s.kind, week.lastOrNull()?.source, showTypeAndSource = true, onHidden = onBack) }
        item { DeviceSection("Where these numbers come from") }
        item {
            Text("Left, right and case levels come from the buds' Fast Pair broadcasts, so they can lag a few minutes.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (sheet) RatedLifeSheet(
        deviceName = s.name, ratedHours = rated.earbudHours, specHours = rated.specEarbudHours, specSuffix = ", with noise cancelling on", designMah = design,
        onSave = { hours, mah ->
            scope.launch {
                // Saving the spec's own figure keeps following the spec instead of storing it as the user's value.
                DeviceSettings.get(context).setRatedHours(deviceId, hours.takeIf { it != rated.specEarbudHours })
                DeviceSettings.get(context).setDesignCapacityMah(deviceId, mah)
            }
            sheet = false
        },
        onDismiss = { sheet = false },
    )
}
