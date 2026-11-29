package com.rehansyed.batterysync.shared

import java.util.Locale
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
    /** Full and still on its charger. */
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
        for (s in NotificationRows.listed(others, nowMs)) {
            val cell = cellOf(s, nowMs, clock, units, extras[s.deviceId], signals)
            if (cell != null) cells += cell else noLevel += s.name
        }
        return CellSet(prioritise(cells), noLevel.sorted())
    }

    /** A device with no valid level has no cell. */
    private fun cellOf(s: BatteryState, now: Long, clock: (Long) -> String, units: DisplayUnits, extra: CellExtra?, signals: DevicePriority.Signals): NotifCell? {
        val row = NotificationRows.deviceRow(s, now)
        val level = row.level.takeIf { it in 0..100 } ?: return null
        val left = leftMinutes(s, row, now, extra)
        val stat = statFor(s, row, left, now, clock, units, wide = false)
        val wide = statFor(s, row, left, now, clock, units, wide = true)
        val spoken = listOf(s.name, "$level%", wide).filter { it.isNotEmpty() }.joinToString(", ")
            .replace("~", "about ").replace(" · ", ", ")
        val rank = DevicePriority.rankOf(
            DevicePriority.Candidate(
                deviceId = s.deviceId, name = s.name, level = level,
                low = !row.stale && row.family == DisplayRules.Family.LOW, charging = row.charging && !row.full, stale = row.stale,
                justFull = DevicePriority.justReachedFull(row.full, signals.fullSinceMs[s.deviceId], now),
                fastDrain = !row.stale && DevicePriority.isFastDrain(s, now, signals.baselinePctPerHour[s.deviceId]),
            ),
        )
        return NotifCell(
            s.deviceId, s.name, s.kind, level, row.family, row.charging, row.stale, row.full, row.showsStripes,
            DisplayRules.readingMs(s), stat, wide, spoken, rank,
        )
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
     * Line 2 of a cell. Not connected: its age ("2 h ago"). Earbuds: the other parts ("L 64% · case 41%").
     * The watch: "charging · full 19:55", wide "charging · +1.1% per min · full 19:55 · 29 °C"; on its charger and
     * full "full · on charger" (wide adds the temperature). Others: "full · on charger", "charging", "full", else
     * the time left "~1 h 45 min left" (with "low · " first when low), or "low".
     */
    private fun statFor(
        s: BatteryState, row: NotifRow, left: Pair<Int, Boolean>?, now: Long, clock: (Long) -> String, units: DisplayUnits, wide: Boolean,
    ): String {
        if (row.stale) return NotificationText.ago(row.line)
        if (s.kind == DeviceKind.EARBUDS) BudsText.status(s)?.let { return it }
        val leftText = left?.let { (m, approx) -> (if (approx) "~" else "") + NotificationText.minutesText(m) + " left" }
        if (s.kind == DeviceKind.WATCH) {
            val temp = if (wide) s.temperatureC?.let { UnitFormat.formatTempWhole(it, units.temp) } else null
            val parts = when {
                row.full -> listOf("full · on charger", temp)
                row.charging -> listOf("charging", if (wide) rate(s) else null, fullAt(s, now, clock), temp)
                else -> listOf(leftText, temp)
            }
            return parts.filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")
        }
        return when {
            row.full -> "full · on charger"
            row.charging -> "charging"
            row.level == 100 -> "full"
            row.family == DisplayRules.Family.LOW -> if (leftText != null) "low · $leftText" else "low"
            else -> leftText.orEmpty()
        }
    }

    /** "+1.1% per min": the watch's charge current over its measured capacity; null without both. */
    private fun rate(s: BatteryState): String? {
        val ma = s.currentMa?.takeIf { it > 0 } ?: return null
        val cap = s.capacityMah?.takeIf { it > 0 } ?: return null
        return "+%.1f%% per min".format(Locale.US, ma / cap * 100.0 / 60.0)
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
 * At 100% with three rows of two-line cells: head 52 + strip 40 + marks (2 + 16.1) + cells (6 above the first
 * row + 3 rows x 42.0 + 2 gaps x 3) = 52 + 40 + 18.1 + 138 = 248.1 dp; the board measured 249. At 130% the cells are
 * one line: 59.4 + 40 + 22.9 + 6 + 3 x 31.3 + 6 = 228 dp. At 200% there is no strip: 84.8 + 6 + 3 x 43.9 + 6 = 228 dp.
 */
object NotifBudget {
    /** What the expanded view must stay inside, dp. */
    const val LIMIT_DP = 256.0

    /** The head row's minimum height, dp. */
    const val HEAD_MIN_DP = 52.0

    /** The strip's bitmap height ([NotificationStrip.HEIGHT_DP] in the phone module), dp. */
    const val STRIP_DP = 40.0

    /** Gap above the first cell row (3 container + 3 row), dp. */
    const val CELLS_TOP_DP = 6.0

    /** Gap between cell rows and between columns, dp. */
    const val GAP_DP = 3.0

    /** Vertical padding of a cell, top plus bottom, dp. */
    const val CELL_PADDING_DP = 8.0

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
        headDp(fontScale) + STRIP_DP + marksDp(fontScale) + cellsDp(fontScale, stat, rows = 3) <= LIMIT_DP

    /**
     * Most cell rows of one column that fit [LIMIT_DP] at [fontScale] (with the strip and marks when [strip]), at least 3
     * (the minimum layout) and at most [NotificationCells.MAX_SLOTS]: what the one-column layout (1.3 up to 1.7) uses as its slots.
     */
    fun maxRows(fontScale: Float, stat: Boolean, strip: Boolean): Int {
        val chart = if (strip) STRIP_DP + marksDp(fontScale) else 0.0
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
        val chart = if (layout.strip) STRIP_DP + marksDp(fontScale) else 0.0
        return headDp(fontScale) + chart + cellsDp(fontScale, layout.cellStat, rows)
    }
}
