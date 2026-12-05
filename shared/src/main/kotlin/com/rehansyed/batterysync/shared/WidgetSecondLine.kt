package com.rehansyed.batterysync.shared

/**
 * The second line of a widget cell: the reason the device is on the widget (HANDOVER "Smart widgets"). Pure, so every class is tested.
 *
 * - [DevicePriority.Rank.JUST_FULL]: "Full · unplug"
 * - [DevicePriority.Rank.LOW]: "Low · ~1 h 45 min" (time left at the current drain), "Low" when no drain is known
 * - [DevicePriority.Rank.DRAINING_FAST]: "≈ −9 %/h · fast", or the measured "−566 mA · fast"
 * - [DevicePriority.Rank.CHARGING]: the rate ("≈ +18 %/h", "+7.2 W"), "Charging" without one
 * - plugged in and not charging: "Holding at 80%"
 * - otherwise connected: the rate when one is known (rate first in the line), else [Line.text] null: the cell keeps its own status
 *   line (a stale or in-case device has no reason, the renderer says "In case · 4 min ago" and the like)
 */
object WidgetSecondLine {
    enum class Reason { JUST_FULL, LOW, FAST_DRAIN, CHARGING, HOLDING, RATE, NONE }

    /** [text] is the whole line (null for [Reason.NONE]); [rate] is the signed rate inside it, when it has one. */
    data class Line(val reason: Reason, val text: String?, val rate: String?)

    const val SEPARATOR = " · "
    const val FULL_UNPLUG = "Full · unplug"

    /** The line for [row], which is on the widget for [rank]; [units] and [nowMs] decide how the rate reads and whether it is still current. */
    fun of(row: WidgetRow, rank: DevicePriority.Rank, units: DisplayUnits, nowMs: Long): Line {
        val rate = RateText.of(row.state, units, nowMs)
        return when {
            rank == DevicePriority.Rank.NOT_CONNECTED -> Line(Reason.NONE, null, null)
            row.status == WidgetStatus.NOT_CONNECTED || row.status == WidgetStatus.IN_CASE || row.status == WidgetStatus.NEARBY ->
                Line(Reason.NONE, null, null)
            rank == DevicePriority.Rank.JUST_FULL -> Line(Reason.JUST_FULL, FULL_UNPLUG, null)
            rank == DevicePriority.Rank.LOW -> {
                val left = timeLeftText(row, nowMs)
                Line(Reason.LOW, "Low" + (left ?: rate)?.let { SEPARATOR + it }.orEmpty(), rate)
            }
            rank == DevicePriority.Rank.DRAINING_FAST ->
                Line(Reason.FAST_DRAIN, if (rate != null) rate + SEPARATOR + "fast" else "Draining fast", rate)
            rank == DevicePriority.Rank.CHARGING -> Line(Reason.CHARGING, rate ?: "Charging", rate)
            row.plugged -> Line(Reason.HOLDING, ChargeDisplay.PLUGGED_TEXT, null)
            row.part == WidgetPart.WHOLE && ChargeHold.holding(row.state.chargeState) ->
                Line(Reason.HOLDING, ChargeHold.statusLine(row.level), null)
            rate != null -> Line(Reason.RATE, rate, rate)
            else -> Line(Reason.NONE, null, null)
        }
    }

    /** "~1 h 45 min": the level over the current drain; null when the device does not drain or nothing says how fast. */
    fun timeLeftText(row: WidgetRow, nowMs: Long): String? {
        val rate = DevicePriority.drainPctPerHour(row.state, nowMs)?.takeIf { it > 0.0 } ?: return null
        val minutes = (row.level / rate * 60.0).toInt()
        return "~" + NotificationText.minutesText(minutes.coerceAtLeast(1))
    }

    /**
     * What a screen reader hears for a cell: "SMR's Watch 100%, full, unplug, via watch app". [line] is the second line (or the cell's own
     * status when it has no reason); [sourceLabel] is the data path ([ConnectionSource.label], or a phrase for the phone's own row).
     */
    fun description(name: String, level: Int, line: String?, sourceLabel: String?): String =
        buildString {
            append(name).append(' ').append(level).append('%')
            spoken(line)?.let { append(", ").append(it) }
            sourceLabel?.takeIf { it.isNotBlank() }?.let { append(", ").append(it) }
        }

    /** The data path as spoken: "via MacBook Pro", "via watch app"; the phone's own row says "on this phone". */
    fun sourceLabel(source: ConnectionSource): String? =
        source.label ?: if (source === ConnectionSource.PhoneItself) "on this phone" else null

    /** The line as speech: dots become commas, "~" and "≈" become "about", the first letter is lower case. */
    fun spoken(line: String?): String? {
        val t = line?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val words = t.replace(SEPARATOR, ", ").replace("≈ ", "about ").replace("≈", "about ").replace("~", "about ")
        return words.replaceFirstChar { it.lowercase() }
    }
}
