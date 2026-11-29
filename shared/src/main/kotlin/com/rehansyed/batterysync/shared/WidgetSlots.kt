package com.rehansyed.batterysync.shared

/**
 * The space budget of a widget: each drawn row takes one slot, so a split earbuds trio (Left, Case, Right)
 * takes up to three and a pair two. [select] picks what fits, in display order.
 */
object WidgetSlots {
    /** Slots on [size]. [rowPills] is how many pills the 4x1 row has room for (1..4). The hero's phone tile is one slot. */
    fun slots(size: WidgetSizeClass, rowPills: Int = 4): Int = when (size) {
        WidgetSizeClass.ONE, WidgetSizeClass.SMALL -> 1
        WidgetSizeClass.PAIR -> 2
        WidgetSizeClass.ROW -> rowPills.coerceIn(1, 4)
        WidgetSizeClass.GRID, WidgetSizeClass.HERO, WidgetSizeClass.TALL -> 4
    }

    /**
     * The rows a widget of [size] draws, at most [slots] of them. A split earbuds group is taken whole or not
     * at all: when it does not fit, that device falls back to its combined rows so it still shows; a device
     * that fits nowhere is skipped and later ones may fill the room. The pair puts the phone first, then the watch.
     */
    fun select(
        states: List<BatteryState>,
        nowMs: Long,
        lowLevel: Int,
        mode: EarbudsMode,
        size: WidgetSizeClass,
        rowPills: Int = 4,
    ): List<WidgetRow> {
        val budget = slots(size, rowPills)
        var rows = WidgetRows.build(states, nowMs, lowLevel, mode)
        if (size == WidgetSizeClass.PAIR) {
            rows = rows.sortedBy { when (it.kind) { DeviceKind.PHONE -> 0; DeviceKind.WATCH -> 1; else -> 2 } }
        }
        if (mode == EarbudsMode.COMBINED) return rows.take(budget)
        val out = ArrayList<WidgetRow>(budget)
        val seen = HashSet<String>()
        var left = budget
        for (r in rows) {
            if (left == 0) break
            if (!r.grouped) {
                out += r; left--
                continue
            }
            if (!seen.add(r.deviceId)) continue
            val group = rows.filter { it.grouped && it.deviceId == r.deviceId }
            if (group.size <= left) {
                out += group; left -= group.size
            } else {
                val state = states.firstOrNull { it.deviceId == r.deviceId } ?: continue
                val fallback = WidgetRows.build(listOf(state), nowMs, lowLevel, EarbudsMode.COMBINED).take(left)
                out += fallback; left -= fallback.size
            }
        }
        return out
    }
}
