package com.rehansyed.batterysync.ui

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.shared.LiveMode
import com.rehansyed.batterysync.shared.LiveNotification
import com.rehansyed.batterysync.ui.theme.BatteryType

/** Settings.ACTION_MANAGE_APP_PROMOTED_NOTIFICATIONS (API 36), by name so the build does not depend on the SDK's exact surface. */
internal const val ACTION_MANAGE_APP_PROMOTED_NOTIFICATIONS = "android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS"

/** Whether Android lets the app post Live Updates; re-read every time the app comes back to the front. */
@Composable
internal fun rememberCanPostPromoted(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun read(): Boolean = Build.VERSION.SDK_INT < LiveNotification.MIN_SDK ||
        runCatching { context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() }.getOrDefault(true)
    val state = remember { mutableStateOf(read()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) state.value = read() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return state.value
}

/** Small "Notification" section on the Alerts screen: the Live notification mode. Hidden below Android 16. */
fun LazyListScope.notificationSetting(settings: AppSettings, title: @Composable (String) -> Unit, onChange: (LiveMode) -> Unit) {
    if (Build.VERSION.SDK_INT < LiveNotification.MIN_SDK) return
    item { title("Notification") }
    item {
        val context = LocalContext.current
        val allowed = rememberCanPostPromoted()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Live notification (status-bar chip)", style = BatteryType.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LiveMode.OFF to "Off", LiveMode.CHARGING to "Charging", LiveMode.ALWAYS to "Always").forEach { (mode, label) ->
                    FilterChip(settings.liveMode == mode, { onChange(mode) }, label = { Text(label) })
                }
            }
            Text(
                when (settings.liveMode) {
                    LiveMode.OFF -> "The notification keeps its device table and never shows a chip."
                    LiveMode.CHARGING -> "While charging the notification shows the time to the alarm in the status bar."
                    LiveMode.ALWAYS -> "The status bar always shows the battery level. The device table is not shown, because Android only promotes a plain notification."
                },
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!allowed && settings.liveMode != LiveMode.OFF) {
                Text("Live notifications are turned off for battery-sync in Android's settings, so the chip is not shown.",
                    style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextButton({
                    runCatching {
                        context.startActivity(
                            Intent(ACTION_MANAGE_APP_PROMOTED_NOTIFICATIONS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text("Open live notification settings") }
            }
        }
    }
}
