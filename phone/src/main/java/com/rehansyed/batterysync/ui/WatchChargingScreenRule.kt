package com.rehansyed.batterysync.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingRotation
import com.rehansyed.batterysync.shared.ChargingRotation.Mode
import com.rehansyed.batterysync.ui.theme.BatteryType

/**
 * Settings → Watch → Charging screen: how the watch turns its display while it charges, for stands that
 * hold it sideways or upside down. Auto reads the watch's accelerometer; the turns override it. The line
 * under the title and the adb commands follow the watch's own report ([watch]).
 */
@Composable
internal fun WatchChargingScreenRule(mode: Mode, watch: BatteryState?, onChange: (Mode) -> Unit) {
    val context = LocalContext.current
    val commands = ChargingRotation.missingCommands(mode, watch?.chargingRotationAllowed, watch?.chargingAutoAllowed)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Charging screen", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(
            ChargingRotation.statusText(mode, watch?.chargingRotationAllowed, watch?.chargingAutoAllowed, watch?.chargingTurns, watch?.isCharging == true),
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Off / Auto / Left 90° / 180° / Right 90°, segmented like the Live notification row (DESIGN.md).
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Mode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = mode == m, onClick = { onChange(m) },
                    shape = SegmentedButtonDefaults.itemShape(i, Mode.entries.size),
                    icon = {},
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = m.label },
                ) { Text(m.short, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Text(
            "Left and Right turn the screen 90°. Only while the watch is on its charger; it turns back as soon as it comes off. If Auto picks the wrong way, choose a turn.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (commands.isNotEmpty()) {
            // The rotation grant has a screen on the watch (its Allow row), so adb is the fallback there; the background one has none.
            val lead = if (ChargingRotation.ALLOW_ROTATION_COMMAND in commands) "Or, with" else "With"
            Text(
                if (commands.size == 1) "$lead the watch connected over adb, run this once on a computer:"
                else "$lead the watch connected over adb, run these once on a computer:",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            commands.forEach { cmd ->
                Text(cmd, style = BatteryType.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(10.dp))
            }
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("adb commands", commands.joinToString("\n")))
            }) { Text("Copy") }
        }
    }
}
