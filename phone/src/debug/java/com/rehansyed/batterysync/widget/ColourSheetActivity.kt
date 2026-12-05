package com.rehansyed.batterysync.widget

import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.ConnectionLevel
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.shared.PhonePolicy
import com.rehansyed.batterysync.shared.WidgetSettings
import com.rehansyed.batterysync.ui.DeviceListRow
import com.rehansyed.batterysync.ui.theme.BatterySyncTheme

/**
 * Debug-only colour sheet: the six states (normal, critical, charging, plugged in, full, not connected) at each connection level,
 * as real app rows and real widget RemoteViews, in the system's current light or dark mode.
 *
 *   adb shell cmd uimode night yes|no
 *   adb shell am start -n com.rehansyed.batterysync/.widget.ColourSheetActivity --es level self|direct|relayed|mac
 */
class ColourSheetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mac = intent.getStringExtra("level") == "mac"
        val level = if (mac) ConnectionLevel.DIRECT else ConnectionLevel.valueOf((intent.getStringExtra("level") ?: "self").uppercase())
        val now = System.currentTimeMillis()
        val states = if (mac) macStates(now) else states(level, now)
        setContent {
            BatterySyncTheme {
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp).padding(top = 36.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("level: ${if (mac) "mac (itself direct, relayed devices)" else level.name.lowercase()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    states.forEach { (_, s) -> DeviceListRow(s, now, {}) }
                    Text("widgets", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    val settings = WidgetSettings(EarbudsMode.parse(null), if (level == ConnectionLevel.SELF) PhonePolicy.ALWAYS else PhonePolicy.NEVER)
                    states.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (_, s) ->
                                AndroidView(
                                    modifier = Modifier.size(width = 184.dp, height = 84.dp),
                                    factory = { ctx ->
                                        FrameLayout(ctx).also { f ->
                                            val rv = WidgetRenderer.render(ctx, WidgetKind.SMALL, listOf(s), settings = settings, widthDp = 184, now = now)
                                            f.addView(rv.apply(ctx, f))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** The Mac itself (direct, purple) and what it relays (a mouse and a keyboard, relayed, teal), at two levels each. */
    private fun macStates(now: Long): List<Pair<String, BatteryState>> {
        fun s(id: String, name: String, kind: DeviceKind, lvl: Int, fromMac: Boolean, charge: ChargeState = ChargeState.DISCHARGING) = BatteryState(
            deviceId = id, name = name, kind = kind, level = lvl, chargeState = charge, connected = true, timestampMs = now, fromMac = fromMac,
        )
        return listOf(
            "mac" to s("mac:00000000-0000-0000-0000-000000000001", "The Mac itself", DeviceKind.LAPTOP, 64, false),
            "macCharging" to s("mac:00000000-0000-0000-0000-000000000001", "The Mac itself charging", DeviceKind.LAPTOP, 80, false, ChargeState.CHARGING),
            "mouse" to s("02:00:5E:00:53:41", "Mac-relayed mouse", DeviceKind.MOUSE, 58, true),
            "keyboard" to s("macdev:Keyboard|KEYBOARD", "Mac-relayed keyboard", DeviceKind.KEYBOARD, 8, true),
        )
    }

    /** One state per row: the names say which. Ids and sources decide the level (see [ConnectionLevel.of]). */
    private fun states(level: ConnectionLevel, now: Long): List<Pair<String, BatteryState>> {
        fun s(name: String, lvl: Int, charge: ChargeState = ChargeState.DISCHARGING, connected: Boolean = true, ageMin: Long = 0): BatteryState {
            val (id, kind, fromMac) = when (level) {
                ConnectionLevel.SELF -> Triple("phone", DeviceKind.PHONE, false)
                ConnectionLevel.DIRECT -> Triple("02:00:5E:00:53:${"%02x".format(name.length)}", DeviceKind.HEADPHONES, false)
                ConnectionLevel.RELAYED -> Triple("02:00:5E:00:53:${"%02x".format(name.length + 64)}", DeviceKind.KEYBOARD, true)
            }
            return BatteryState(
                deviceId = id, name = name, kind = kind, level = lvl, chargeState = charge, connected = connected,
                timestampMs = now - ageMin * 60_000, fromMac = fromMac,
            )
        }
        val prefix = level.name.lowercase().replaceFirstChar { it.uppercase() }
        return listOf(
            "normal" to s("$prefix normal", 58),
            "critical" to s("$prefix critical", 8),
            "charging" to s("$prefix charging", 62, ChargeState.CHARGING),
            "plugged" to s("$prefix plugged in", 71, ChargeState.NOT_CHARGING),
            "pluggedLow" to s("$prefix plugged in 9%", 9, ChargeState.NOT_CHARGING),
            "full" to s("$prefix full", 100, ChargeState.FULL),
            "stale" to s("$prefix not connected", 47, connected = false, ageMin = 180),
        )
    }
}
