package com.rehansyed.batterysync.monitor

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.data.HealthResolver
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.data.units
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.data.hourOfWeek
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.AccessoryLow
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.QuietHours
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HistorySample
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.ChargeHold
import com.rehansyed.batterysync.shared.HoldDebounce
import com.rehansyed.batterysync.data.LastHealth
import com.rehansyed.batterysync.shared.Predictor
import com.rehansyed.batterysync.shared.Certainty
import com.rehansyed.batterysync.shared.ChargeEta
import com.rehansyed.batterysync.shared.ChargeTaper
import com.rehansyed.batterysync.shared.PredictionKind
import com.rehansyed.batterysync.predictions.PredictionEngine
import com.rehansyed.batterysync.predictions.PredictionTracker
import com.rehansyed.batterysync.sync.PhoneWearSync
import com.rehansyed.batterysync.widget.WidgetUpdater
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The always-on monitor (foreground service, type specialUse).
 *
 * Event-driven: it wakes on battery, power and screen broadcasts, not on a timer. A foreground
 * service is what keeps the process from being frozen, so plug/unplug reaches the watch within
 * seconds (research: Phone Battery Complication's process is frozen ~40 s of every minute).
 * While charging it also samples CURRENT_NOW every 10 s for the integration health method.
 */
class MonitorService : LifecycleService() {
    private lateinit var reader: BatteryReader
    private lateinit var repo: Repository
    private lateinit var engine: PredictionEngine
    private lateinit var settingsStore: SettingsStore
    private lateinit var bluetooth: BluetoothTracker
    private lateinit var inputDevices: InputDeviceTracker
    private lateinit var notifPrefs: NotificationPrefs
    private var hideUntilMs = 0L
    private var hideTimer: Job? = null
    private var alarmSkipped = false
    private val tracker = ChargeSessionTracker()
    private val predictor = Predictor()
    private val lock = Mutex()
    private val holdDebounce = HoldDebounce()
    private var holdRecheck: Job? = null

    private var settings = AppSettings()

    /** The system design capacity, read once (% per hour needs it). */
    private val systemCapacity: Double? by lazy { reader.designCapacityMah() }
    private var lastPushedLevel = -1
    private var lastPushedCharging: Boolean? = null
    private var lastRecordedChargeState: ChargeState? = null
    private var lastRecordMs = 0L
    private var lastState: BatteryState? = null
    private var screenOn = true
    private var chargePoll: Job? = null
    private var profile: Map<Int, Double> = emptyMap()
    private var profileBuiltMs = 0L
    private var healthPct: Float? = null
    private val lastHealth by lazy { LastHealth(this) }
    private val privStore by lazy { PrivilegedStore(this) }
    private var healthPayloadMs = 0L
    private var lastHealthRefreshMs = 0L
    private var againAlerted = false
    private var lowAlerted = false
    private var lastHeatAlertMs = 0L
    private val accessoryArmed = mutableMapOf<String, Boolean>()
    private var lastSourceCheckMs = 0L
    private var others: List<BatteryState> = emptyList()
    private var predictionText: String? = null
    private var predictionCertainty = Certainty.NONE
    private var notifHistory: List<HistorySample> = emptyList()
    private var notifHistoryMs = 0L

    /** Time-to-full model, refreshed when a charge starts: the learned taper above 80 % and how many full charges back it. */
    private var taperFactor = ChargeTaper.DEFAULT_FACTOR
    private var fullCharges = 0

    /** The full time shown this session, kept while a new estimate is within [FULL_STEADY_MS] of it so the time does not jitter. */
    private var shownFullAtMs: Long? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> screenOn = true
                Intent.ACTION_SCREEN_OFF -> screenOn = false
                Intent.ACTION_BATTERY_CHANGED -> handle(intent)
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> handle(reader.stickyIntent(), forcePush = true)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        reader = BatteryReader(this)
        repo = Repository.get(this)
        engine = PredictionEngine(this, repo, PredictionTracker.get(this))
        settingsStore = SettingsStore(this)
        Notifications.createChannels(this)
        startInForeground()
        screenOn = getSystemService(PowerManager::class.java).isInteractive

        settingsStore.settings.onEach { val old = settings; settings = it; if (old.liveMode != it.liveMode || old.tempUnit != it.tempUnit || old.currentUnit != it.currentUnit) updateNotification()
            // The user picked another health method: every surface follows now, not at the next refresh.
            if (old.healthMethodOverride != it.healthMethodOverride) lifecycleScope.launch { refreshHealth(); lastState = lastState?.copy(healthPct = healthPct); updateNotification() } }.launchIn(lifecycleScope)
        observeOtherDevices()
        // Rows an older Mac build left without an address fold into their addressed twins once at start (and after each Mac snapshot).
        lifecycleScope.launch { runCatching { repo.foldAddresslessMacRows() } }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        bluetooth = BluetoothTracker(
            this,
            onState = { s -> lifecycleScope.launch { repo.record(s, Source.BLUETOOTH, carryBuds = true, storeReading = s.deviceId != Repository.WATCH_ID) } },
            onDisconnected = { id -> lifecycleScope.launch { repo.markDisconnected(id, System.currentTimeMillis()) } },
            onConnected = { id -> lifecycleScope.launch { repo.budsReconnected(id) } },
            onNames = { id, names, fromAlias -> lifecycleScope.launch { repo.refreshBluetoothName(id, names, fromAlias) } },
        )
        bluetooth.start()

        inputDevices = InputDeviceTracker(
            this,
            onState = { s -> lifecycleScope.launch { repo.record(s, Source.BLUETOOTH) } },
            onDisconnected = { id -> lifecycleScope.launch { repo.markDisconnected(id, System.currentTimeMillis()) } },
        )
        inputDevices.start()
        // Mac companion: one sync when the service starts (skipped when a snapshot is under a minute old, or no Mac is paired).
        lifecycleScope.launch { runCatching { com.rehansyed.batterysync.mac.MacSync.get(this@MonitorService).syncOnce(minGapMs = 60_000) } }
        notifPrefs = NotificationPrefs(this)
        lifecycleScope.launch { notifPrefs.hideUntilMs.collect { hideUntilMs = it; scheduleUnhide(); updateNotification() } }
        // Status check: first run a minute after start (readings need to arrive), then hourly; a failing Needed row shows the Devices banner.
        lifecycleScope.launch {
            delay(60_000)
            while (true) {
                runCatching { StatusChecker.current(this@MonitorService) }
                delay(3_600_000)
            }
        }

        lifecycleScope.launch {
            settings = settingsStore.current()
            refreshHealth()
            repo.prune(settings.historyKeep.days)
            handle(reader.stickyIntent(), forcePush = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_PUSH) {
            val urgent = intent.getBooleanExtra(EXTRA_URGENT, false)
            handle(reader.stickyIntent(), forcePush = urgent)
            if (::bluetooth.isInitialized) bluetooth.scanBonded()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
        if (::bluetooth.isInitialized) bluetooth.stop()
        if (::inputDevices.isInitialized) inputDevices.stop()
        Notifications.cancelStatusSummary(this)
        instance = null
        super.onDestroy()
    }

    private fun startInForeground() {
        val n = Notifications.ongoing(this, null, emptyList(), null, settings.chargeAlarmLevel, System.currentTimeMillis())
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        Notifications.ensureStatusSummary(this, n)
        ServiceCompat.startForeground(this, Notifications.ONGOING_ID, n, type)
        Notifications.deleteLegacyChannel(this)
    }

    @OptIn(FlowPreview::class)
    private fun observeOtherDevices() {
        repo.devices.onEach { all ->
            others = all.filter { it.deviceId != BatteryReader.PHONE_ID }
            updateNotification()
            WidgetUpdater.update(this) // home-screen widgets (debounced)
            lifecycleScope.launch { engine.onOtherDevices(others, System.currentTimeMillis()) }
            lifecycleScope.launch { checkAccessories(others) }
        }.debounce(5_000)
            // The list also changes with the phone's own row (every 1 % step); the watch only needs it when another device changed.
            .map { all -> all.filter { it.deviceId != BatteryReader.PHONE_ID && it.kind != DeviceKind.WATCH } }
            .distinctUntilChanged()
            .onEach { toWatch -> PhoneWearSync.pushDevices(this, toWatch) }
            .launchIn(lifecycleScope)
    }

    private fun handle(intent: Intent?, forcePush: Boolean = false) {
        lifecycleScope.launch { lock.withLock { process(intent, forcePush) } }
    }

    private suspend fun process(intent: Intent?, forcePush: Boolean) {
        val raw = reader.read(intent) ?: return
        val now = raw.state.timestampMs
        // Own recording is the only writer of the phone's charge state. A "plugged in, not charging" reading (or
        // a charging reading with negative current) must persist before it shows; until then the previous state stays.
        val shownCharge = holdDebounce.accept(raw.state.chargeState, now)
        val reading = if (shownCharge == raw.state.chargeState) raw else raw.copy(state = raw.state.copy(chargeState = shownCharge))
        scheduleHoldRecheck()
        val charging = reading.state.isCharging

        // Charging sessions.
        if (charging && !tracker.active) {
            alarmSkipped = false
            tracker.start(now, reading.state.level, reading.chargeCounterUah)
            shownFullAtMs = null
            refreshChargeModel(now)
            // Plugged in above the alarm level on purpose: nothing to alarm about this session.
            if (reading.state.level >= settings.chargeAlarmLevel) tracker.alarmFired = true
            startChargePoll()
        } else if (!charging && tracker.active) {
            alarmSkipped = false
            val rows = tracker.finish(now, BatteryReader.PHONE_ID)
            shownFullAtMs = null
            rows.forEach { repo.saveSession(it) }
            stopChargePoll()
            if (rows.isNotEmpty()) refreshHealth()
            againAlerted = false
            lowAlerted = false
        }
        tracker.onLevel(reading.state.level, reading.chargeCounterUah)

        // New Automate payload, or the live window may have run out: recompute (falls back to the last known value).
        if (privStore.lastPayloadMs != healthPayloadMs || System.currentTimeMillis() - lastHealthRefreshMs > 10 * 60_000L) refreshHealth()
        val state = withPrediction(reading.state.copy(healthPct = healthPct))
        lastState = state

        val levelChanged = state.level != lastPushedLevel
        val chargeChanged = charging != lastPushedCharging || state.chargeState != lastRecordedChargeState
        lastRecordedChargeState = state.chargeState
        if (levelChanged || chargeChanged || now - lastRecordMs >= 60_000) {
            repo.record(state, Source.OWN, reading.chargeCounterUah, screenOn)
            lastRecordMs = now
        }
        if (levelChanged || chargeChanged || forcePush) {
            PhoneWearSync.pushPhone(this, state, urgent = true)
            lastPushedLevel = state.level
            lastPushedCharging = charging
        }
        checkAlerts(state)
        checkSourceQuiet(now)
        engine.checkDrain(state, settings)
        engine.maybeTip(now)
        refreshNotifHistory(now, force = chargeChanged)
        updateNotification()
    }

    /**
     * Adds the next prediction (minutes and short text) to the phone state. The text comes from
     * the stored prediction (see [PredictionEngine.rememberNext]) so it only changes when the
     * prediction moves by more than 15 minutes.
     */
    private suspend fun withPrediction(state: BatteryState): BatteryState {
        val now = state.timestampMs
        val fmt = DateTimeFormatter.ofPattern("HH:mm")
        suspend fun shown(kind: PredictionKind, p: com.rehansyed.batterysync.data.PredictionEntity): BatteryState {
            predictionCertainty = engine.tracker.certainty(BatteryReader.PHONE_ID, kind)
            val at = com.rehansyed.batterysync.shared.UsualTimes.clockOnDay(p.predictedAtMs, now)
            predictionText = "${p.targetLevel}% at $at"
            return state.copy(minutesToTarget = ((p.predictedAtMs - now) / 60_000L).toInt().coerceAtLeast(0), nextPrediction = predictionText)
        }
        engine.observePhone(state)
        if (ChargeHold.holding(state.chargeState)) {
            // Plugged in but not charging: nothing to predict, the card says "Holding at N%".
            engine.tracker.withdraw(BatteryReader.PHONE_ID, PredictionKind.TARGET_CHARGE_ALARM)
            predictionText = null
            return state.copy(minutesToTarget = null, nextPrediction = null)
        }
        if (state.isCharging) {
            val marker = if (settings.chargeAlarmEnabled) settings.chargeAlarmLevel else null
            val target = if (!alarmSkipped && marker != null && state.level < marker) marker else 100
            val fullAt = fullEta(state, now)
            val charging = state.copy(fullAtMs = fullAt, fullApprox = ChargeEta.approximate(fullCharges))
            val rate = tracker.chargeRatePctPerHour(now)
            // To 100 % the one full estimate also drives the stored prediction, so the card, notification and watch agree.
            val minutes = if (target == 100 && fullAt != null) ChargeEta.minutesLeft(fullAt, now)
            else rate?.let { predictor.minutesUntilCharged(state.level, target, it) }
            if (minutes == null) { predictionText = null; return charging.copy(minutesToTarget = null, nextPrediction = null) }
            val next = shown(PredictionKind.TARGET_CHARGE_ALARM, engine.rememberNext(PredictionKind.TARGET_CHARGE_ALARM, now, minutes, target))
                .copy(fullAtMs = charging.fullAtMs, fullApprox = charging.fullApprox)
            if (target != 100 || fullAt == null) return next
            // No alarm to reach first: the prediction text reads "Full ~17:35" like everywhere else.
            predictionText = ChargeEta.fullText(fullAt, now, charging.fullApprox, ::clock)
            return next.copy(nextPrediction = predictionText)
        }
        if (now - profileBuiltMs > 3_600_000) {
            profile = predictor.dischargeProfile(repo.levelPoints(BatteryReader.PHONE_ID, now - 14 * 24 * 3_600_000L))
            profileBuiltMs = now
        }
        val recent = repo.levelPoints(BatteryReader.PHONE_ID, now - 2 * 3_600_000L)
        val rate = predictor.recentDischargeRate(recent, now)
        engine.phoneExtras(state, rate, profile)
        val again = settings.chargeAgainLevel < state.level
        val target = if (again) settings.chargeAgainLevel else settings.emptyLevel
        val prediction = predictor.minutesUntilLevel(state.level, target, now, hourOfWeek(now), rate, profile)
        if (prediction == null) { predictionText = null; return state.copy(minutesToTarget = null, nextPrediction = null) }
        val kind = if (again) PredictionKind.CHARGE_AGAIN else PredictionKind.EMPTY_10
        return shown(kind, engine.rememberNext(kind, now, prediction.minutes, target))
    }

    private fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    /**
     * When the phone will be full: Android's own estimate when it has one, else the session's rate with the learned
     * taper above 80 %. Null while holding, at 100 % and before an estimate exists. A new estimate within
     * [FULL_STEADY_MS] of the one already shown keeps the shown time.
     */
    private fun fullEta(state: BatteryState, now: Long): Long? {
        val at = ChargeEta.fullAtMs(state.chargeState, state.level, now, reader.chargeTimeRemainingMs(), tracker.sessionRate(now), taperFactor)
        if (at == null) { shownFullAtMs = null; return null }
        val kept = shownFullAtMs?.takeIf { kotlin.math.abs(it - at) < FULL_STEADY_MS && it > now }
        return (kept ?: at).also { shownFullAtMs = it }
    }

    /** Learns the taper from the stored readings and counts finished charges that reached 95 %; once per charge. */
    private suspend fun refreshChargeModel(now: Long) {
        runCatching {
            val samples = repo.rawReadings(BatteryReader.PHONE_ID, now - 60 * 24 * 3_600_000L).map {
                HistorySample(it.timestampMs, it.level, it.chargeState == ChargeState.CHARGING.name || it.chargeState == ChargeState.FULL.name, it.screenOn)
            }
            taperFactor = ChargeTaper.factor(ChargeTaper.learn(samples))
            fullCharges = repo.chargeSessions(BatteryReader.PHONE_ID).count { it.endLevel >= ChargeTaper.FULL_LEVEL }
        }
    }

    /**
     * Broadcasts stop when nothing changes, so a pending "holding" reading is looked at again once the
     * confirmation time has passed (the card would otherwise keep the previous state or a stale one).
     */
    private fun scheduleHoldRecheck() {
        holdRecheck?.cancel()
        holdRecheck = null
        if (!holdDebounce.pending) return
        holdRecheck = lifecycleScope.launch {
            delay(HoldDebounce.CONFIRM_MS + 1_000)
            handle(reader.stickyIntent())
        }
    }

    private fun startChargePoll() {
        chargePoll?.cancel()
        chargePoll = lifecycleScope.launch {
            while (isActive) {
                reader.read()?.currentUa?.let(tracker::onCurrent)
                delay(10_000)
            }
        }
    }

    private fun stopChargePoll() {
        chargePoll?.cancel()
        chargePoll = null
    }

    private suspend fun refreshHealth() {
        val nowMs = System.currentTimeMillis()
        healthPayloadMs = privStore.lastPayloadMs
        lastHealthRefreshMs = nowMs
        // One resolver for every surface: the chosen method (or device data first), falling back to the last known value.
        val r = HealthResolver.resolve(this, reader, settings, nowMs)
        val design = r.designMah
        healthPct = r.shown?.healthPct?.toFloat() ?: lastHealth.read()?.healthPct
        engine.updateHealth80(design, nowMs)
    }

    private fun checkAlerts(state: BatteryState) {
        val now = state.timestampMs
        // Quiet hours hold the alarm and heat alerts back; they stay armed and fire after the window if still true.
        fun quiet(type: String) = QuietHours.mutes(type, minuteOfDay(now), settings.quietStartMin, settings.quietEndMin, settings.quietHoursEnabled)
        if (state.isCharging && settings.chargeAlarmEnabled && !tracker.alarmFired && state.level >= settings.chargeAlarmLevel &&
            !quiet("alarm")) {
            tracker.alarmFired = true
            raise(ALERT_ALARM, "alarm", "Charged to ${state.level}%", "Unplug now to save battery wear.", R.drawable.ic_bs_alarm, now)
        }
        if (!state.isCharging && !againAlerted && state.level <= settings.chargeAgainLevel) {
            againAlerted = true
            raise(ALERT_LOW, "low", "${state.level}% left", predictionText?.let { "Charge soon · $it" } ?: "Charge soon", R.drawable.ic_bs_low, now)
        }
        if (!state.isCharging && !lowAlerted && state.level <= settings.emptyLevel) {
            lowAlerted = true
            raise(ALERT_LOW, "low", "Battery low: ${state.level}%", "Charge now.", R.drawable.ic_bs_low, now)
        }
        val temp = state.temperatureC
        if (temp != null && temp >= settings.heatAlertC && now - lastHeatAlertMs > 3_600_000 && !quiet("heat")) {
            lastHeatAlertMs = now
            val why = if (state.isCharging) "Charging while this hot wears the battery. Unplug or let it cool." else "Heat wears the battery. Let it cool."
            raise(ALERT_HEAT, "heat", "Phone is hot: ${settings.units(null).temp(temp)}", why, R.drawable.ic_bs_heat, now)
        }
    }

    private fun minuteOfDay(ms: Long): Int {
        val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        return t.hour * 60 + t.minute
    }

    /** Accessories (not phone or watch): a short alert once per discharge when one drops to its alert level. */
    private suspend fun checkAccessories(devices: List<BatteryState>) {
        if (!settings.accessoryLowAlert) return
        for (d in devices) {
            if (d.kind == DeviceKind.WATCH || d.kind == DeviceKind.PHONE) continue
            val entity = repo.deviceSettings(d.deviceId)
            if (entity?.alertEnabled == false) continue
            val threshold = entity?.alertLevel ?: DisplayRules.DEFAULT_LOW_LEVEL
            val armed = accessoryArmed[d.deviceId] ?: true
            val fire = AccessoryLow.shouldFire(d.level, d.connected, d.isCharging, threshold, armed)
            accessoryArmed[d.deviceId] = AccessoryLow.nextArmed(d.level, d.isCharging, threshold, armed, fire)
            if (fire) {
                val title = "${d.name} at ${d.level}%"
                raise(1000 + (d.deviceId.hashCode() and 0xFFF), "low", title, "Charge it soon.", R.drawable.ic_bs_low, System.currentTimeMillis(), d.deviceId)
            }
        }
    }

    /** The Automate source went quiet after it had worked: one alert per 12 h, checked every 5 min at most. */
    private suspend fun checkSourceQuiet(now: Long) {
        if (!settings.sourceQuietAlert || now - lastSourceCheckMs < 5 * 60_000L) return
        lastSourceCheckMs = now
        val store = PrivilegedStore(this)
        if (store.lastValidMs == 0L) return
        val banner = store.banner(now, grantMissing = false)
        if (banner != PrivilegedStore.Banner.NO_DATA && banner != PrivilegedStore.Banner.PRIVILEGED_OFF) return
        val last = repo.lastAlert("silent")
        if (last != null && now - last.timeMs < 12 * 3_600_000L) return
        val text = if (banner == PrivilegedStore.Banner.NO_DATA) "No data from Automate since ${
            DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(store.lastValidMs).atZone(ZoneId.systemDefault()))}."
        else "Automate's privileged mode is off."
        raise(ALERT_SOURCE, "silent", "Data source went quiet", "$text Own recording continues.", R.drawable.ic_bs_offline, now)
    }

    /** Shows a heads-up alert and keeps it in the alerts list. */
    private fun raise(id: Int, type: String, title: String, text: String, icon: Int, now: Long, deviceId: String = BatteryReader.PHONE_ID) {
        Notifications.alert(this, id, title, text, icon)
        lifecycleScope.launch { repo.addAlert(type, title, text, deviceId, now) }
    }

    /** The phone's last day of readings for the notification's strip, marks and screen time; at most once a minute. */
    private var prioritySignals: com.rehansyed.batterysync.shared.DevicePriority.Signals = com.rehansyed.batterysync.shared.DevicePriority.Signals.NONE

    private suspend fun refreshNotifHistory(now: Long, force: Boolean) {
        if (!force && now - notifHistoryMs < 60_000L) return
        notifHistoryMs = now
        // The "just full" and "draining fast" signals of the shared device priority (the notification cells order by them).
        prioritySignals = runCatching { com.rehansyed.batterysync.widget.PrioritySignals.load(this, others, now) }.getOrDefault(com.rehansyed.batterysync.shared.DevicePriority.Signals.NONE)
        notifHistory = repo.rawReadings(BatteryReader.PHONE_ID, now - 24 * 3_600_000L).map {
            HistorySample(it.timestampMs, it.level, it.chargeState == ChargeState.CHARGING.name || it.chargeState == ChargeState.FULL.name, it.screenOn)
        }
    }

    private fun updateNotification() {
        val now = System.currentTimeMillis()
        val phone = lastState
        val alarm = settings.chargeAlarmLevel.takeIf { settings.chargeAlarmEnabled && !alarmSkipped && !tracker.alarmFired }
        val fullEta = phone?.takeIf { it.chargeState == ChargeState.CHARGING }?.fullAtMs
        val n = Notifications.ongoing(this, phone, others, predictionText, alarm, now, fullEta, hideUntilMs, notifHistory, predictionCertainty, settings.liveMode,
            settings.units(settings.designCapacityMah.takeIf { it > 0 } ?: systemCapacity), phone?.fullApprox ?: true,
            signals = prioritySignals)
        Notifications.ensureStatusSummary(this, n)
        runCatching { getSystemService(NotificationManager::class.java).notify(Notifications.ONGOING_ID, n) }
    }

    /** Restores the full notification when "Hide for 1 h" runs out. */
    private fun scheduleUnhide() {
        hideTimer?.cancel()
        val wait = hideUntilMs - System.currentTimeMillis()
        if (wait <= 0) return
        hideTimer = lifecycleScope.launch { delay(wait); updateNotification() }
    }

    /** Buttons on the ongoing notification (see [NotificationActionReceiver]). */
    fun onNotificationAction(action: String) {
        when (action) {
            Notifications.ACTION_REFRESH -> requestPush(this, urgent = true)
            Notifications.ACTION_HIDE -> lifecycleScope.launch { notifPrefs.setHideUntil(System.currentTimeMillis() + NotificationPrefs.HIDE_FOR_MS) }
            Notifications.ACTION_SHOW -> lifecycleScope.launch { notifPrefs.setHideUntil(0L) }
            Notifications.ACTION_SKIP_ALARM -> {
                // No alarm for the rest of this charging session.
                alarmSkipped = true
                tracker.alarmFired = true
                lifecycleScope.launch {
                    lock.withLock { lastState?.let { lastState = withPrediction(it) } }
                    updateNotification()
                }
            }
        }
    }

    companion object {
        private const val TAG = "MonitorService"
        const val ACTION_PUSH = "com.rehansyed.batterysync.PUSH"
        const val EXTRA_URGENT = "urgent"
        /** A new time-to-full within this of the shown one is not shown. */
        private const val FULL_STEADY_MS = 3 * 60_000L
        private const val ALERT_ALARM = 10
        private const val ALERT_LOW = 11
        private const val ALERT_HEAT = 12
        private const val ALERT_SOURCE = 14

        @Volatile var instance: MonitorService? = null
            private set

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java)) }
                .onFailure { Log.w(TAG, "start failed: ${it.message}") }
        }

        /** Re-reads the battery and pushes to the watch (urgent for a watch refresh request). */
        fun requestPush(context: Context, urgent: Boolean) {
            instance?.let { it.handle(it.reader.stickyIntent(), forcePush = urgent); return }
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, MonitorService::class.java).setAction(ACTION_PUSH).putExtra(EXTRA_URGENT, urgent),
                )
            }.onFailure { Log.w(TAG, "push start failed: ${it.message}") }
        }
    }
}
