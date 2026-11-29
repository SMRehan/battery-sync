package com.rehansyed.batterysync.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.privileged.ShizukuSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Asks the collectors for fresh readings when a screen with device levels comes to the front, so the
 * buds' Fast Pair levels are not up to 15 minutes old: Automate when its flow has ever replied,
 * Shizuku when enabled and ready, and Home Assistant when sensors are ticked. At most once per [MIN_GAP_MS] across screens.
 */
object AppOpenRefresh {
    const val MIN_GAP_MS = 60_000L
    private var lastMs = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun run(context: Context, nowMs: Long = System.currentTimeMillis()) {
        synchronized(this) {
            if (nowMs - lastMs < MIN_GAP_MS && nowMs >= lastMs) return
            lastMs = nowMs
        }
        val app = context.applicationContext
        if (PrivilegedStore(app).lastValidMs > 0) PrivilegedStore.requestNow(app, "app-open")
        com.rehansyed.batterysync.ha.HaSync.syncOnOpen(app, nowMs)
        val shizuku = ShizukuSource.get(app)
        if (runCatching { shizuku.enabled && shizuku.status() == ShizukuSource.Status.READY }.getOrDefault(false)) {
            scope.launch { shizuku.runOnce() }
        }
    }
}

/** Refreshes on first composition and on every resume (throttled by [AppOpenRefresh]). */
@Composable
fun RefreshOnOpen() {
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { AppOpenRefresh.run(context) }
}
