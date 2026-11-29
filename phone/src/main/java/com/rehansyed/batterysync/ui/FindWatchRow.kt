package com.rehansyed.batterysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.sync.WatchLink
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "Find watch" on the Watch page: rings and vibrates the watch for 30 s. Shown only while the watch app is reachable. */
@Composable
fun FindWatchRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reachable by remember { mutableStateOf(false) }
    var ringing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var timeout by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(Unit) {
        while (true) { reachable = WatchLink.isReachable(context); delay(15_000) }
    }
    if (!reachable && !ringing) return

    fun start() {
        failed = false
        scope.launch {
            if (WatchLink.sendFind(context, true)) {
                ringing = true
                timeout?.cancel()
                timeout = launch { delay(Protocol.FIND_WATCH_MS); ringing = false }
            } else failed = true
        }
    }
    fun stop() {
        timeout?.cancel()
        ringing = false
        scope.launch { WatchLink.sendFind(context, false) }
    }

    val m = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(m.surfaceContainer)
            .then(if (ringing) Modifier else Modifier.clickable(role = Role.Button, onClick = ::start))
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bs_alarm), null, tint = m.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text("Find watch", style = BatteryType.bodyLarge, color = m.onSurface)
            Text(
                when {
                    ringing -> "Ringing on the watch"
                    failed -> "Couldn't reach the watch. Try again."
                    else -> "Makes it vibrate and ring for 30 s"
                },
                style = BatteryType.bodyMedium, color = m.onSurfaceVariant,
            )
        }
        if (ringing) FilledTonalButton(onClick = ::stop) { Text("Stop") }
    }
}
