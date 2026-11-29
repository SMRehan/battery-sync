package com.rehansyed.batterysync.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Buttons on the ongoing notification: Refresh, Hide for 1 h, Show, Skip alarm. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val svc = MonitorService.instance
        if (svc != null) { svc.onNotificationAction(action); return }
        // The service is not running: store the choice, then start it so the notification catches up.
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val prefs = NotificationPrefs(context.applicationContext)
                when (action) {
                    Notifications.ACTION_HIDE -> prefs.setHideUntil(System.currentTimeMillis() + NotificationPrefs.HIDE_FOR_MS)
                    Notifications.ACTION_SHOW -> prefs.setHideUntil(0L)
                }
                MonitorService.start(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
