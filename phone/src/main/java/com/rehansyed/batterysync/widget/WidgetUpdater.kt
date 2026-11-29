package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WidgetRow
import com.rehansyed.batterysync.shared.WidgetRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString

/**
 * Redraws every placed widget from the stored device states.
 *
 * [update] is the one-line hook for the monitor: it runs at most once per [MIN_INTERVAL_MS], with
 * a trailing run so the last change is never lost. The system also calls the providers every
 * 30 minutes (`updatePeriodMillis`), which keeps ages and "Until" times honest.
 */
object WidgetUpdater {
    private const val TAG = "WidgetUpdater"
    private const val MIN_INTERVAL_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var pending: Job? = null
    private var lastRunAt = 0L

    private val providers: List<Pair<WidgetKind, Class<out BaseWidgetProvider>>> = listOf(
        WidgetKind.ONE to OneWidgetProvider::class.java,
        WidgetKind.SMALL to SmallWidgetProvider::class.java,
        WidgetKind.PAIR to PairWidgetProvider::class.java,
        WidgetKind.ROW to RowWidgetProvider::class.java,
        WidgetKind.GRID to GridWidgetProvider::class.java,
        WidgetKind.HERO to HeroWidgetProvider::class.java,
        WidgetKind.TALL to TallWidgetProvider::class.java,
    )

    /** Debounced redraw; safe to call on every recorded reading. */
    fun update(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (pending?.isActive == true) return
            val wait = (lastRunAt + MIN_INTERVAL_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)
            pending = scope.launch {
                if (wait > 0) delay(wait)
                synchronized(lock) { pending = null; lastRunAt = SystemClock.elapsedRealtime() }
                runCatching { redraw(app) }.onFailure { Log.w(TAG, "redraw failed: ${it.message}") }
            }
        }
    }

    /** Provider callbacks: redraw now (the system asked) and release the broadcast when done. */
    internal fun updateFromSystem(context: Context, result: BroadcastReceiver.PendingResult?) {
        val app = context.applicationContext
        scope.launch {
            try {
                synchronized(lock) { lastRunAt = SystemClock.elapsedRealtime() }
                redraw(app)
            } catch (t: Throwable) {
                Log.w(TAG, "redraw failed: ${t.message}")
            } finally {
                result?.finish()
            }
        }
    }

    /** Whether any widget of ours is on a home screen. */
    private fun placed(manager: AppWidgetManager, ctx: Context): List<Triple<WidgetKind, Class<*>, IntArray>> =
        providers.map { (kind, cls) -> Triple(kind, cls, manager.getAppWidgetIds(ComponentName(ctx, cls))) }
            .filter { it.third.isNotEmpty() }

    private suspend fun redraw(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx)
        val targets = placed(manager, ctx)
        if (targets.isEmpty()) return
        val now = System.currentTimeMillis()
        val rows = loadRows(ctx, now)
        for ((kind, _, ids) in targets) {
            for (id in ids) {
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 }
                val rv = runCatching { WidgetRenderer.render(ctx, kind, rows, width, now) }
                    .onFailure { Log.w(TAG, "render $kind failed", it) }.getOrNull() ?: continue
                manager.updateAppWidget(id, rv)
            }
        }
    }

    /** Devices allowed on widgets, in display order. The phone's own reading is always live. */
    internal suspend fun loadRows(ctx: Context, now: Long): List<WidgetRow> {
        val stored = BatteryDatabase.get(ctx).dao().devices().filter { it.showOnWidgets }.mapNotNull {
            runCatching { Protocol.json.decodeFromString<BatteryState>(it.lastStateJson) }.getOrNull()
        }
        val live = runCatching { BatteryReader(ctx).read(nowMs = now)?.state }.getOrNull()
        val phoneStored = stored.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
        val phoneAllowed = phoneStored != null || BatteryDatabase.get(ctx).dao().device(BatteryReader.PHONE_ID) == null
        val states = buildList {
            addAll(stored.filter { it.deviceId != BatteryReader.PHONE_ID })
            if (live != null && phoneAllowed) {
                // Keep the stored prediction and health; the level and charge state come from now.
                add(phoneStored?.copy(level = live.level, chargeState = live.chargeState, connected = true, timestampMs = now) ?: live)
            } else if (phoneStored != null) add(phoneStored)
        }
        return WidgetRows.build(states, now, lowLevel(ctx))
    }

    /** The system's low-battery level, else the shared default. */
    private fun lowLevel(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("config_lowBatteryWarningLevel", "integer", "android")
        return if (id != 0) runCatching { ctx.resources.getInteger(id) }.getOrDefault(DisplayRules.DEFAULT_LOW_LEVEL) else DisplayRules.DEFAULT_LOW_LEVEL
    }
}
