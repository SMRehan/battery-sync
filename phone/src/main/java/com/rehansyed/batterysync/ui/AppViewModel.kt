package com.rehansyed.batterysync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.monitor.PhoneReading
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargingRotation
import com.rehansyed.batterysync.sync.PhoneWearSync
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.HealthEstimate
import com.rehansyed.batterysync.shared.WearModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Health shown on the Battery health screen: every method, and the one in use. */
data class HealthSummary(
    val estimates: List<HealthEstimate>,
    val picked: HealthEstimate?,
    val designCapacityMah: Double?,
    val cycleCount: Int?,
    /** Last health value the app computed (any source), for when no live estimate exists or the live one comes from another method. */
    val lastKnown: com.rehansyed.batterysync.data.LastHealth.Snapshot? = null,
    /** The choice behind [picked]: the user's method or automatic, and whether the chosen method had no reading. */
    val pick: com.rehansyed.batterysync.shared.HealthPick? = null,
    /** Every method's reading with when it was measured. */
    val candidates: List<com.rehansyed.batterysync.shared.HealthCandidate> = emptyList(),
    /** Health-over-time lines, one per method with at least two points. */
    val lines: List<com.rehansyed.batterysync.shared.HealthLine> = emptyList(),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository.get(app)
    private val settingsStore = SettingsStore(app)
    private val reader = BatteryReader(app)

    /** Ticks every 30 s so ages and staleness update on screen. */
    private val clock: Flow<Long> = flow {
        while (true) { emit(System.currentTimeMillis()); delay(30_000) }
    }

    val now: StateFlow<Long> = clock.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), System.currentTimeMillis())

    /** Devices in display order (phone first, connected, lowest first). */
    val devices: StateFlow<List<BatteryState>> = combine(repo.devices, clock) { list, now -> DisplayRules.order(list, now) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    init {
        // The watch applies the charging screen turn the phone holds: send it whenever it changes (and once per app start).
        viewModelScope.launch {
            settingsStore.settings.map { ChargingRotation.Mode.parse(it.watchChargingRotation) }.distinctUntilChanged()
                .collect { PhoneWearSync.pushWatchSettings(app, it) }
        }
    }

    private val _live = MutableStateFlow<PhoneReading?>(reader.read())

    /** Live phone reading, refreshed every 2 s while a screen collects it. */
    val live: StateFlow<PhoneReading?> = flow {
        // Same debounce as the monitor: a plug-in blip never shows "Holding" on the Phone page either.
        val hold = com.rehansyed.batterysync.shared.HoldDebounce()
        while (true) {
            reader.read()?.let { r ->
                val shown = hold.accept(r.state.chargeState, r.state.timestampMs)
                emit(if (shown == r.state.chargeState) r else r.copy(state = r.state.copy(chargeState = shown)))
            }
            delay(2_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), _live.value)

    private val _health = MutableStateFlow<HealthSummary?>(null)
    val health: StateFlow<HealthSummary?> = _health

    fun readings(deviceId: String, sinceMs: Long): Flow<List<ReadingEntity>> = repo.observeReadings(deviceId, sinceMs)

    fun refreshHealth() {
        viewModelScope.launch {
            val reading = reader.read()
            val nowMs = System.currentTimeMillis()
            // The same resolver the monitor service uses, so this screen and the other surfaces agree.
            val r = com.rehansyed.batterysync.data.HealthResolver.resolve(getApplication(), reader, settingsStore.current(), nowMs)
            val picked = r.shown?.let { c -> r.estimates.firstOrNull { it.method == c.method } }
            _health.value = HealthSummary(
                estimates = r.estimates,
                picked = picked,
                designCapacityMah = r.designMah,
                cycleCount = reading?.cycleCount,
                lastKnown = com.rehansyed.batterysync.data.LastHealth(getApplication()).read(),
                pick = r.pick,
                candidates = r.candidates,
                lines = r.lines,
            )
        }
    }

    /** Wear of charging from [from] to [to] in cycles. */
    fun wear(from: Int, to: Int): Double = WearModel.wear(from, to)

    fun hasPrivilegedGrant(): Boolean = reader.hasBatteryStats()

    /** Makes [method] the health figure every surface shows, or automatic (device data first) for null, then refreshes. */
    fun chooseHealthMethod(method: com.rehansyed.batterysync.shared.HealthMethod?) {
        viewModelScope.launch {
            settingsStore.update { it.copy(healthMethodOverride = method?.name.orEmpty()) }
            refreshHealth()
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsStore.update(transform) }
    }
}
