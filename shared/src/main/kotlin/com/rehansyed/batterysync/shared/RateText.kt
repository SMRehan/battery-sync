package com.rehansyed.batterysync.shared

import java.util.Locale
import kotlin.math.abs

/**
 * The rate a device is charging or draining at, as short text for any surface (app rows, device pages, widgets,
 * the notification): "−566 mA" / "+7.2 W" for a real current (same formatter and unit setting as the Phone page), and
 * "≈ −4 %/h" for an estimate from level readings ([RateEstimator]). Signs use a real minus.
 */
object RateText {
    /** A measured current (watch, Mac, Home Assistant power) is shown while its reading is younger than this. */
    const val REAL_MAX_AGE_MS = 45 * 60_000L

    /** The rate text for [state] as of [nowMs], or null when unknown, zero or stale. A real current wins over an estimate. */
    fun of(state: BatteryState, units: DisplayUnits, nowMs: Long = System.currentTimeMillis()): String? =
        real(state, units, nowMs) ?: estimated(state, nowMs)

    /** Whether the text [of] gives for [state] is an estimate ("≈"). */
    fun isEstimate(state: BatteryState, units: DisplayUnits, nowMs: Long = System.currentTimeMillis()): Boolean =
        real(state, units, nowMs) == null && estimated(state, nowMs) != null

    private fun real(state: BatteryState, units: DisplayUnits, nowMs: Long): String? {
        val ma = state.currentMa?.takeIf { it != 0 } ?: return null
        if (!state.connected || nowMs - state.timestampMs > REAL_MAX_AGE_MS) return null
        // Only the phone's capacity is the phone's: another device's % per hour needs its own (the watch reports it), else mA.
        val u = if (state.kind == DeviceKind.PHONE) units else units.copy(capacityMah = state.capacityMah)
        val parts = u.currentParts(ma, state.voltageMv)
        // A tiny current in W or %/h rounds to "+0.0": show nothing rather than a signed zero.
        if (parts.value.none { it in '1'..'9' }) return null
        return parts.joined
    }

    private fun estimated(state: BatteryState, nowMs: Long): String? {
        val rate = state.drainPctPerHour ?: return null
        // Home Assistant marking the sensor unavailable means its numbers are gone: no rate.
        if (!state.connected && HomeAssistant.isHaDevice(state.deviceId)) return null
        if (RateEstimator.isStale(state.rateAtMs ?: state.timestampMs, nowMs)) return null
        return percentPerHour(rate, state.rateEstimated)
    }

    /** "≈ −4 %/h" ([approx]) or "−4 %/h"; whole numbers from 1 %/h up, one decimal below; null when it rounds to zero. */
    fun percentPerHour(rate: Double, approx: Boolean = true): String? {
        val mag = abs(rate)
        val number = if (mag < 1.0) "%.1f".format(Locale.US, mag) else "%.0f".format(Locale.US, mag)
        if (number.none { it in '1'..'9' }) return null
        val sign = if (rate < 0) "−" else "+"
        return (if (approx) "≈ " else "") + sign + number + " %/h"
    }
}
