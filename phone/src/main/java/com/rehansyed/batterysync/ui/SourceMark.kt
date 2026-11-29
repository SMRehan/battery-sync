package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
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
import com.rehansyed.batterysync.ui.theme.BatteryType

@DrawableRes
internal fun sourceIcon(source: ReadingSource): Int =
    when (source) {
        ReadingSource.SYNC -> R.drawable.ic_bs_sync
        ReadingSource.MAC -> R.drawable.ic_bs_laptop
        ReadingSource.BLUETOOTH -> R.drawable.ic_bs_bluetooth
    }

/** The glyph before a status text: sync = battery-sync runs on the device, bluetooth = level only. Decorative. */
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

/** The source notes under an accessory's hero: Bluetooth level only, or "From your Mac" for a device only the Mac sees, plus which values the Mac supplied on a merged one. */
@Composable
fun DeviceSourceNotes(s: com.rehansyed.batterysync.shared.BatteryState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!s.fromMac && s.kind != com.rehansyed.batterysync.shared.DeviceKind.LAPTOP) {
            SourceNote(ReadingSource.BLUETOOTH, "Bluetooth level only.", "No health or temperature from the device; history is built from the levels battery-sync sees.")
        }
        com.rehansyed.batterysync.shared.MacMerge.sourceNote(s)?.let { SourceNote(ReadingSource.MAC, it.first, it.second) }
    }
}

/** Sheet behind the info button next to "Other devices": both sources explained. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Where readings come from", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            SourceRow(
                ReadingSource.SYNC, MaterialTheme.colorScheme.primary, "battery-sync on the device",
                "Your phone and a watch running the battery-sync watch app. Level, charging, current, temperature, health and history.",
            )
            SourceRow(
                ReadingSource.BLUETOOTH, MaterialTheme.colorScheme.onSurfaceVariant, "Bluetooth level only",
                "Earbuds, headphones, controllers and keyboards report a battery level and little else. No health or temperature; history is built from the levels battery-sync sees.",
            )
            SourceRow(
                ReadingSource.MAC, MaterialTheme.colorScheme.onSurfaceVariant, "From your Mac",
                "Your Mac's own battery and devices connected to it, read by the battery-sync Mac app and sent over Bluetooth.",
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = onDismiss) { Text("Got it") }
            }
        }
    }
}

@Composable
private fun SourceRow(source: ReadingSource, tint: Color, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        SourceMark(source, tint, 24)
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
