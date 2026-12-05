package com.rehansyed.batterysync.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingFill
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.Viewer
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.wear.complication.ComplicationStyle
import com.rehansyed.batterysync.shared.UpdateActionsModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    /** Bumped on every resume, so the screen re-reads grants the user may have changed in Settings. */
    private val resumes = androidx.compose.runtime.mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumes.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = buildList {
            // Paired devices on the phone.
            if (android.os.Build.VERSION.SDK_INT >= 31 && !WatchDeviceReporter.hasPermission(this@MainActivity)) add(android.Manifest.permission.BLUETOOTH_CONNECT)
            // Find watch, and the "update ready · Tap to install" notification (Wear 13+).
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
        setContent { MaterialTheme { WatchApp(resumes.intValue) } }
    }
}

/** Wear OS has no screen for the grant, and a command is unreadable here: the steps are on the phone's update card. */
private const val NEEDS_PERMISSION = "Needs a one-time permission · Steps are on your phone"

@Composable
private fun WatchApp(resumes: Int = 0) {
    val c = androidx.compose.ui.platform.LocalContext.current
    // Charging screen turn: Wear OS's own "Modify system settings?" screen grants WRITE_SETTINGS with a tap (adb is the fallback).
    var rotationAllowed by remember { mutableStateOf(true) }
    LaunchedEffect(resumes) {
        val now = ChargingScreenRotation.canWrite(c)
        // Just allowed in Settings: turn now if the watch is on its charger, and let the phone's row know.
        if (now && !rotationAllowed) {
            ChargingScreenRotation.onCharging(c)
            WearState.reportWatch(c, force = true)
        }
        rotationAllowed = now
    }
    var rows by remember { mutableStateOf(listOf<BatteryState>()) }
    var reachable by remember { mutableStateOf(true) }
    val staged by WatchUpdates.staged.collectAsState()
    val signingMismatch by WatchUpdates.signingMismatch.collectAsState()
    var installNote by remember { mutableStateOf<String?>(null) }
    var showApps by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = showApps) { showApps = false }
    LaunchedEffect(Unit) { WatchUpdates.load(c) }
    // Tell the phone this watch's version as soon as the app opens (then with each sync below).
    LaunchedEffect(Unit) { WearState.reportWatch(c, force = true) }
    LaunchedEffect(Unit) {
        while (true) {
            reachable = WearState.phoneReachable(c)
            val phone = WearState.phone(c)?.let { if (reachable) it else it.copy(connected = false) }
            rows = listOfNotNull(phone, WearState.watchState(c)) + WearState.devices(c)
            WearState.reportWatch(c)
            delay(30_000)
        }
    }
    if (showApps) { TopAppsScreen(); return }
    val now = System.currentTimeMillis()
    val listState = androidx.wear.compose.foundation.lazy.rememberScalingLazyListState()
    androidx.wear.compose.material3.AppScaffold {
    androidx.wear.compose.material3.ScreenScaffold(
        scrollState = listState,
        // The clock hides once the list scrolls so it never covers a row.
        timeText = { if (!listState.canScrollBackward) androidx.wear.compose.material3.TimeText() },
    ) { padding ->
    ScalingLazyColumn(Modifier.fillMaxSize().background(Color.Black), state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 14.dp, end = 14.dp,
            top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding(),
        )) {
        item { Text("Batteries", style = MaterialTheme.typography.titleMedium) }
        if (signingMismatch) item {
            Text(UpdateActionsModel.WATCH_SIGNING_MISMATCH, style = MaterialTheme.typography.bodySmall)
        }
        staged?.let { st ->
            item {
                // The install must start from a tap in the open app (Android blocks it from the background).
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(WearLevels.self.container))
                        .clickable {
                            installNote = if (WatchUpdates.installStaged(c)) null else NEEDS_PERMISSION
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Column {
                        Text("Version ${st.name.ifEmpty { st.code.toString() }} ready", style = MaterialTheme.typography.titleSmall)
                        Text(installNote ?: if (WatchUpdates.allowed(c)) "Tap to install" else NEEDS_PERMISSION, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (!rotationAllowed && ChargingScreenRotation.mode(c) != com.rehansyed.batterysync.shared.ChargingRotation.Mode.OFF) item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(WearLevels.self.container))
                    .clickable { ChargingScreenRotation.openAllowScreen(c) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Column {
                    Text("Charging screen turns", style = MaterialTheme.typography.titleSmall)
                    Text("Tap to allow · lets the watch turn its screen on a stand", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (!reachable) item {
            val last = WearState.phone(c)?.timestampMs
            Text("Phone not connected" + (last?.let { " · ${DisplayRules.shortAge(now - it)} ago" } ?: ""),
                style = MaterialTheme.typography.bodySmall)
        }
        items(rows, key = { it.deviceId }) { s -> Row(s, now) }
        item {
            // Where the charging bolt (or plug) sits in the watch-face complication icons; stays on the watch.
            var style by remember { mutableStateOf(ComplicationStyle.get(c)) }
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF1B1C18))
                    .clickable {
                        style = if (style == GlyphStyle.INSIDE) GlyphStyle.LEFT else GlyphStyle.INSIDE
                        ComplicationStyle.set(c, style)
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Column {
                    Text("Charging icon", style = MaterialTheme.typography.titleSmall)
                    Text(if (style == GlyphStyle.INSIDE) "Inside the device · tap to change" else "Beside the device · tap to change", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF1B1C18)).clickable { showApps = true }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) { Text("Top apps today", style = MaterialTheme.typography.titleSmall) }
        }
    }
    }
    }
}

@Composable
private fun Row(s: BatteryState, now: Long) {
    val family = DisplayRules.family(s, now, viewer = Viewer.WATCH)
    val fill = when (family) {
        DisplayRules.Family.SELF -> Color(WearLevels.self.fill)
        DisplayRules.Family.DIRECT -> Color(WearLevels.direct.fill)
        DisplayRules.Family.RELAYED -> Color(WearLevels.relayed.fill)
        DisplayRules.Family.LOW -> Color(0xFF93000A)
        DisplayRules.Family.STALE -> Color(0xFF45483D)
    }
    val track = Color(0xFF1B1C18)
    val level = s.level / 100f
    // Rising level on a live reading: 45° stripes of the family's charging tones (dark scheme), drawn still.
    val stripes = ChargingFill.shows(s, now)
    val (chargeFill, chargeStripe) = when (family) {
        DisplayRules.Family.SELF -> Color(WearLevels.self.chargeFill) to Color(WearLevels.self.chargeStripe)
        DisplayRules.Family.DIRECT -> Color(WearLevels.direct.chargeFill) to Color(WearLevels.direct.chargeStripe)
        DisplayRules.Family.RELAYED -> Color(WearLevels.relayed.chargeFill) to Color(WearLevels.relayed.chargeStripe)
        DisplayRules.Family.LOW -> Color(0xFF93000A) to Color(0xFFBA1A1A)
        DisplayRules.Family.STALE -> Color(0xFF46483E) to Color(0xFF5D5F55)
    }
    val brush = if (stripes) rememberStripeBrush(chargeFill, chargeStripe) else null
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(track)
            .drawBehind {
                if (brush == null) drawRect(fill, size = Size(size.width * level, size.height))
                else drawRect(brush, size = Size(size.width * level, size.height))
            }
            // 22dp inside the bar: on a round screen a row near the top or bottom edge sits in the curve, and 14dp cut the "F" of "Full · on charger".
            .padding(horizontal = 22.dp, vertical = 8.dp),
    ) {
        Column {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                // The device's icon, the one the user picked on the phone else its type's, with its state badge (like the tiles and complications).
                androidx.wear.compose.material3.Icon(
                    androidx.compose.ui.res.painterResource(com.rehansyed.batterysync.wear.complication.tileIconRes(s, now)), contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp).size(18.dp), tint = Color.White,
                )
                Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${s.level}%", style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
            }
            val line = when {
                !s.connected -> com.rehansyed.batterysync.shared.DeviceStatusText.head(s, now).orEmpty()
                com.rehansyed.batterysync.shared.ChargeDisplay.of(s, now) != com.rehansyed.batterysync.shared.ChargeDisplay.Kind.NOT_CHARGING -> {
                    // The phone's row adds when it will be full ("Charging · full ~17:35"), from the phone's own estimate.
                    val full = s.fullAtMs?.takeIf { s.chargeState == com.rehansyed.batterysync.shared.ChargeState.CHARGING && s.level < 100 }
                        ?.let { com.rehansyed.batterysync.shared.ChargeEta.fullText(it, now, s.fullApprox, com.rehansyed.batterysync.shared.UsualTimes::clock, capital = false) }
                    // "Charging" below 100 %, "Full · on charger" at 100 % and for a FULL status: the same decision as the stripes.
                    listOfNotNull(com.rehansyed.batterysync.shared.ChargeDisplay.text(com.rehansyed.batterysync.shared.ChargeDisplay.of(s, now)), full).joinToString(" · ")
                }
                else -> s.nextPrediction ?: ""
            }
            // Wraps to a second line rather than running into the curve.
            if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}
