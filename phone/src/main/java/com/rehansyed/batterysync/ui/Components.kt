package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.R
import androidx.compose.ui.platform.LocalContext
import com.rehansyed.batterysync.data.LastHealth
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeHold
import com.rehansyed.batterysync.shared.BudsText
import com.rehansyed.batterysync.shared.ChargingFill
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.ui.theme.BatteryMotion
import com.rehansyed.batterysync.ui.theme.BatteryRoles
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.DeviceCardShape
import com.rehansyed.batterysync.ui.theme.DeviceRowShape
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles

@DrawableRes
fun iconFor(kind: DeviceKind, connected: Boolean = true): Int = when (kind) {
    DeviceKind.PHONE -> if (connected) R.drawable.ic_bs_phone else R.drawable.ic_bs_phoneoff
    DeviceKind.WATCH -> if (connected) R.drawable.ic_bs_watch else R.drawable.ic_bs_watchoff
    DeviceKind.EARBUDS -> R.drawable.ic_bs_buds
    DeviceKind.HEADPHONES -> R.drawable.ic_bs_headphones
    DeviceKind.SPEAKER -> R.drawable.ic_bs_speaker
    DeviceKind.CAR -> R.drawable.ic_bs_car
    DeviceKind.CONTROLLER -> R.drawable.ic_bs_controller
    DeviceKind.STYLUS -> R.drawable.ic_bs_stylus
    DeviceKind.OTHER -> R.drawable.ic_bs_bluetooth
    DeviceKind.LAPTOP -> R.drawable.ic_bs_laptop
    DeviceKind.KEYBOARD -> R.drawable.ic_bs_keyboard
    DeviceKind.MOUSE -> R.drawable.ic_bs_mouse
}

/** Device icon with its state badge (DESIGN.md "State lives in the icon"). */
@Composable
fun StateIcon(state: BatteryState, nowMs: Long, tint: Color, surface: Color, size: Int = 24) {
    val stale = DisplayRules.isStale(state, nowMs)
    val charge = com.rehansyed.batterysync.shared.StateBadges.forCharge(com.rehansyed.batterysync.shared.ChargeDisplay.of(state, nowMs))
    val badge = when {
        // Charging draws the bolt, full on the charger the plug mark (never a bolt at 100 %).
        charge != null -> badgeRes(charge)
        !stale && state.level <= DisplayRules.DEFAULT_LOW_LEVEL -> R.drawable.ic_bs_low
        stale && state.kind != DeviceKind.PHONE && state.kind != DeviceKind.WATCH -> R.drawable.ic_bs_unlinked
        else -> null
    }
    Box(Modifier.size(size.dp)) {
        val icon = pickedIconRes(state)
            ?: if (state.kind == DeviceKind.OTHER && com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(state.deviceId)) R.drawable.ic_bs_home else iconFor(state.kind, !stale)
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(size.dp))
        if (badge != null) {
            val b = (size * 0.58f).dp
            Box(
                Modifier.align(Alignment.BottomEnd).size(b + 2.dp).clip(CircleShape).background(surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(badge), contentDescription = null, tint = tint, modifier = Modifier.size(b))
            }
        }
    }
}

/**
 * A container that fills from the start edge to [level] (DESIGN.md "The idea"). With [stripes]
 * (the level is rising on a live reading, see [ChargingFill.shows]) the fill is the device's
 * 45° charging stripes, clipped the same way and drifting slowly unless motion is reduced.
 */
@Composable
fun FillBox(
    level: Int, roles: BatteryRoles, shape: Shape, modifier: Modifier = Modifier, stripes: Boolean = false,
    content: @Composable () -> Unit,
) {
    val fraction by animateFloatAsState(level.coerceIn(0, 100) / 100f, BatteryMotion.levelChange(), label = "fill")
    val brush = rememberStripeBrush(stripes, roles.chargeFill, roles.chargeStripe)
    val drift = rememberStripeDrift(brush != null)
    Box(
        modifier.clip(shape).background(roles.track).drawBehind {
            // Straight cut from the start edge; the start edge is the right in RTL.
            val w = size.width * fraction
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
            if (brush == null) {
                drawRect(roles.fill, topLeft = Offset(x, 0f), size = Size(w, size.height))
            } else {
                // The pattern is anchored to the canvas, so slide the canvas and over-draw inside the clip.
                val tile = ChargingFill.tilePx(density).toFloat()
                clipRect(x, 0f, x + w, size.height) {
                    translate(left = drift.value) {
                        drawRect(brush, topLeft = Offset(x - tile, 0f), size = Size(w + 2 * tile, size.height))
                    }
                }
            }
        },
    ) { content() }
}

/** "full ~17:35" / "full in ~40 min" while the phone charges and an estimate exists; null while holding, at 100% or without one. */
fun fullPhrase(s: BatteryState, nowMs: Long): String? {
    val at = s.fullAtMs?.takeIf { s.chargeState == com.rehansyed.batterysync.shared.ChargeState.CHARGING && s.level < 100 } ?: return null
    return com.rehansyed.batterysync.shared.ChargeEta.fullText(at, nowMs, s.fullApprox, com.rehansyed.batterysync.shared.UsualTimes::clock, capital = false)
}

fun statusLine(s: BatteryState, nowMs: Long, lastSeenOn: String? = null): String {
    // Home Assistant devices have no link of their own: only the age of Home Assistant's reading.
    if (com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(s.deviceId)) return com.rehansyed.batterysync.shared.DeviceStatusText.homeAssistant(s, nowMs)
    val parts = mutableListOf<String>()
    val head = com.rehansyed.batterysync.shared.DeviceStatusText.head(s, nowMs, lastSeenOn)
    when {
        head != null -> parts += head
        // One decision for this text and the fill ([ChargeDisplay]): "Full · on charger" at 100 %, "Charging" below it.
        ChargeDisplay.of(s, nowMs) != ChargeDisplay.Kind.NOT_CHARGING -> {
            parts += ChargeDisplay.text(ChargeDisplay.of(s, nowMs))!!
            fullPhrase(s, nowMs)?.let { parts += it }
        }
        ChargeHold.holding(s.chargeState) -> parts += ChargeHold.statusLine(s.level)
        !DisplayRules.isStale(s, nowMs) && s.level <= DisplayRules.DEFAULT_LOW_LEVEL -> parts += "Low"
    }
    // A level Home Assistant supplied: "checked" apart from "unchanged since" (see HaFill.text).
    if (head == null && s.haCheckedAtMs != null && s.valueSources?.get("level") == com.rehansyed.batterysync.shared.HaFill.SOURCE) {
        parts += com.rehansyed.batterysync.shared.HaFill.text(s.readingAtMs ?: s.timestampMs, s.haCheckedAtMs, nowMs)
    } else if (head == null && DisplayRules.showsAge(s, nowMs)) parts += "${DisplayRules.shortAge(DisplayRules.ageMs(s, nowMs))} ago"
    BudsText.line(s)?.let { parts += it }
    if (parts.isEmpty()) parts += if (s.kind == DeviceKind.PHONE && s.chargeState.name == "DISCHARGING") "On battery" else "Connected"
    return parts.joinToString(" · ")
}

/**
 * [line] with the device's rate after it: "Connected · ≈ −3 %/h", "Charging · +7.2 W". The phone has its own current tiles, so it is left out.
 * Nothing is added without a rate ([com.rehansyed.batterysync.shared.RateText]).
 */
@Composable
fun withRate(s: BatteryState, nowMs: Long, line: String): String {
    if (s.kind == DeviceKind.PHONE) return line
    val rate = com.rehansyed.batterysync.shared.RateText.of(s, com.rehansyed.batterysync.data.rememberRateUnits(), nowMs) ?: return line
    return if (line.isEmpty()) rate else "$line · $rate"
}

/** The model ("Pixel Buds Pro 2") ahead of a status line, when the title is the owner's alias; just the line otherwise. */
fun withModel(s: BatteryState, line: String): String =
    listOfNotNull(com.rehansyed.batterysync.shared.DeviceNaming.modelLine(s.name, s.model), line.takeIf { it.isNotEmpty() }).joinToString(" · ")

/**
 * A device row. On the grouped Devices list [glyph] is the row's source glyph (sync, Bluetooth, laptop, desktop, home) and [extra] the
 * source facts after the status line: "via MacBook Pro", "also seen by Mac mini", "as of 18:10".
 */
@Composable
fun DevicePill(
    state: BatteryState, nowMs: Long, onClick: () -> Unit,
    glyph: com.rehansyed.batterysync.shared.SourceGlyph? = null, extra: List<String> = emptyList(), lastSeenOn: String? = null,
) {
    val family = DisplayRules.family(state, nowMs)
    val roles = LocalBatteryColors.current.roles(family)
    val line = withModel(state, withRate(state, nowMs, listOfNotNull(statusLine(state, nowMs, lastSeenOn), macRowFacts(state)).joinToString(" · ")))
        .let { base -> (listOf(base).filter { it.isNotEmpty() } + extra).joinToString(" · ") }
    FillBox(
        state.level, roles, DeviceRowShape,
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick)
            .clearAndSetSemantics { contentDescription = "${state.name}, ${state.level}%, $line" },
        stripes = ChargingFill.shows(state, nowMs),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StateIcon(state, nowMs, roles.content, roles.track)
            Column(Modifier.weight(1f)) {
                Text(state.name, style = BatteryType.titleMedium, color = roles.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (glyph != null) SourceGlyphMark(glyph, roles.content, modifier = Modifier.padding(top = 3.dp))
                    else SourceMark(com.rehansyed.batterysync.shared.ReadingSource.of(state), roles.content, modifier = Modifier.padding(top = 3.dp))
                    Text(line, style = BatteryType.bodyMedium, color = roles.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("${state.level}%", style = BatteryType.titleMedium.copy(fontSize = 20.sp), color = roles.content)
        }
    }
}

@Composable
fun PhoneCard(state: BatteryState, nowMs: Long, onClick: () -> Unit) {
    val roles = LocalBatteryColors.current.roles(DisplayRules.family(state, nowMs))
    FillBox(
        state.level, roles, DeviceCardShape,
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .semantics { contentDescription = "${state.name}, ${state.level}%, ${statusLine(state, nowMs)}" },
        stripes = ChargingFill.shows(state, nowMs),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StateIcon(state, nowMs, roles.content, roles.track)
                Text(state.name, style = BatteryType.titleMedium, color = roles.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${state.level}%", style = BatteryType.numeralLarge, color = roles.content, modifier = Modifier.padding(top = 8.dp))
            Text(statusLine(state, nowMs), style = BatteryType.bodyMedium, color = roles.content)
            val all by rememberPredictions()
            // Plugged in and holding: no charging prediction, the status line already says "Holding at N%".
            if (ChargeHold.showsChargingPrediction(state.chargeState)) {
                // The status line already says "Charging · full ~17:35"; the stored prediction to 100% would repeat it.
                cardPredictionLine(all, state.deviceId, nowMs, skipFull = fullPhrase(state, nowMs) != null)?.let { Text(it, style = BatteryType.bodyMedium, color = roles.content) }
            }
            val context = LocalContext.current
            val lastHealth = LastHealth(context).read()?.takeIf { l -> state.healthPct?.let { kotlin.math.abs(it - l.healthPct) < 0.5f } == true }
            val cycleLine by rememberCycleHeadline()
            val facts = listOfNotNull(
                state.temperatureC?.let { com.rehansyed.batterysync.data.rememberDisplayUnits().temp(it) },
                // The last known value says its source and age once the live source is stale.
                state.healthPct?.let { lastHealth?.line(nowMs) ?: "Health %.0f%%".format(it) },
                cycleLine,
            )
            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = BatteryType.bodyMedium, color = roles.content)
        }
    }
}

@Composable
fun StatTile(label: String, value: String, unit: String, context: String?, modifier: Modifier = Modifier) {
    val empty = value == "–" || value == "--" || value == "—"
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(label, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(if (empty) "—" else value, style = BatteryType.numeralMedium, color = MaterialTheme.colorScheme.onSurface)
            if (!empty) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = BatteryType.numeralMedium.copy(fontSize = 18.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        context?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
    }
}

/** A prediction with its track record; never shown without one (DESIGN.md "Never"). */
@Composable
fun PredictionRow(@DrawableRes icon: Int, outcome: String, lead: String?, trackRecord: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(outcome, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            lead?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(trackRecord, style = BatteryType.bodyMedium.copy(fontSize = 13.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Full-width tonal banner with one action (DESIGN.md SourceBanner). With [onBannerClick] the banner itself
 * opens something (a sheet) and only the action runs [onAction]; [action] null shows no action; [maxLines]
 * keeps a one-line banner to one line.
 */
@Composable
fun Banner(@DrawableRes icon: Int, text: String, action: String, onAction: () -> Unit) =
    BannerRow(icon, text, action, onAction = onAction)

/** [Banner] with the options the update banner needs; see [Banner]. */
@Composable
fun BannerRow(
    @DrawableRes icon: Int,
    text: String,
    action: String?,
    onAction: () -> Unit,
    maxLines: Int = Int.MAX_VALUE,
    onBannerClick: (() -> Unit)? = null,
) {
    val c = LocalBatteryColors.current
    val split = onBannerClick != null
    val rowClick = onBannerClick ?: onAction
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.heatContainer)
            .then(if (action != null || split) Modifier.clickable(onClick = rowClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = if (split) 0.dp else 12.dp)
            .then(if (split) Modifier.heightIn(min = 48.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = c.onHeatContainer)
        Text(text, style = BatteryType.bodyMedium, color = c.onHeatContainer, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (action != null) {
            Text(action, style = BatteryType.labelLarge, color = c.onHeatContainer,
                modifier = if (split) Modifier.heightIn(min = 48.dp).clickable(onClick = onAction).wrapContentHeight(Alignment.CenterVertically) else Modifier)
        }
    }
}
