package com.rehansyed.batterysync.shared

/**
 * The watch's own current for its reports. BatteryManager's CURRENT_NOW is documented as µA with positive = charging, but
 * watches differ in units and sign, so the watch learns a [CurrentCalibration] the way the phone does (see [CurrentCalibration.calibrate])
 * and reports mA, positive while charging and negative while discharging; null when the watch gives no usable value
 * (unsupported, or exactly 0, which a battery in use never reads: that means "unknown", not "no current").
 */
object WatchCurrent {
    /** Raw samples kept while the calibration is still unknown. */
    const val MAX_SAMPLES = 12

    /**
     * [raw] (CURRENT_NOW, or null/Long.MIN_VALUE when unsupported) as mA with the sign convention above. With a learned
     * [calibration] it is applied; without one the documented convention (µA, positive = charging) is assumed, except that a
     * positive value while the watch is plainly discharging is taken to be a flipped sign, so it never reads as charging.
     */
    fun toMa(raw: Long?, chargeState: ChargeState, calibration: CurrentCalibration?): Int? {
        if (raw == null || raw == Long.MIN_VALUE || raw == 0L) return null
        val ma = (calibration?.toMicroAmps(raw) ?: raw) / 1000
        val signed = if (calibration == null && chargeState == ChargeState.DISCHARGING && ma > 0) -ma else ma
        return signed.toInt().takeIf { it != 0 }
    }

    /** Whether a raw sample may be used to learn the calibration: only a known direction teaches the sign. */
    fun teaches(chargeState: ChargeState): Boolean = chargeState == ChargeState.CHARGING || chargeState == ChargeState.DISCHARGING
}
