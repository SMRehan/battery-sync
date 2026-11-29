package com.rehansyed.batterysync.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.AppsListState
import com.rehansyed.batterysync.shared.AppsTabLogic
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WatchAppsLogic
import com.rehansyed.batterysync.shared.WatchAppsSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the screen shows: three rows and where they start, or the set-up card. */
private data class Top(val state: AppsListState, val rows: List<TopRow>, val sinceMs: Long)

private data class TopRow(val pkg: String, val label: String, val pct: Double)

private val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Opens the phone app on its Apps tab; the intent resolves to the phone's MainActivity (see the phone manifest). */
internal const val OPEN_PHONE_APPS_URI = "batterysync://open/apps"

/**
 * "Top apps today": the watch's three biggest apps by battery over the last 24 hours (an estimate), from the same
 * numbers it sends to the phone. Without usage access it says where to set that up.
 */
@Composable
fun TopAppsScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var top by remember { mutableStateOf<Top?>(null) }
    LaunchedEffect(Unit) { top = load(c) }
    val state = rememberScalingLazyListState()
    val bg = Color.Black

    AppScaffold {
        ScreenScaffold(
            scrollState = state,
            timeText = { if (!state.canScrollBackward) androidx.wear.compose.material3.TimeText() },
            edgeButton = { EdgeButton(onClick = { scope.launch { openOnPhone(c) } }) { Text("On phone", maxLines = 1) } },
        ) { padding ->
            ScalingLazyColumn(Modifier.fillMaxSize().background(bg), state = state, contentPadding = padding) {
                item { Text("Top apps today", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 18.dp)) }
                val t = top
                when {
                    t == null -> Unit
                    t.state == AppsListState.WATCH_NOT_SET_UP -> item {
                        Card { Text("Set up once in battery-sync on your phone: Apps › Watch", style = MaterialTheme.typography.bodySmall) }
                    }
                    t.rows.isEmpty() -> item { Card { Text("Not enough data yet. Check back after the watch has been worn for an hour.", style = MaterialTheme.typography.bodySmall) } }
                    else -> {
                        val topPct = t.rows.maxOf { it.pct }
                        items(t.rows.size) { i -> AppRow(t.rows[i].pkg, t.rows[i].label, t.rows[i].pct, topPct) }
                        item {
                            Text("Estimate · since ${Instant.ofEpochMilli(t.sinceMs).atZone(ZoneId.systemDefault()).format(hhmm)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 18.dp, vertical = 12.dp)) { content() }
}

@Composable
private fun AppRow(pkg: String, name: String, pct: Double, topPct: Double) {
    val label = "$name, ${AppsTabLogic.pct(pct)}"
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppIcon(pkg)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Box(Modifier.fillMaxWidth(AppsTabLogic.barFraction(pct, topPct)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.tertiary))
            }
        }
        Text(AppsTabLogic.pct(pct), style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp), modifier = Modifier.padding(start = 2.dp))
    }
}

/** The app's launcher icon from the watch's own PackageManager (24 dp, circle), the generic apps icon when it has none. */
@Composable
private fun AppIcon(pkg: String) {
    val c = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.Default) {
            runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(48, 48).asImageBitmap() }.getOrNull()
        }
    }
    val bmp = icon
    if (bmp != null) {
        Image(bmp, contentDescription = null, modifier = Modifier.size(24.dp).clip(CircleShape))
    } else {
        Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_bs_apps), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

private suspend fun load(c: Context): Top {
    val all: List<WatchAppsSummary> = WatchAppsReporter.localSummaries(c)
    val state = AppsTabLogic.watchState(all, WatchAppsLogic.PERIOD_DAY_H)
    val s = AppsTabLogic.watchSummary(all, WatchAppsLogic.PERIOD_DAY_H)
    val rows = s?.apps.orEmpty().sortedByDescending { it.estimatedPct }.take(3).map { TopRow(it.pkg, it.label, it.estimatedPct) }
    // The estimate covers the day, or less when the watch has not recorded that long.
    val now = System.currentTimeMillis()
    val dayStart = now - WatchAppsLogic.PERIOD_DAY_H * 3_600_000L
    val since = maxOf(dayStart, WatchLevelHistory.points(c).firstOrNull()?.timestampMs ?: dayStart)
    // Under an hour of level history the split would be noise: say so instead of drawing zeros.
    return Top(state, if (now - since < 3_600_000L) emptyList() else rows, since)
}

/** Asks the phone to open the app on its Apps tab; quietly does nothing when no phone is reachable. */
private suspend fun openOnPhone(c: Context) {
    runCatching {
        val node = Wearable.getCapabilityClient(c)
            .getCapability(Protocol.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE).await().nodes.firstOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE).setData(Uri.parse(OPEN_PHONE_APPS_URI))
        RemoteActivityHelper(c).startRemoteActivity(intent, node.id)
    }
}
