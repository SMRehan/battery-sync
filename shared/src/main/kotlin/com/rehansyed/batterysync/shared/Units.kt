package com.rehansyed.batterysync.shared

import kotlin.math.abs

/**
 * Normalises raw BatteryManager current readings, whose units and sign vary by device.
 *
 * Android documents CURRENT_NOW as µA with positive = charging, but many devices report mA,
 * or negative while charging. [calibrate] learns both from samples taken in a known state.
 */
data class CurrentCalibration(val multiplierToMicroAmps: Int, val invertSign: Boolean) {
    /** Converts a raw reading to µA, positive while charging. */
    fun toMicroAmps(raw: Long): Long {
        val ua = raw * multiplierToMicroAmps
        return if (invertSign) -ua else ua
    }

    companion object {
        /** Android's documented convention. */
        val DEFAULT = CurrentCalibration(multiplierToMicroAmps = 1, invertSign = false)

        /**
         * Learns the calibration from non-zero raw readings taken while [charging] is known.
         *
         * Readings whose magnitudes are mostly at or below 10 000 are taken to be mA (a phone
         * drawing 10 A is implausible, a phone drawing 10 mA is not). The sign is inverted if
         * most readings disagree with the known charging direction.
         *
         * @return null with fewer than 5 non-zero readings.
         */
        fun calibrate(rawReadings: List<Long>, charging: Boolean): CurrentCalibration? {
            val nonZero = rawReadings.filter { it != 0L }
            if (nonZero.size < 5) return null
            val small = nonZero.count { abs(it) <= 10_000 }
            val multiplier = if (small * 2 > nonZero.size) 1000 else 1
            val positive = nonZero.count { it > 0 }
            val mostlyPositive = positive * 2 > nonZero.size
            val invert = mostlyPositive != charging
            return CurrentCalibration(multiplier, invert)
        }
    }
}
