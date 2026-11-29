package com.rehansyed.batterysync.monitor

import android.os.SystemClock
import com.rehansyed.batterysync.data.ChargeSessionEntity
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.SessionRate

/**
 * Follows one charging session and measures the charge that went in, two ways:
 * the coulomb counter (Δ CHARGE_COUNTER) and current integration (Σ current × Δt on uptime).
 *
 * Integration runs on [SystemClock.uptimeMillis], which stops in deep sleep, so the share of
 * the session spent asleep is (elapsed − uptime) / elapsed; HealthEstimator rejects
 * integration sessions with too much deep sleep.
 */
class ChargeSessionTracker {
    private var startMs = 0L
    private var startLevel = 0
    private var startCounter: Long? = null
    private var lastCounter: Long? = null
    private var counterSane = true
    private var lastLevel = 0
    private var integratedUas = 0.0 // µA·s
    private var lastUptime = 0L
    private var startUptime = 0L
    private var startElapsed = 0L

    var active = false
        private set

    var alarmFired = false

    fun start(nowMs: Long, level: Int, counterUah: Long?) {
        active = true
        alarmFired = false
        startMs = nowMs
        startLevel = level
        lastLevel = level
        startCounter = counterUah
        lastCounter = counterUah
        counterSane = counterUah != null
        integratedUas = 0.0
        startUptime = SystemClock.uptimeMillis()
        lastUptime = startUptime
        startElapsed = SystemClock.elapsedRealtime()
    }

    /** Adds a current sample (µA, positive = charging). Gaps over 60 s are not integrated. */
    fun onCurrent(currentUa: Long) {
        if (!active) return
        val now = SystemClock.uptimeMillis()
        val dtS = (now - lastUptime) / 1000.0
        if (dtS in 0.0..60.0 && currentUa > 0) integratedUas += currentUa * dtS
        lastUptime = now
    }

    fun onLevel(level: Int, counterUah: Long?) {
        if (!active) return
        lastLevel = level
        if (counterUah == null) { counterSane = false; return }
        val prev = lastCounter
        // A coulomb counter must rise while charging; a drop means it was reset or is fake.
        if (prev != null && counterUah + 20_000 < prev) counterSane = false
        lastCounter = counterUah
    }

    /** Ends the session and returns one row per method that produced a value. */
    fun finish(nowMs: Long, deviceId: String): List<ChargeSessionEntity> {
        if (!active) return emptyList()
        active = false
        val elapsed = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(1)
        val awake = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0)
        val deepSleep = ((elapsed - awake).toDouble() / elapsed).coerceIn(0.0, 1.0)
        val rows = mutableListOf<ChargeSessionEntity>()
        fun row(method: HealthMethod, mah: Double) = ChargeSessionEntity(
            deviceId = deviceId, method = method.name, startMs = startMs, endMs = nowMs,
            startLevel = startLevel, endLevel = lastLevel, chargedMah = mah, deepSleepFraction = deepSleep,
        )
        val sc = startCounter
        val lc = lastCounter
        if (counterSane && sc != null && lc != null && lc > sc) rows += row(HealthMethod.CHARGE_COUNTER, (lc - sc) / 1000.0)
        if (integratedUas > 0) rows += row(HealthMethod.CURRENT_INTEGRATION, integratedUas / 3600.0 / 1000.0)
        return rows
    }

    /** The session so far (start level, level now, hours), for the time-to-full model; null in the first 5 minutes or while the level has not risen. */
    fun sessionRate(nowMs: Long): SessionRate? {
        if (!active) return null
        val hours = (nowMs - startMs) / 3_600_000.0
        if (hours < 5.0 / 60 || lastLevel <= startLevel) return null
        return SessionRate(startLevel, lastLevel, hours)
    }

    /** Charge rate so far in %/h, for time-to-full; null in the first 5 minutes. */
    fun chargeRatePctPerHour(nowMs: Long): Double? {
        if (!active) return null
        val hours = (nowMs - startMs) / 3_600_000.0
        if (hours < 5.0 / 60) return null
        return ((lastLevel - startLevel) / hours).takeIf { it > 0 }
    }
}
