package com.rehansyed.batterysync.shared

import kotlin.math.ceil
import kotlin.math.max

/**
 * What the notification knows about a device beyond its [BatteryState]: the time left on its battery. The
 * phone side fills it from its predictions; without an entry a discharging accessory falls back to the
 * state's own [BatteryState.minutesToTarget].
 *
 * @property minutesLeft minutes until the device is low or empty, counted from now; null when unknown
 * @property approx true while that estimate has no track record (the text then carries "~")
 */
data class CellExtra(val minutesLeft: Int?, val approx: Boolean = true)

/**
 * One device cell of the expanded notification (HANDOVER §6 "Round 4 layout"): a small card filled to
 * the device's level. Line 1 is the state icon, the name (the Bluetooth alias, never the model) and the
 * level; line 2 is the one-line [stat] ([statWide] when the cells sit in one full-width column).
 */
data class NotifCell(
    val deviceId: String,
    val name: String,
    val kind: DeviceKind,
    /** 0..100, always valid: devices with no level are not cells. */
    val level: Int,
    val family: DisplayRules.Family,
    /** Charging on a live reading (the bolt badge); a full device on its charger counts. */
    val charging: Boolean,
    val stale: Boolean,
    /** Full and still on its charger, or plugged in and holding ([plugged]): the plug glyph. */
    val full: Boolean,
    /** The fill draws the charging stripes. */
    val stripes: Boolean,
    /** Newest reading, ms: orders the devices that are not connected. */
    val seenMs: Long,
    /** Line 2 for a half-width cell ("charging · full 19:55"); may be empty. */
    val stat: String,
    /** Line 2 for a full-width cell ("charging · +1.1% per min · full 19:55 · 29 °C"); may be empty. */
    val statWide: String,
    /** Spoken form: "Wireless controller, 12%, low, about 1 h 45 min left". */
    val description: String,
    /** Its place in [DevicePriority]'s order (just full, low, draining fast, charging, connected, not connected); null derives it from the flags above. */
    val rank: DevicePriority.Rank? = null,
    /** The icon the user picked ([DeviceIcon.key]); null draws the icon of [kind]. */
    val icon: String? = null,
    /** Plugged in and holding below 100 % ([ChargeDisplay.Kind.PLUGGED]): [full] is set for the glyph, the words are "plugged in". */
    val plugged: Boolean = false,
) {
    val low: Boolean get() = !stale && family == DisplayRules.Family.LOW

    /** Charging and not yet full: the state that earns the first place in the order. */
    val needsAttention: Boolean get() = !stale && ((charging && !full) || low)

    /** The line 2 to draw for [columns] columns. */
    fun statFor(columns: Int): String = if (columns == 1) statWide else stat
}

/**
 * The neutral sixth cell: the devices that did not fit ("+3 more") and the ones that report no level
 * ("2 with no level"). Their names go in its content description.
 */
data class MoreCell(
    val moreNames: List<String>,
    val noLevelNames: List<String>,
) {
    val text: String
        get() = listOfNotNull(
            "+${moreNames.size} more".takeIf { moreNames.isNotEmpty() },
            "${noLevelNames.size} with no level".takeIf { noLevelNames.isNotEmpty() },
        ).joinToString(" · ")

    val description: String
        get() = listOfNotNull(
            moreNames.takeIf { it.isNotEmpty() }?.let { "${it.size} more ${if (it.size == 1) "device" else "devices"}: ${it.joinToString(", ")}" },
            noLevelNames.takeIf { it.isNotEmpty() }?.let { "${it.size} ${if (it.size == 1) "reports" else "report"} no level: ${it.joinToString(", ")}" },
        ).joinToString(". ")
}

/** The devices of the notification, in priority order: those with a level as cells, the rest by name. */
data class CellSet(val cells: List<NotifCell>, val noLevelNames: List<String>)

/** What the expanded view draws: the [cells], the neutral [more] cell if any, and the [columns] they sit in. */
data class CellPlan(val cells: List<NotifCell>, val more: MoreCell?, val columns: Int) {
    /** Cells drawn, counting the "+N more" cell. */
    val slots: Int get() = cells.size + if (more != null) 1 else 0

    /** Rows the grid takes. */
    val rows: Int get() = ceil(slots / columns.toDouble()).toInt()

    val isEmpty: Boolean get() = slots == 0
}

/**
 * The device cells (pure): which devices are cells and in what order, what each says, how many fit,
 * and in how many columns. The phone side only draws the plan.
 */
object NotificationCells {
    /** Cells in the grid at most, the "+N more" cell included: three rows of two. */
    const val MAX_SLOTS = 6

    /** From this many cells on, the grid takes two columns (when the font scale allows). */
    const val TWO_COLUMNS_FROM = 4

    /**
     * Every listed device ([NotificationRows.listed]) as a cell when it has a level, in the order of
     * [prioritise]; the others only by name. [clock] formats a time of day ("19:55"). [signals] say when each device reached
     * 100 % on its charger and its own drain baseline ([DevicePriority]); without them no device is "just full".
     */
    fun build(
        others: List<BatteryState>,
        nowMs: Long,
        clock: (Long) -> String,
        units: DisplayUnits = DisplayUnits(),
        extras: Map<String, CellExtra> = emptyMap(),
        signals: DevicePriority.Signals = DevicePriority.Signals.NONE,
    ): CellSet {
        val cells = mutableListOf<NotifCell>()
        val noLevel = mutableListOf<String>()
        val macName = ConnectionSource.macNameOf(others)
        for (s in NotificationRows.listed(others, nowMs)) {
            val cell = cellOf(s, nowMs, clock, units, extras[s.deviceId], signals, macName)
            if (cell != null) cells += cell else noLevel += s.name
        }
        return CellSet(prioritise(cells), noLevel.sorted())
    }

    /** A device with no valid level has no cell. */
    private fun cellOf(
        s: BatteryState, now: Long, clock: (Long) -> String, units: DisplayUnits, extra: CellExtra?, signals: DevicePriority.Signals, macName: String?,
    ): NotifCell? {
        val row = NotificationRows.deviceRow(s, now)
        val level = row.level.takeIf { it in 0..100 } ?: return null
        val left = leftMinutes(s, row, now, extra)
        val fast = !row.stale && DevicePriority.isFastDrain(s, now, signals.baselinePctPerHour[s.deviceId])
        val justFull = DevicePriority.justReachedFull(row.full && !row.plugged, signals.fullSinceMs[s.deviceId], now)
        val ctx = StatContext(
            now = now, clock = clock, units = units, rate = rateOf(s, row, units, now), fast = fast, unplug = justFull,
            mac = isMac(s), via = viaOf(s, macName),
        )
        val stat = statFor(s, row, left, ctx, wide = false)
        val wide = statFor(s, row, left, ctx, wide = true)
        val spoken = listOf(s.name, "$level%", wide).filter { it.isNotEmpty() }.joinToString(", ")
            .replace("~", "about ").replace("≈ ", "about ").replace("−", "minus ").replace(" %/h", " percent per hour").replace(" · ", ", ")
        val rank = DevicePriority.rankOf(
            DevicePriority.Candidate(
                deviceId = s.deviceId, name = s.name, level = level,
                low = !row.stale && row.family == DisplayRules.Family.LOW, charging = row.charging && !row.full, stale = row.stale,
                justFull = justFull, fastDrain = fast,
            ),
        )
        return NotifCell(
            s.deviceId, s.name, s.kind, level, row.family, row.charging, row.stale, row.full, row.showsStripes,
            DisplayRules.readingMs(s), stat, wide, spoken, rank, icon = DeviceIcon.overrides(s)?.key, plugged = row.plugged,
        )
    }

    /** What [statFor] needs besides the device: the clock, the signed rate text, whether the drain is fast, the source label. */
    private class StatContext(
        val now: Long, val clock: (Long) -> String, val units: DisplayUnits,
        /** The signed rate ("+410 mA", "≈ −4 %/h", "−8.4 W"), null when unknown, zero or stale. */
        val rate: String?,
        /** Draining faster than usual: "fast" follows the rate. */
        val fast: Boolean,
        /** Full on its charger for less than [DevicePriority.FULL_NUDGE_MS]: "full · unplug". */
        val unplug: Boolean,
        /** The Mac itself. */
        val mac: Boolean,
        /** "via MacBook Pro" for a device the Mac reports; null otherwise (and for the Mac itself). */
        val via: String?,
    )

    private fun isMac(s: BatteryState): Boolean = s.deviceId.startsWith(MacMerge.MAC_PREFIX)

    /** "via MacBook Pro" when the Mac companion supplies this device; null for every other source and for the Mac itself. */
    private fun viaOf(s: BatteryState, macName: String?): String? =
        if (isMac(s)) null else (sourceOf(s, macName) as? ConnectionSource.ViaMac)?.label

    /**
     * The signed rate for a live device ([RateText]): the measured current in the units setting (the Mac's always in W),
     * else the estimate from level changes ("≈ −4 %/h"). Null for a device not connected.
     */
    private fun rateOf(s: BatteryState, row: NotifRow, units: DisplayUnits, now: Long): String? {
        if (row.stale) return null
        val u = if (isMac(s)) units.copy(current = CurrentUnit.WATT) else units
        return RateText.of(s, u, now)
    }

    /** Minutes left on a discharging device and whether the estimate is still learning; null when unknown. */
    private fun leftMinutes(s: BatteryState, row: NotifRow, now: Long, extra: CellExtra?): Pair<Int, Boolean>? {
        if (row.stale || row.charging || s.kind == DeviceKind.PHONE) return null
        if (extra != null) return extra.minutesLeft?.takeIf { it > 0 }?.let { it to extra.approx }
        // The state's own countdown, moved on from its reading to now.
        val m = s.minutesToTarget ?: return null
        val left = m - ((now - s.timestampMs) / 60_000L).toInt()
        return left.takeIf { it > 0 }?.let { it to true }
    }

    /**
     * Line 2 of a cell, the signed rate first ("rate first in the line": the stat is one ellipsized line, so what changes comes
     * first), then "fast" when the drain is above the device's usual, then the state. Not connected: its age ("2 h ago"), no rate.
     * Earbuds: "≈ −4 %/h · L 64% · case 41%". The watch: short "+410 mA · full 19:55", wide "+410 mA · charging · full 19:55 · 29 °C";
     * on its charger and full "full · on charger" ("full · unplug" for the first 30 minutes). The Mac: short "−8.4 W · ~6 h 10 min", wide
     * "−8.4 W · on battery · ~6 h 10 min left". A device the Mac reports: "≈ −9 %/h · via MacBook Pro" (wide adds the state and the time left).
     * Others: "full · on charger", "charging", "full", else the time left "~1 h 45 min left" (with "low · " first when low), or "low".
     */
    private fun statFor(s: BatteryState, row: NotifRow, left: Pair<Int, Boolean>?, c: StatContext, wide: Boolean): String {
        if (row.stale) return NotificationText.ago(row.line)
        // The rate, and "fast" after it; then whatever the state adds.
        fun line(vararg tail: String?): String =
            (listOfNotNull(c.rate, "fast".takeIf { c.rate != null && c.fast }) + tail).filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")
        val fullText = if (row.plugged) "plugged in" else if (c.unplug) "full · unplug" else "full · on charger"
        val leftShort = left?.let { (m, approx) -> (if (approx) "~" else "") + NotificationText.minutesText(m) }
        val leftText = leftShort?.let { "$it left" }
        val temp = if (wide) s.temperatureC?.let { UnitFormat.formatTempWhole(it, c.units.temp) } else null
        if (s.kind == DeviceKind.EARBUDS) BudsText.status(s)?.let { return line(it) }
        if (s.kind == DeviceKind.WATCH || c.mac) {
            return when {
                row.full -> line(fullText, temp)
                // With a rate the sign already says "charging"; the short line saves the room for the full time.
                row.charging -> if (wide) line("charging", fullAt(s, c.now, c.clock), temp) else line("charging".takeIf { c.rate == null }, fullAt(s, c.now, c.clock))
                c.mac && s.adapterWatts != null -> line("plugged in", temp)
                c.mac -> if (wide) line("on battery", leftText, temp) else line(leftShort ?: "on battery")
                else -> line(leftText, temp)
            }
        }
        val state = when {
            row.full -> fullText
            row.charging -> "charging"
            row.level == 100 -> "full"
            row.family == DisplayRules.Family.LOW -> "low"
            else -> null
        }
        val low = row.family == DisplayRules.Family.LOW && !row.charging && !row.full
        if (c.via != null) {
            // The source is the cell's identity: "via MacBook Pro" stays; the rate says charging or draining, so the state word goes (except low).
            return if (wide) line(state, c.via, leftText) else line(state.takeIf { c.rate == null || low }, c.via)
        }
        return if (low) line("low", leftText) else line(state ?: leftText)
    }

    /** "full 19:55" or "full in 40 min", from the watch's minutes to full moved on to now; null with no estimate. */
    private fun fullAt(s: BatteryState, now: Long, clock: (Long) -> String): String? {
        val minutes = s.minutesToTarget?.takeIf { it > 0 } ?: return null
        val at = s.timestampMs + minutes * 60_000L
        if (at <= now) return null
        return ChargeEta.fullText(at, now, approx = false, clock = clock, capital = false)
    }

    /** The cell as [DevicePriority] sees it; without a stored [NotifCell.rank] the rank follows from the cell's flags. */
    private fun candidate(c: NotifCell): DevicePriority.Candidate {
        val r = c.rank
        return DevicePriority.Candidate(
            deviceId = c.deviceId, name = c.name, level = c.level,
            low = r == DevicePriority.Rank.LOW || (r == null && c.low),
            charging = r == DevicePriority.Rank.CHARGING || (r == null && c.charging && !c.full),
            stale = r == DevicePriority.Rank.NOT_CONNECTED || (r == null && c.stale),
            justFull = r == DevicePriority.Rank.JUST_FULL, fastDrain = r == DevicePriority.Rank.DRAINING_FAST,
            seenMs = c.seenMs,
        )
    }

    /**
     * The priority order, the same [DevicePriority] the widgets use: just full on the charger, low, draining fast, charging, other
     * connected devices (each rank lowest level first), then the devices not connected, newest first. Ties keep name order.
     * Overflow drops from the end.
     */
    fun prioritise(cells: List<NotifCell>): List<NotifCell> = DevicePriority.order(cells, ::candidate)

    /**
     * How many cells fit: up to [NotifLayout.maxSlots] slots. A device with no level adds a neutral cell
     * ("2 with no level"); beyond the slots the last cell is the neutral "+N more" ([MoreCell]) and the
     * cells that did not fit are named in it. Four or more slots take two columns where the layout allows.
     */
    fun plan(set: CellSet, layout: NotifLayout): CellPlan {
        val slots = layout.maxSlots
        val wanted = set.cells.size + if (set.noLevelNames.isNotEmpty()) 1 else 0
        val plan = if (wanted <= slots) {
            CellPlan(set.cells, if (set.noLevelNames.isNotEmpty()) MoreCell(emptyList(), set.noLevelNames) else null, 1)
        } else {
            CellPlan(set.cells.take(slots - 1), MoreCell(set.cells.drop(slots - 1).map { it.name }, set.noLevelNames), 1)
        }
        return plan.copy(columns = if (layout.twoColumns && plan.slots >= TWO_COLUMNS_FROM) 2 else 1)
    }
}

/**
 * The height of the expanded view (HANDOVER §6, budget [LIMIT_DP] dp), computed from the same numbers the
 * layouts use, so a test can hold every font scale and cell count inside it. Linear text scaling is
 * assumed; Android 14's non-linear scaling of larger text only makes it smaller. Line heights are the
 * boards' unitless multipliers (14sp 1.43, 13sp 1.38, 12sp 1.34, 17sp and 11sp 1.3).
 *
 * The strip is [STRIP_DP] (45, a plot of about 18 dp: 45 minus 4 above and 23 for the two strips) under 1.15 text and
 * [STRIP_COMPACT_DP] (40, a plot of about 13 dp) from 1.15 on. At 100% with three rows of two-line cells (padding 3 above and
 * below the text, so a cell is 40 dp): head 52 + strip 51 + marks (2 + 16.1) + cells (6 above the first row + 3 rows x 40.0 +
 * 2 gaps x 3) = 52 + 45 + 18.1 + 132 = 247.1 dp. With the old 4 dp cell padding it would be 259 dp, so the padding gave the
 * 11 dp the taller strip needed. At 130% the cells are one line and the strip is 40: 59.4 + 40 + 22.9 + 6 + 3 x 31.3 + 6 = 228 dp.
 * At 200% there is no strip: 84.8 + 6 + 3 x 43.9 + 6 = 228 dp. Between 1.02 and 1.15 the stat line drops first and the strip keeps
 * its 45 dp.
 */
object NotifBudget {
    /** What the expanded view must stay inside, dp. Measured on an Android 15 emulator: the system shows 248 dp of the custom view (a third cell row measured 256 dp content as clipped by about 6 dp), so the limit is 248, not 256. */
    const val LIMIT_DP = 248.0

    /** The head row's minimum height, dp. */
    const val HEAD_MIN_DP = 52.0

    /** The strip's height under 1.15 text ([NotificationStrip.HEIGHT_DP] in the phone module), dp: a plot of about 18 dp. */
    const val STRIP_DP = 45.0

    /** The strip's height from 1.15 text on ([NotificationStrip.COMPACT_HEIGHT_DP]), dp: a plot of about 13 dp. */
    const val STRIP_COMPACT_DP = 40.0

    /** The strip at [fontScale]: the tall one while the text is under [NotifLayout.FONT_130], else the compact one. */
    fun stripDp(fontScale: Float): Double = if (fontScale < NotifLayout.FONT_130) STRIP_DP else STRIP_COMPACT_DP

    /** Gap above the first cell row (3 container + 3 row), dp. */
    const val CELLS_TOP_DP = 6.0

    /** Gap between cell rows and between columns, dp. */
    const val GAP_DP = 3.0

    /** Vertical padding of a cell, top plus bottom, dp. */
    const val CELL_PADDING_DP = 6.0

    /** Cell minimum height with its second line, and without it, dp. */
    const val CELL_MIN_DP = 38.0
    const val CELL_MIN_ONE_LINE_DP = 30.0

    /** Line height of a text of [sp] with a multiplier, scaled by [fontScale]. */
    private fun line(sp: Double, multiplier: Double, fontScale: Float) = sp * fontScale * multiplier

    /** Head row: the title and the text line, or the block (number and label with its padding) if taller; never under 52. */
    fun headDp(fontScale: Float): Double = max(
        HEAD_MIN_DP,
        max(2 * line(14.0, 1.43, fontScale), line(17.0, 1.3, fontScale) + line(11.0, 1.3, fontScale) + 12.0),
    )

    /** The marks row under the strip: 2 above and one 12sp line. */
    fun marksDp(fontScale: Float): Double = 2.0 + line(12.0, 1.34, fontScale)

    /** One cell: its name line, its stat line when [stat], and padding; at least the minimum height. */
    fun cellDp(fontScale: Float, stat: Boolean): Double =
        max(
            if (stat) CELL_MIN_DP else CELL_MIN_ONE_LINE_DP,
            line(13.0, 1.38, fontScale) + (if (stat) line(12.0, 1.34, fontScale) else 0.0) + CELL_PADDING_DP,
        )

    /** The grid of [rows] rows, or the one-line hint when there are no devices ([rows] 0). */
    fun cellsDp(fontScale: Float, stat: Boolean, rows: Int): Double =
        if (rows <= 0) 2.0 + 2 * line(12.0, 1.34, fontScale)
        else CELLS_TOP_DP + rows * cellDp(fontScale, stat) + (rows - 1) * GAP_DP

    /**
     * Whether the strip, the marks and three rows of cells ([stat]: two-line cells) fit at [fontScale]: what keeps the
     * stat line under 1.15 (up to about 1.07) and the strip from 1.15 on (up to about 1.55).
     */
    fun fits(fontScale: Float, stat: Boolean): Boolean =
        headDp(fontScale) + stripDp(fontScale) + marksDp(fontScale) + cellsDp(fontScale, stat, rows = 3) <= LIMIT_DP

    /**
     * Most cell rows of one column that fit [LIMIT_DP] at [fontScale] (with the strip and marks when [strip]), at least 3
     * (the minimum layout) and at most [NotificationCells.MAX_SLOTS]: what the one-column layout (1.3 up to 1.7) uses as its slots.
     */
    fun maxRows(fontScale: Float, stat: Boolean, strip: Boolean): Int {
        val chart = if (strip) stripDp(fontScale) + marksDp(fontScale) else 0.0
        val free = LIMIT_DP - headDp(fontScale) - chart
        var rows = 3
        while (rows < NotificationCells.MAX_SLOTS && cellsDp(fontScale, stat, rows + 1) <= free) rows++
        return rows
    }

    /** The expanded view with [slots] cells (the "+N more" cell counts) at [fontScale]. */
    fun expandedDp(fontScale: Float, slots: Int): Double {
        val layout = NotifLayout.forFontScale(fontScale)
        val columns = if (layout.twoColumns && slots >= NotificationCells.TWO_COLUMNS_FROM) 2 else 1
        val rows = ceil(slots.coerceAtMost(layout.maxSlots) / columns.toDouble()).toInt()
        val chart = if (layout.strip) layout.stripDp + marksDp(fontScale) else 0.0
        return headDp(fontScale) + chart + cellsDp(fontScale, layout.cellStat, rows)
    }
}
