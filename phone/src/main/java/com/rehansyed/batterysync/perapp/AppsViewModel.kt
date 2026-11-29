package com.rehansyed.batterysync.perapp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.shared.AppEstimate
import com.rehansyed.batterysync.shared.AppUsageMath
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.ReadingPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line of the Apps list. */
data class AppRow(val pkg: String, val label: String, val pct: Double, val mah: Double?, val foregroundMs: Long)

enum class AppsRange(val label: String, val ms: Long) {
    DAY("24 hours", 24 * 3_600_000L),
    WEEK("7 days", 7 * 24 * 3_600_000L),
}

data class AppsState(
    val loading: Boolean = true,
    val accessGranted: Boolean = false,
    /** Real numbers from the system (BATTERY_STATS + DUMP held). */
    val measured: Boolean = false,
    val range: AppsRange = AppsRange.DAY,
    val rows: List<AppRow> = emptyList(),
    val otherPct: Double = 0.0,
    val splitKnown: Boolean = true,
    val totalPct: Double = 0.0,
    val totalMah: Double? = null,
    /** Start of the stretch the numbers cover. */
    val sinceMs: Long? = null,
)

class AppsViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository.get(app)
    private val settingsStore = SettingsStore(app)
    private val usage = AppUsageSource(app)

    private val _state = MutableStateFlow(AppsState(accessGranted = UsageAccess.isGranted(app)))
    val state: StateFlow<AppsState> = _state

    fun setRange(range: AppsRange) {
        _state.value = _state.value.copy(range = range)
        refresh()
    }

    /** Re-reads access and recomputes the list; call on open and when the app resumes. */
    fun refresh() {
        val app = getApplication<Application>()
        val range = _state.value.range
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, accessGranted = UsageAccess.isGranted(app))
            val next = withContext(Dispatchers.IO) { compute(range) }
            _state.value = next
        }
    }

    private suspend fun compute(range: AppsRange): AppsState {
        val app = getApplication<Application>()
        val granted = UsageAccess.isGranted(app)
        val now = System.currentTimeMillis()
        val capacity = settingsStore.current().designCapacityMah.takeIf { it > 0 } ?: BatteryReader(app).designCapacityMah()

        MeasuredSource.read(app)?.let { stats ->
            val e = AppUsageMath.measured(stats)
            return AppsState(false, granted, true, range, rows(e), e.otherPct, true, e.totalPct, e.totalMah, stats.sinceMs)
        }
        if (!granted) return AppsState(false, false, false, range)

        val from = now - range.ms
        val points = repo.observeReadings(BatteryReader.PHONE_ID, from).first()
            .map { ReadingPoint(it.timestampMs, it.level, it.chargeState == "CHARGING" || it.chargeState == "FULL", it.screenOn) }
        // Only the stretch the stored readings cover counts, so foreground time and drain match.
        val since = maxOf(from, points.firstOrNull()?.timestampMs ?: now)
        val totals = DrainMath.totals(points)
        val e = AppUsageMath.estimate(usage.foreground(since, now), totals, capacity)
        return AppsState(false, true, false, range, rows(e), e.otherPct, e.splitKnown, e.totalPct, e.totalMah, since)
    }

    private fun rows(e: AppEstimate): List<AppRow> = e.apps.take(40).map {
        AppRow(it.pkg, usage.label(it.pkg), it.pct, it.mah, it.foregroundMs)
    }
}
