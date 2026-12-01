package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.BudPart
import com.rehansyed.batterysync.shared.BudsBox
import com.rehansyed.batterysync.shared.BudsRow
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.ReadingSource
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles

@DrawableRes
private fun partIcon(part: BudPart): Int = when (part) {
    BudPart.LEFT -> R.drawable.ic_bs_budl
    BudPart.RIGHT -> R.drawable.ic_bs_budr
    BudPart.CASE -> R.drawable.ic_bs_case
}

/**
 * Earbuds on the Devices list (HANDOVER §3 BudsRow): one card, three boxes in physical order
 * (Left, Case, Right, left to right even in RTL). The boxes stack from font scale 1.7.
 */
@Composable
fun BudsRow(
    state: BatteryState, nowMs: Long, onClick: () -> Unit,
    glyph: com.rehansyed.batterysync.shared.SourceGlyph? = null, extra: List<String> = emptyList(), lastSeenOn: String? = null,
) {
    val model = BudsRow.model(state, nowMs)
    val m = MaterialTheme.colorScheme
    val stacked = LocalDensity.current.fontScale >= 1.7f
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(m.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = model.contentDescription }
            .padding(start = 16.dp, top = 10.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(R.drawable.ic_bs_buds), null, tint = m.onSurface, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(state.name, style = BatteryType.titleMedium, color = m.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (glyph != null) SourceGlyphMark(glyph, m.onSurfaceVariant) else SourceMark(ReadingSource.of(state), m.onSurfaceVariant)
                    Text((listOf(withModel(state, withRate(state, nowMs, budsStatus(state, nowMs, lastSeenOn)))) + extra).joinToString(" · "), style = BatteryType.bodyMedium, color = m.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(painterResource(R.drawable.ic_bs_chevron), null, tint = m.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (stacked) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                model.boxes.forEach { BudsBoxView(it, Modifier.fillMaxWidth()) }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                model.boxes.forEach { BudsBoxView(it, Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * "Connected · Bluetooth level only"; with the link down "In case · updated 8 min ago" or
 * "Nearby · not connected · updated 8 min ago" while a Fast Pair reading is fresh, else "Not connected · 2 h ago".
 */
internal fun budsStatus(s: BatteryState, nowMs: Long, lastSeenOn: String? = null): String {
    val head = com.rehansyed.batterysync.shared.DeviceStatusText.head(s, nowMs, lastSeenOn) ?: return "Connected · Bluetooth level only"
    return if (DisplayRules.linkless(s) && !DisplayRules.isStale(s, nowMs)) head else "$head · Bluetooth level only"
}

@Composable
private fun BudsBoxView(box: BudsBox, modifier: Modifier) {
    val roles = LocalBatteryColors.current.roles(box.family)
    FillBox(box.level ?: 0, roles, RoundedCornerShape(14.dp), modifier, stripes = box.stripes) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(partIcon(box.part)), null, tint = roles.content, modifier = Modifier.size(18.dp))
                Text(box.label, style = BatteryType.bodyMedium.copy(fontSize = 13.sp), color = roles.content,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                val badge = com.rehansyed.batterysync.shared.StateBadges.of(box.charging, box.full, box.low)?.let { badgeRes(it) }
                if (badge != null) Icon(painterResource(badge), null, tint = roles.content, modifier = Modifier.size(18.dp))
            }
            if (box.level != null) Text(box.valueText, style = BatteryType.titleMedium.copy(fontSize = 20.sp), color = roles.content)
            else Text(box.valueText, style = BatteryType.bodyMedium.copy(fontSize = 12.sp), color = roles.content)
        }
    }
}

/** A row of the Devices list: earbuds with part levels get the [BudsRow], every other device a [DevicePill]. */
@Composable
fun DeviceListRow(
    state: BatteryState, nowMs: Long, onClick: () -> Unit,
    glyph: com.rehansyed.batterysync.shared.SourceGlyph? = null, extra: List<String> = emptyList(), lastSeenOn: String? = null,
) {
    if (state.kind == com.rehansyed.batterysync.shared.DeviceKind.EARBUDS && BudsRow.hasPartData(state)) BudsRow(state, nowMs, onClick, glyph, extra, lastSeenOn)
    else DevicePill(state, nowMs, onClick, glyph, extra, lastSeenOn)
}
