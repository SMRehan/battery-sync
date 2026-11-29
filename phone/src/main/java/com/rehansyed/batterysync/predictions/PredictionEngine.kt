package com.rehansyed.batterysync.predictions

import android.content.Context
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.AppSettings
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.hourOfWeek
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.monitor.Notifications
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DrainBaseline
import com.rehansyed.batterysync.shared.DrainRates
import com.rehansyed.batterysync.shared.EarbudsAdvisor
import com.rehansyed.batterysync.shared.HealthEstimator
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthPoint
import com.rehansyed.batterysync.shared.HealthTrend
import com.rehansyed.batterysync.shared.Predictor
import com.rehansyed.batterysync.shared.PredictionKind
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.TipRecord
import com.rehansyed.batterysync.shared.TipStats
import com.rehansyed.batterysync.shared.Tips
import com.rehansyed.batterysync.shared.UsualTimes

private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 24 * HOUR_MS

private fun ReadingEntity.toPoint() = ReadingPoint(
    timestampMs = timestampMs,
    level = level,
    charging = chargeState == "CHARGING" || chargeState == "FULL",
    screenOn = screenOn,
    temperatureC = temperatureC,
)

/**
 * Glue between the pure logic in shared/ and the phone: makes the extra predictions, runs the
 * high-drain check and the tips, and keeps every alert and tip in the `alert` table.
 * All methods are called from the monitor service, one reading at a time.
 */
class PredictionEngine(
    private val context: Context,
    private val repo: Repository,
    val tracker: PredictionTracker,
) {
    private val predictor = Predictor()
    private val estimator = HealthEstimator()

    private var chargeStarts: List<Long> = emptyList()
    private var chargeStartsMs = 0L
    private var baseline = DrainBaseline(null, null)
    private var baselineMs = 0L
    private var lastDrainCheckMs = 0L
    private var lastTipCheckMs = 0L
    private val budsCheckedMs = HashMap<String, Long>()

    /** Resolves or expires the phone's open predictions; call first on every reading. */
    suspend fun observePhone(state: BatteryState) {
        // Plugged in but holding (NOT_CHARGING) still ends a discharge prediction.
        val plugged = state.isCharging || state.chargeState == com.rehansyed.batterysync.shared.ChargeState.NOT_CHARGING
        tracker.observe(BatteryReader.PHONE_ID, state.level, plugged, state.timestampMs)
    }

    /** Stores the phone's "next" prediction and returns the (de-duplicated) row to show. */
    suspend fun rememberNext(kind: PredictionKind, nowMs: Long, minutes: Int, target: Int) =
        tracker.make(BatteryReader.PHONE_ID, kind, nowMs, nowMs + minutes * 60_000L, target)

    /** Battery left at the usual charging time, once the usual time has been learned. */
    suspend fun phoneExtras(state: BatteryState, recentRate: Double?, profile: Map<Int, Double>) {
        val now = state.timestampMs
        if (now - chargeStartsMs > 30 * 60_000L) {
            chargeStarts = repo.chargeSessions(BatteryReader.PHONE_ID)
                .filter { it.endMs - it.startMs >= 10 * 60_000L }.map { it.startMs }
            chargeStartsMs = now
        }
        val usualAt = UsualTimes.nextUsualCharge(chargeStarts, now) ?: return
        val level = UsualTimes.batteryAtUsualCharge(predictor, state.level, now, usualAt, hourOfWeek(now), recentRate, profile) ?: return
        tracker.make(BatteryReader.PHONE_ID, PredictionKind.LEVEL_AT_USUAL_CHARGE, now, usualAt, level)
    }

    /** Months until 80 % health, from the charge-counter sessions; call after the sessions changed. */
    suspend fun updateHealth80(designMah: Double?, nowMs: Long) {
        if (designMah == null) return
        val points = repo.sessions(BatteryReader.PHONE_ID)
            .filter { it.method == HealthMethod.CHARGE_COUNTER }
            .mapNotNull { m -> estimator.sessionCapacity(m, designMah)?.let { HealthPoint(m.endedAtMs, it / designMah * 100) } }
        val months = HealthTrend.monthsUntil(points, nowMs) ?: return
        tracker.make(BatteryReader.PHONE_ID, PredictionKind.HEALTH_80, nowMs, nowMs + (months * 30.4375 * DAY_MS).toLong(), 80)
    }

    /** Resolves earbuds predictions on connection and makes "charge before your usual use". */
    suspend fun onOtherDevices(states: List<BatteryState>, nowMs: Long) {
        for (s in states) {
            if (com.rehansyed.batterysync.shared.HomeAssistant.isHaDevice(s.deviceId)) { slowDrain(s, nowMs); continue }
            if (s.kind != DeviceKind.EARBUDS && s.kind != DeviceKind.HEADPHONES) continue
            tracker.observe(s.deviceId, s.level, s.isCharging, nowMs, s.connected, s.timestampMs)
            if (nowMs - (budsCheckedMs[s.deviceId] ?: 0L) < 10 * 60_000L) continue
            budsCheckedMs[s.deviceId] = nowMs
            val times = repo.rawReadings(s.deviceId, nowMs - 60 * DAY_MS).map { it.timestampMs }
            val useAt = UsualTimes.nextUsualUse(times, nowMs)
            val advice = if (useAt != null && nowMs - s.timestampMs < 2 * DAY_MS) {
                EarbudsAdvisor.decide(s.level, s.isCharging, nowMs, useAt, drainPctPerHour = null)
            } else null
            if (advice != null && useAt != null) tracker.make(s.deviceId, PredictionKind.EARBUDS_BEFORE_USE, nowMs, useAt, null)
            else tracker.withdraw(s.deviceId, PredictionKind.EARBUDS_BEFORE_USE)
        }
    }

    /**
     * Home Assistant devices (battery cameras and sensors): when the level reaches the device's own alert level, from
     * the slope of its current discharge ([com.rehansyed.batterysync.shared.SlowDrain]), as a scored [PredictionKind.DEVICE_LOW].
     * Re-checked at most every 30 minutes per device.
     */
    private suspend fun slowDrain(s: BatteryState, nowMs: Long) {
        tracker.observe(s.deviceId, s.level, s.isCharging, nowMs, s.connected, s.timestampMs)
        if (nowMs - (budsCheckedMs[s.deviceId] ?: 0L) < 30 * 60_000L) return
        budsCheckedMs[s.deviceId] = nowMs
        val target = repo.deviceSettings(s.deviceId)?.alertLevel ?: com.rehansyed.batterysync.shared.DisplayRules.DEFAULT_LOW_LEVEL
        val points = repo.levelPoints(s.deviceId, nowMs - com.rehansyed.batterysync.shared.SlowDrain.WINDOW_MS)
        val at = if (s.isCharging || !s.connected) null
        else com.rehansyed.batterysync.shared.SlowDrain.reachAt(points, s.level, s.timestampMs, target, nowMs)
        if (at != null) tracker.make(s.deviceId, PredictionKind.DEVICE_LOW, nowMs, at, target)
        else tracker.withdraw(s.deviceId, PredictionKind.DEVICE_LOW)
    }

    /** High-drain alert (id 13): current rate over 20+ minutes against the learned baseline. */
    suspend fun checkDrain(state: BatteryState, settings: AppSettings) {
        if (!settings.highDrainAlert || state.isCharging) return
        val now = state.timestampMs
        if (now - lastDrainCheckMs < 2 * 60_000L) return
        lastDrainCheckMs = now
        if (now - baselineMs > 30 * 60_000L) {
            baseline = DrainRates.baseline(DrainRates.samples(repo.rawReadings(BatteryReader.PHONE_ID, now - 30 * DAY_MS).map { it.toPoint() }))
            baselineMs = now
        }
        val recent = repo.rawReadings(BatteryReader.PHONE_ID, now - 100 * 60_000L).map { it.toPoint() }
        val high = DrainRates.evaluate(DrainRates.currentRate(recent, now), baseline) ?: return
        val last = repo.lastAlert("drain")
        if (last != null && now - last.timeMs < 3 * HOUR_MS) return
        val title = "Battery draining fast"
        val text = high.text + if (high.learned) "." else " (fixed limit until your usual drain is learned)."
        Notifications.alert(context, ALERT_DRAIN, title, text, R.drawable.ic_bs_trend)
        repo.addAlert("drain", title, text, BatteryReader.PHONE_ID, now)
    }

    /** A tip as a quiet notice, at most one every 7 days, with the user's own numbers. */
    suspend fun maybeTip(nowMs: Long) {
        if (nowMs - lastTipCheckMs < 6 * HOUR_MS) return
        lastTipCheckMs = nowMs
        val history = repo.observeAlertsOnce().filter { it.type == "tip" }
            .mapNotNull { a -> Tips.keyForTitle(a.title)?.let { TipRecord(it, a.timeMs) } }
        val points = repo.rawReadings(BatteryReader.PHONE_ID, nowMs - 30 * DAY_MS).map { it.toPoint() }
        if (points.isEmpty()) return
        val observedDays = ((nowMs - points.minOf { it.timestampMs }) / DAY_MS).toInt()
        val ends = repo.chargeSessions(BatteryReader.PHONE_ID).filter { it.endLevel >= 99 }.map { it.endMs }
        val stats = TipStats(
            hotFullNights = Tips.hotFullNights(points, nowMs),
            fullChargeDays = Tips.fullChargeDays(ends, nowMs),
            daysConsidered = observedDays.coerceAtMost(14),
        )
        val tip = Tips.next(stats, nowMs, history) ?: return
        Notices.tip(context, tip.title, tip.text)
        repo.addAlert("tip", tip.title, tip.text, BatteryReader.PHONE_ID, nowMs)
    }

    companion object {
        const val ALERT_DRAIN = 13
    }
}
