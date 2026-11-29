package com.rehansyed.batterysync.shared

import java.util.Locale
import kotlin.math.abs

/** Temperature unit the user reads (Data, units and charts). Stored values stay in °C. */
enum class TempUnit {
    CELSIUS, FAHRENHEIT;

    companion object {
        fun parse(name: String?): TempUnit = entries.firstOrNull { it.name == name } ?: CELSIUS
    }
}

/** How charge speed and drain are shown. Stored values stay in mA. */
enum class CurrentUnit {
    MA, WATT, PERCENT_PER_HOUR;

    companion object {
        fun parse(name: String?): CurrentUnit = entries.firstOrNull { it.name == name } ?: MA
    }
}

/** A formatted number and its unit, for tiles that draw them apart. */
data class UnitText(val value: String, val unit: String) {
    /** "−412 mA" as one string. */
    val joined: String get() = if (unit.isEmpty()) value else "$value $unit"
}

/**
 * The one place temperature and current become text, so every surface agrees with the setting.
 * W needs a voltage (the nominal 3.85 V when the reading has none); % per hour needs the
 * battery's capacity, and falls back to mA when it is unknown. Signs use a real minus.
 */
object UnitFormat {
    /** Nominal lithium-ion cell voltage used when a reading has no voltage. */
    const val NOMINAL_MV = 3850

    fun celsiusToUnit(c: Float, unit: TempUnit): Float = if (unit == TempUnit.FAHRENHEIT) c * 9f / 5f + 32f else c

    fun tempUnitLabel(unit: TempUnit): String = if (unit == TempUnit.FAHRENHEIT) "°F" else "°C"

    /** "31.4" or "88.5": one decimal, no unit. */
    fun tempValue(c: Float, unit: TempUnit): String = "%.1f".format(Locale.US, celsiusToUnit(c, unit))

    /** "31.4 °C" / "88.5 °F" (a no-break space before the unit is not needed: callers wrap on spaces). */
    fun formatTemp(c: Float, unit: TempUnit): String = "${tempValue(c, unit)} ${tempUnitLabel(unit)}"

    /** Whole degrees for thresholds: "40 °C" / "104 °F". */
    fun formatTempWhole(c: Float, unit: TempUnit): String = "%.0f %s".format(Locale.US, celsiusToUnit(c, unit), tempUnitLabel(unit))

    /** The unit actually used for current: % per hour without a capacity falls back to mA. */
    fun effectiveCurrentUnit(unit: CurrentUnit, capacityMah: Double?): CurrentUnit =
        if (unit == CurrentUnit.PERCENT_PER_HOUR && (capacityMah == null || capacityMah <= 0)) CurrentUnit.MA else unit

    fun currentUnitLabel(unit: CurrentUnit): String = when (unit) {
        CurrentUnit.MA -> "mA"
        CurrentUnit.WATT -> "W"
        CurrentUnit.PERCENT_PER_HOUR -> "%/h"
    }

    private fun grouped(n: Long): String = "%,d".format(Locale.US, n)

    /**
     * [ma] (positive = charging) as signed text in [unit]: "+1,612", "−412"; W "+6.2"; %/h "+25".
     * [signed] false drops the sign (magnitudes). Returns the number and the unit actually used.
     */
    fun current(ma: Int, voltageMv: Int?, capacityMah: Double?, unit: CurrentUnit, signed: Boolean = true): UnitText {
        val used = effectiveCurrentUnit(unit, capacityMah)
        val sign = if (!signed) "" else if (ma >= 0) "+" else "−"
        val mag = abs(ma)
        val number = when (used) {
            CurrentUnit.MA -> grouped(mag.toLong())
            CurrentUnit.WATT -> "%.1f".format(Locale.US, mag * (voltageMv?.takeIf { it > 0 } ?: NOMINAL_MV) / 1_000_000.0)
            CurrentUnit.PERCENT_PER_HOUR -> {
                val pct = mag / capacityMah!! * 100.0
                if (pct < 10) "%.1f".format(Locale.US, pct) else "%.0f".format(Locale.US, pct)
            }
        }
        return UnitText(sign + number, currentUnitLabel(used))
    }

    /** "+1,612 mA", "−6.2 W", "−5 %/h". */
    fun formatCurrent(ma: Int, voltageMv: Int?, unit: CurrentUnit, capacityMah: Double? = null, signed: Boolean = true): String =
        current(ma, voltageMv, capacityMah, unit, signed).joined
}

/** The user's unit choices plus the battery capacity % per hour needs, passed to anything that prints temperature or current. */
data class DisplayUnits(
    val temp: TempUnit = TempUnit.CELSIUS,
    val current: CurrentUnit = CurrentUnit.MA,
    val capacityMah: Double? = null,
) {
    fun temp(c: Float): String = UnitFormat.formatTemp(c, temp)
    fun tempValue(c: Float): String = UnitFormat.tempValue(c, temp)
    val tempLabel: String get() = UnitFormat.tempUnitLabel(temp)

    /** Signed "+1,612 mA" / "−6.2 W" / "−5 %/h". */
    fun current(ma: Int, voltageMv: Int? = null, signed: Boolean = true): String = UnitFormat.formatCurrent(ma, voltageMv, current, capacityMah, signed)

    /** Number and unit apart, for stat tiles. */
    fun currentParts(ma: Int, voltageMv: Int? = null, signed: Boolean = true): UnitText = UnitFormat.current(ma, voltageMv, capacityMah, current, signed)

    /** The unit a current tile shows ("mA", "W", "%/h"), after the capacity fallback. */
    val currentLabel: String get() = UnitFormat.currentUnitLabel(UnitFormat.effectiveCurrentUnit(current, capacityMah))
}
