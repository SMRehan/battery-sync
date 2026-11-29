package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.AlertEntity
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.shared.AlertLine

/** The most recent alerts and tips, newest first, from the `alert` table. */
@Composable
fun rememberAlerts(): State<List<AlertEntity>> {
    val context = LocalContext.current
    val flow = remember { Repository.get(context).observeAlerts(200) }
    return flow.collectAsState(initial = emptyList())
}

fun AlertEntity.toLine() = AlertLine(type, title, text, timeMs, deviceId)

@DrawableRes
internal fun iconForAlert(type: String): Int = when (type) {
    "alarm" -> R.drawable.ic_bs_alarm
    "low" -> R.drawable.ic_bs_low
    "heat" -> R.drawable.ic_bs_heat
    "drain" -> R.drawable.ic_bs_trend
    "silent" -> R.drawable.ic_bs_sync
    "tip" -> R.drawable.ic_bs_tip
    else -> R.drawable.ic_bs_bell
}
