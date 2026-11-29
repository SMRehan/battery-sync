package com.rehansyed.batterysync.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug only. Sends the APK at `cache/<file>` to the watch over the real channel path:
 *   adb shell am broadcast -n com.rehansyed.batterysync/.update.DebugSendReceiver \
 *       --es file watch-test.apk --el code 2 --es name 0.1.1
 */
class DebugSendReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val file = File(context.cacheDir, intent.getStringExtra("file") ?: return)
        val code = intent.getLongExtra("code", 0)
        val name = intent.getStringExtra("name") ?: "debug"
        // No goAsync: the transfer can take minutes and would ANR the broadcast. The foreground
        // service keeps the process alive meanwhile.
        scope.launch {
            val sent = AppUpdates.pushToWatches(context.applicationContext, file, code, name)
            android.util.Log.i("DebugSend", "sent to $sent watch(es)")
        }
    }

    private companion object {
        val scope = CoroutineScope(Dispatchers.IO)
    }
}
