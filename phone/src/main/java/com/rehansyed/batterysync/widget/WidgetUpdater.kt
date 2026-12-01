package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import kotlinx.coroutines.flow.first
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.data.loadDisplayUnits
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DevicePriority
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WidgetRefreshRule
import com.rehansyed.batterysync.shared.WidgetRow
import com.rehansyed.batterysync.shared.WidgetRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString

/**
 * Redraws every placed widget from the stored device states.
 *
 * [update] is the one-line hook for the monitor: it runs at most once per [MIN_INTERVAL_MS], with
 * a trailing run so the last change is never lost. The system also calls the providers every
 * 30 minutes (`updatePeriodMillis`), which keeps ages and "Until" times honest.
 *
 * The phone's current moves with every reading, so a redraw that would change only that (or nothing)
 * waits for [WidgetRefreshRule.CURRENT_ONLY_INTERVAL_MS] since the last draw; anything else (level,
 * charge state, rows, text) draws at once, and a change of the current unit redraws immediately.
 */
object WidgetUpdater {
    private const val TAG = "WidgetUpdater"
    private const val MIN_INTERVAL_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var pending: Job? = null
    private var lastRunAt = 0L
    private var trailing: Job? = null
    private var lastDrawn: WidgetRefreshRule.Drawn? = null
    private var observingUnits = false

    private val providers: List<Pair<WidgetKind, Class<out BaseWidgetProvider>>> = listOf(
        WidgetKind.ONE to OneWidgetProvider::class.java,
        WidgetKind.SMALL to SmallWidgetProvider::class.java,
        WidgetKind.PAIR to PairWidgetProvider::class.java,
        WidgetKind.ROW to RowWidgetProvider::class.java,
        WidgetKind.GRID to GridWidgetProvider::class.java,
        WidgetKind.HERO to HeroWidgetProvider::class.java,
        WidgetKind.WIDE to WideWidgetProvider::class.java,
        WidgetKind.TALL to TallWidgetProvider::class.java,
    )

    /** Debounced redraw; safe to call on every recorded reading. */
    fun update(context: Context) {
        val app = context.applicationContext
        observeUnits(app)
        synchronized(lock) {
            if (pending?.isActive == true) return
            val wait = (lastRunAt + MIN_INTERVAL_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)
            pending = scope.launch {
                if (wait > 0) delay(wait)
                synchronized(lock) { pending = null; lastRunAt = SystemClock.elapsedRealtime() }
                runCatching { redraw(app, throttled = true) }.onFailure { Log.w(TAG, "redraw failed: ${it.message}") }
            }
        }
    }

    /** The units setting changes what the phone tile prints: redraw at once when it does. */
    private fun observeUnits(app: Context) {
        synchronized(lock) { if (observingUnits) return; observingUnits = true }
        scope.launch {
            runCatching {
                SettingsStore(app).settings.map { it.currentUnit to it.designCapacityMah }.distinctUntilChanged().drop(1).collect {
                    runCatching { redraw(app, throttled = false) }.onFailure { e -> Log.w(TAG, "redraw failed: ${e.message}") }
                }
            }.onFailure { synchronized(lock) { observingUnits = false } }
        }
    }

    /** Provider callbacks: redraw now (the system asked) and release the broadcast when done. */
    internal fun updateFromSystem(context: Context, result: BroadcastReceiver.PendingResult?) {
        val app = context.applicationContext
        observeUnits(app)
        scope.launch {
            try {
                synchronized(lock) { lastRunAt = SystemClock.elapsedRealtime() }
                redraw(app, throttled = false)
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

    /** Draws every placed widget; [throttled] applies [WidgetRefreshRule] and, when it says wait, schedules one trailing draw. */
    private suspend fun redraw(ctx: Context, throttled: Boolean) {
        val manager = AppWidgetManager.getInstance(ctx)
        val targets = placed(manager, ctx)
        if (targets.isEmpty()) return
        val now = System.currentTimeMillis()
        val states = loadStates(ctx, now)
        val low = lowLevel(ctx)
        val units = loadDisplayUnits(ctx)
        // The change check covers what either earbuds setting would draw, so a part that starts or stops reporting redraws.
        val drawn = WidgetRefreshRule.drawn(
            WidgetRows.build(states, now, low, EarbudsMode.COMBINED) + WidgetRows.build(states, now, low, EarbudsMode.SPLIT), units, now,
        )
        if (throttled) {
            val wait = synchronized(lock) { WidgetRefreshRule.waitMs(lastDrawn, drawn) }
            if (wait > 0) {
                scheduleTrailing(ctx, wait)
                return
            }
        }
        synchronized(lock) { trailing?.cancel(); trailing = null; lastDrawn = drawn }
        val config = WidgetConfig.of(ctx)
        val links = runCatching { Repository.get(ctx).links.first() }.getOrDefault(emptyMap())
        val signals = runCatching { PrioritySignals.load(ctx, states, now) }.getOrDefault(DevicePriority.Signals.NONE)
        for ((kind, _, ids) in targets) {
            for (id in ids) {
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 }
                val rv = runCatching { WidgetRenderer.render(ctx, kind, states, low, config.settings(id).let { it.copy(devices = it.devices.followingLinks(links)) }, width, now, units = units, signals = signals) }
                    .onFailure { Log.w(TAG, "render $kind failed", it) }.getOrNull() ?: continue
                manager.updateAppWidget(id, rv)
            }
        }
    }

    /** One later draw for a change that arrived inside the once-a-minute window; the newest reading is drawn then. */
    private fun scheduleTrailing(ctx: Context, waitMs: Long) {
        val app = ctx.applicationContext
        synchronized(lock) {
            if (trailing?.isActive == true) return
            trailing = scope.launch {
                delay(waitMs)
                synchronized(lock) { trailing = null }
                runCatching { redraw(app, throttled = false) }.onFailure { Log.w(TAG, "redraw failed: ${it.message}") }
            }
        }
    }

    /** Devices allowed on widgets. The phone's own reading is always live. */
    internal suspend fun loadStates(ctx: Context, now: Long): List<BatteryState> {
        // Linked rows are one device here too, and each carries its picked icon (Repository.widgetStates).
        val stored = Repository.get(ctx).widgetStates()
        val live = runCatching { BatteryReader(ctx).read(nowMs = now)?.state }.getOrNull()
        val phoneStored = stored.firstOrNull { it.deviceId == BatteryReader.PHONE_ID }
        val phoneAllowed = phoneStored != null || BatteryDatabase.get(ctx).dao().device(BatteryReader.PHONE_ID) == null
        return buildList {
            addAll(stored.filter { it.deviceId != BatteryReader.PHONE_ID })
            if (live != null && phoneAllowed) {
                // Keep the stored prediction and health; the level, charge state and current come from now.
                add(phoneStored?.copy(level = live.level, chargeState = live.chargeState, connected = true, timestampMs = now, currentMa = live.currentMa, voltageMv = live.voltageMv) ?: live)
            } else if (phoneStored != null) add(phoneStored)
        }
    }

    /** Rows in display order for [mode] (the debug preview's "real" data). */
    internal suspend fun loadRows(ctx: Context, now: Long, mode: EarbudsMode = EarbudsMode.COMBINED): List<WidgetRow> =
        WidgetRows.build(loadStates(ctx, now), now, lowLevel(ctx), mode)

    /** The system's low-battery level, else the shared default. */
    internal fun lowLevel(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("config_lowBatteryWarningLevel", "integer", "android")
        return if (id != 0) runCatching { ctx.resources.getInteger(id) }.getOrDefault(DisplayRules.DEFAULT_LOW_LEVEL) else DisplayRules.DEFAULT_LOW_LEVEL
    }
}
