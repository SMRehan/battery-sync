package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.ReadingSource
import com.rehansyed.batterysync.shared.SourceGlyph
import com.rehansyed.batterysync.ui.theme.BatteryType

@DrawableRes
internal fun sourceIcon(source: ReadingSource): Int =
    when (source) {
        ReadingSource.SYNC -> R.drawable.ic_bs_sync
        ReadingSource.MAC -> R.drawable.ic_bs_laptop
        ReadingSource.BLUETOOTH -> R.drawable.ic_bs_bluetooth
        ReadingSource.HOME_ASSISTANT -> R.drawable.ic_bs_home
    }

/** The glyph before a status text: sync = battery-sync runs on the device, bluetooth = level only, home = from Home Assistant. Decorative. */
@Composable
fun SourceMark(source: ReadingSource, tint: Color, size: Int = 14, modifier: Modifier = Modifier) {
    Icon(painterResource(sourceIcon(source)), contentDescription = null, tint = tint, modifier = modifier.size(size.dp))
}

/** Source note under a device page's hero: a 16dp glyph and a bold first sentence, then the rest. */
@Composable
fun SourceNote(source: ReadingSource, first: String, rest: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SourceMark(source, MaterialTheme.colorScheme.onSurfaceVariant, 16, Modifier.padding(top = 3.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) { append(first) }
                append(" "); append(rest)
            },
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The source notes under an accessory's hero: Bluetooth level only, "From your Mac" for a device only the Mac sees, or
 * "From Home Assistant" for a Home Assistant row, plus which values the Mac or Home Assistant supplied on a merged one.
 */
@Composable
fun DeviceSourceNotes(s: com.rehansyed.batterysync.shared.BatteryState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val fromHa = com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(s.deviceId)
        if (fromHa) {
            SourceNote(ReadingSource.HOME_ASSISTANT, "From Home Assistant.",
                "Level and charging as Home Assistant reports them, read every 15 minutes with Home Assistant's own times. No health or temperature.")
        } else if (!s.fromMac && s.kind != com.rehansyed.batterysync.shared.DeviceKind.LAPTOP) {
            SourceNote(ReadingSource.BLUETOOTH, "Bluetooth level only.", "No health or temperature from the device; history is built from the levels battery-sync sees.")
        }
        com.rehansyed.batterysync.shared.MacMerge.sourceNote(s)?.let { SourceNote(ReadingSource.MAC, it.first, it.second) }
        s.alsoMacs?.takeIf { it.isNotEmpty() }?.let { also ->
            val names = also.values.toList()
            val list = if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()
            SourceNote(ReadingSource.MAC, "Also seen by $list.", "The newest reading is shown; each source keeps its own times.")
        }
        com.rehansyed.batterysync.shared.MacMerge.sourceNote(s, com.rehansyed.batterysync.shared.MacMerge.SRC_HOME_ASSISTANT)?.let { SourceNote(ReadingSource.HOME_ASSISTANT, it.first, it.second) }
        HaFillNote(s.deviceId)
    }
}

/**
 * "Home Assistant fills gaps." under a device page's hero when a Home Assistant battery sensor is linked to the device ("Same as this
 * phone"): Home Assistant is the secondary source, used when the device itself has not reported for over 15 minutes.
 */
@Composable
fun HaFillNote(deviceId: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by remember { com.rehansyed.batterysync.ha.HaStore.get(context) }.config.collectAsState()
    if (config.selections.any { it.linkedDeviceId == deviceId }) {
        SourceNote(
            ReadingSource.HOME_ASSISTANT, "Home Assistant fills gaps.",
            "This device's own reading wins. When it has not reported for over 15 minutes, its level comes from Home Assistant, and history shows those stretches dashed.",
        )
    }
}

/**
 * Sheet behind the info button on the Devices list: where readings come from, as the legend of the data-path glyphs (HANDOVER "Data
 * path glyphs and legend": sync, Bluetooth, laptop, desktop, home, phone) with what each source gives. [showHomeAssistant] is kept for
 * callers; the legend always lists every glyph so a row's mark can be looked up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesSheet(showHomeAssistant: Boolean = false, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Where readings come from", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "The list is grouped by source. A device that more than one source sees is shown once, under the source with the newest reading, with a note.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SourceLegend.rows.forEach { (glyph, title, text) -> LegendRow(glyph, title, text) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = onDismiss) { Text("Got it") }
            }
        }
    }
}

/** The legend rows of the "Where readings come from" sheet: glyph, label, what the source gives. Plain data so it is easy to check. */
internal object SourceLegend {
    val rows: List<Triple<SourceGlyph, String, String>> = listOf(
        Triple(SourceGlyph.SYNC, "battery-sync on the device",
            "Your phone, a watch running the battery-sync watch app, and a Mac's own battery. Level, charging, current, temperature, health and history."),
        Triple(SourceGlyph.BLUETOOTH, "Bluetooth, direct",
            "Earbuds, headphones, controllers and keyboards your phone reads itself. A level and little else; history is built from the levels battery-sync sees."),
        Triple(SourceGlyph.LAPTOP, "Via a MacBook",
            "Read by the battery-sync Mac app on a laptop and sent over Bluetooth: its own battery and the devices connected to it. The name says which Mac."),
        Triple(SourceGlyph.DESKTOP, "Via a desktop Mac",
            "The same from a Mac without a battery, such as a Mac mini or Mac Studio: it has no level of its own and lists the devices connected to it."),
        Triple(SourceGlyph.HOME, "Home Assistant",
            "Battery sensors you ticked in Settings, Data source, Home Assistant. Level and charging as Home Assistant reports them, read every 15 minutes, with its own times."),
        Triple(SourceGlyph.PHONE, "Via the phone",
            "On a Mac: a device the phone reads for it, such as your watch and the phone's Bluetooth devices."),
    )
}

@Composable
private fun LegendRow(glyph: SourceGlyph, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        SourceGlyphMark(glyph, MaterialTheme.colorScheme.onSurfaceVariant, 24)
        Column {
            Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Other devices" header with the 20dp info button (48dp target) that opens [SourcesSheet]. */
@Composable
fun SourcesHeader(title: String, onInfo: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        androidx.compose.material3.IconButton(onClick = onInfo) {
            Icon(painterResource(R.drawable.ic_bs_info), contentDescription = "Where readings come from",
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
