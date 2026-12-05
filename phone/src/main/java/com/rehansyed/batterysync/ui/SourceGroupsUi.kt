package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.ha.HaStore
import com.rehansyed.batterysync.mac.MacSync
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.SourceGlyph
import com.rehansyed.batterysync.shared.SourceGroups
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.DeviceRowShape
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles

/** The data-path drawable of [glyph] (`ic_src_<key>`: HANDOVER "Data path glyphs and legend"). */
@DrawableRes
internal fun sourceGlyphRes(glyph: SourceGlyph): Int = when (glyph) {
    SourceGlyph.SYNC -> R.drawable.ic_src_sync
    SourceGlyph.BLUETOOTH -> R.drawable.ic_src_bluetooth
    SourceGlyph.LAPTOP -> R.drawable.ic_src_laptop
    SourceGlyph.DESKTOP -> R.drawable.ic_src_desktop
    SourceGlyph.HOME -> R.drawable.ic_src_home
    SourceGlyph.PHONE -> R.drawable.ic_src_phone
}

/** A source glyph before a text. Decorative: the row's description spells the path out ("via MacBook Pro"). */
@Composable
fun SourceGlyphMark(glyph: SourceGlyph, tint: Color, size: Int = 14, modifier: Modifier = Modifier) {
    Icon(painterResource(sourceGlyphRes(glyph)), contentDescription = null, tint = tint, modifier = modifier.size(size.dp))
}

/**
 * The Devices list grouped by source ([SourceGroups]): the visible devices, each paired Mac's own state (name, last sync, desktop or
 * laptop) and Home Assistant's. Recomputed when any of them changes or the clock ticks.
 */
@Composable
internal fun rememberSourceGroups(devices: List<BatteryState>, now: Long): List<SourceGroups.Group> {
    val context = LocalContext.current
    val macStatus by remember { MacSync.get(context).status }.collectAsState()
    val haConfig by remember { HaStore.get(context).config }.collectAsState()
    return remember(devices, now / 30_000L, macStatus, haConfig) {
        val macs = macStatus.macs.map { SourceGroups.MacHead(it.macId ?: it.slot, it.name, it.desktop == true, it.lastSyncMs.takeIf { t -> t > 0 }) }
        val ha = if (haConfig.configured) SourceGroups.HaHead(haConfig.lastError == null, haConfig.lastOkMs.takeIf { it > 0 }) else null
        SourceGroups.group(devices, now, macs, ha)
    }
}

/**
 * A group's header: source glyph, name, freshness at the end (in the error colour while Home Assistant is unreachable) and a chevron
 * when it opens a page. [onInfo] adds the "Where readings come from" button.
 */
@Composable
fun SourceGroupHeader(group: SourceGroups.Group, onClick: (() -> Unit)?, onInfo: (() -> Unit)? = null) {
    val m = MaterialTheme.colorScheme
    val detailColor = if (group.error) m.error else m.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "${group.title}, ${group.detail}" }
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SourceGlyphMark(group.glyph, m.onSurfaceVariant, 16)
        Text(group.title, style = BatteryType.titleMedium, color = m.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            group.detail, style = BatteryType.bodyMedium, color = detailColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
        if (onInfo != null) IconButton(onClick = onInfo) {
            Icon(painterResource(R.drawable.ic_bs_info), contentDescription = "Where readings come from", tint = m.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        if (onClick != null) Icon(painterResource(R.drawable.ic_bs_chevron), null, tint = m.onSurfaceVariant, modifier = Modifier.size(24.dp))
    }
}

/**
 * One row of a group. A device or a Mac that reports a battery is the usual device row with its source glyph; a Mac without a battery
 * is a row with an empty fill; a nested row is indented 28dp with a 2dp guide line that joins it to the Mac above ([lastNested]
 * ends the line at the row's middle).
 */
@Composable
fun SourceGroupRow(row: SourceGroups.Row, now: Long, lastNested: Boolean, onOpen: (BatteryState) -> Unit) {
    val guide = MaterialTheme.colorScheme.outlineVariant
    val modifier = if (!row.nested) Modifier else Modifier.padding(start = 28.dp).drawBehind {
        val x = -14.dp.toPx()
        // The 6dp gap between rows is part of the line, so the nested rows read as one branch.
        val gap = 6.dp.toPx()
        drawLine(guide, Offset(x, -gap), Offset(x, if (lastNested) size.height / 2f else size.height + gap), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Butt)
        drawLine(guide, Offset(x, size.height / 2f), Offset(-2.dp.toPx(), size.height / 2f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Butt)
    }
    Column(modifier) {
        val state = row.state
        if (state == null) MacNoBatteryRow(row)
        else {
            val extra = listOfNotNull(row.sourceLine, row.note, row.asOfText)
            DeviceListRow(state, now, { onOpen(state) }, row.glyph, extra, row.lastSeenOn)
        }
    }
}

/** A Mac that reports no battery (Mac mini): the empty fill of a direct-level row (the Mac itself), its name and "No battery · reports 2 devices". */
@Composable
private fun MacNoBatteryRow(row: SourceGroups.Row) {
    val roles = LocalBatteryColors.current.roles(DisplayRules.Family.DIRECT)
    val title = row.title ?: "Mac"
    FillBox(
        0, roles, DeviceRowShape,
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clearAndSetSemantics { contentDescription = "$title, ${row.emptyText}" },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(painterResource(R.drawable.ic_src_desktop), null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SourceGlyphMark(row.glyph, MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
                    Text(row.emptyText.orEmpty(), style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
