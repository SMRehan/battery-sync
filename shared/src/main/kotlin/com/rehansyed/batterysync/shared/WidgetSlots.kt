package com.rehansyed.batterysync.shared

/** One cell a widget draws. */
sealed interface WidgetCell {
    /**
     * One device (or one earbuds part when it is the only one reporting, or a combined earbuds cell). [rank] is why it is on the
     * widget ([DevicePriority.Rank]: just full, low, draining fast, charging, connected): the second line says it ([WidgetSecondLine]).
     */
    data class Single(val row: WidgetRow, val rank: DevicePriority.Rank = DevicePriority.Rank.CONNECTED) : WidgetCell

    /** Earbuds as three mini-cells L · C · R in one slot: two or three reporting parts, physical order. */
    data class Split(val deviceId: String, val name: String, val parts: List<WidgetRow>) : WidgetCell

    /** The neutral "+N" in the last slot; [hidden] are the devices that did not fit (for its content description). */
    data class More(val hidden: List<WidgetRow>) : WidgetCell {
        val count: Int get() = hidden.size
    }
}

/** A [cell] with the number of columns it covers (a split pair covers 2 where the widget has them). */
data class WidgetPlaced(val cell: WidgetCell, val span: Int)

/**
 * What a widget draws: [rows] of cells, top to bottom, each row start to end. The 4x1 row, the small widgets and the hero
 * are one row per slot group, the 2-column layouts have up to two cells per row (a split pair is alone on its row), the tall
 * list one cell per row. An empty plan means there is nothing reporting: the widget shows its empty state.
 */
data class WidgetPlan(
    val rows: List<List<WidgetPlaced>>,
    val columns: Int,
    val phoneShown: Boolean,
    /** The phone is on the widget's device list but was left out to make room (or by [PhonePolicy.NEVER] is simply not counted here). */
    val phoneDropped: Boolean,
    /** Split earbuds were asked for but this widget had to draw them combined. */
    val splitFellBack: Boolean,
) {
    val isEmpty: Boolean get() = rows.isEmpty()

    /** Every cell in drawing order. */
    val cells: List<WidgetCell> get() = rows.flatMap { r -> r.map { it.cell } }
}

/** The grid of one widget size: how many columns a row has, how many slots in all, and what a split pair covers. */
data class WidgetGeometry(
    val columns: Int,
    val capacity: Int,
    /** Columns a split earbuds group covers: 2 where a pair needs two slots, 1 in the tall column. */
    val splitSpan: Int,
    /** Whether this size can draw L · C · R at all (1x1, the pair and the hero draw earbuds combined). */
    val splits: Boolean,
) {
    val maxRows: Int get() = capacity / columns
}

/** Which devices a widget may draw, from its [DeviceChoice]. The phone always passes: [PhonePolicy] decides about it. */
object WidgetDevices {
    fun filter(states: List<BatteryState>, choice: DeviceChoice): List<BatteryState> =
        states.filter { it.kind == DeviceKind.PHONE || choice.allows(it.deviceId) }
}

/**
 * The slot allocator (HANDOVER.md section 7, "Round 4 density", and "Smart widgets", Round 5). Slots per size: 4x1 row 5 (icon over
 * %), 4x2 wide 6 in two columns, 2x3 tall 6 in one column, 2x2 grid 4 in two columns, 2x1 small 2, 1x1 1, pair 2, hero 4 (tile + 3 pills).
 *
 * Order: [DevicePriority] (just full on the charger, low, draining fast, charging, other connected lowest first, not connected),
 * the same list the notification uses. The host phone has the lowest priority of all ([DevicePriority.comparator] puts it last): with
 * [PhonePolicy.WHEN_ROOM] it is drawn last ([phoneFirst] sizes, the small widgets, the pair and the hero tile, keep it first) only while
 * everything fits and is the first thing dropped when slots are short; [PhonePolicy.ALWAYS] keeps it. What gives way when space is short, in order: the phone's current (the sizes without room for it never
 * draw it, see [WidgetCurrentRule]), the phone (its level is in the status bar), split earbuds fall back to combined in
 * that widget, the last slot becomes "+N". A split earbuds group is never cut to fewer parts. Small widgets (1x1, 2x1) show
 * other devices rather than the phone whenever another device exists and have no "+N". [PhonePolicy.ALWAYS] keeps the phone
 * and drops devices first; [PhonePolicy.NEVER] removes it.
 */
object WidgetSlots {
    /** The 4x1 row never draws more than this many slots. */
    const val MAX_ROW_SLOTS = 5

    /** A 4x1 slot needs this much width, and slots sit 4dp apart in a row padded 6dp each side (cells inset 8dp in all). */
    private const val ROW_SLOT_MIN_DP = 56
    private const val GAP_DP = 4
    private const val ROW_PADDING_DP = 12

    /** The sizes that lead with the phone: the hero's big tile, the phone-and-watch pair and the small widgets. Everywhere else the phone is last. */
    fun phoneFirst(size: WidgetSizeClass): Boolean = when (size) {
        WidgetSizeClass.ONE, WidgetSizeClass.SMALL, WidgetSizeClass.PAIR, WidgetSizeClass.HERO -> true
        else -> false
    }

    /** How many slots the 4x1 row has at [widthDp] (1..[MAX_ROW_SLOTS]). */
    fun rowSlotsFor(widthDp: Int): Int = ((widthDp - ROW_PADDING_DP + GAP_DP) / (ROW_SLOT_MIN_DP + GAP_DP)).coerceIn(1, MAX_ROW_SLOTS)

    /** The narrowest widget width (dp) at which the 4x1 row has [slots] slots: the inverse of [rowSlotsFor]. */
    fun rowWidthDp(slots: Int): Int = slots * (ROW_SLOT_MIN_DP + GAP_DP) + ROW_PADDING_DP - GAP_DP

    fun geometry(size: WidgetSizeClass, rowSlots: Int = MAX_ROW_SLOTS): WidgetGeometry = when (size) {
        WidgetSizeClass.ONE -> WidgetGeometry(columns = 1, capacity = 1, splitSpan = 2, splits = false)
        WidgetSizeClass.SMALL -> WidgetGeometry(columns = 2, capacity = 2, splitSpan = 2, splits = true)
        WidgetSizeClass.PAIR -> WidgetGeometry(columns = 2, capacity = 2, splitSpan = 2, splits = false)
        WidgetSizeClass.ROW -> rowSlots.coerceIn(1, MAX_ROW_SLOTS).let { WidgetGeometry(columns = it, capacity = it, splitSpan = 2, splits = it >= 2) }
        WidgetSizeClass.WIDE -> WidgetGeometry(columns = 2, capacity = 6, splitSpan = 2, splits = true)
        // Round 5: the 2x2 has four slots (two rows of two); a cell there is icon and percentage only.
        WidgetSizeClass.GRID -> WidgetGeometry(columns = 2, capacity = 4, splitSpan = 2, splits = true)
        WidgetSizeClass.TALL -> WidgetGeometry(columns = 1, capacity = 6, splitSpan = 1, splits = true)
        WidgetSizeClass.HERO -> WidgetGeometry(columns = 1, capacity = 4, splitSpan = 1, splits = false)
    }

    /** Slots on [size]; [rowSlots] is how many the 4x1 row has room for (see [rowSlotsFor]). */
    fun slots(size: WidgetSizeClass, rowSlots: Int = MAX_ROW_SLOTS): Int = geometry(size, rowSlots).capacity

    /** The plan for one widget of [size] with its [settings]; [rowSlots] only matters for the 4x1 row. */
    fun plan(
        states: List<BatteryState>,
        nowMs: Long,
        lowLevel: Int,
        size: WidgetSizeClass,
        settings: WidgetSettings = WidgetSettings(),
        rowSlots: Int = MAX_ROW_SLOTS,
        signals: DevicePriority.Signals = DevicePriority.Signals.NONE,
        grid: WidgetGeometry? = null,
        hideAway: Boolean = false,
    ): WidgetPlan {
        // [grid] is the grid the one resizable widget has at its current size ([WidgetBuckets]); the fixed sizes use their own.
        val geo = grid ?: geometry(size, rowSlots)
        val chosen = WidgetDevices.filter(states, settings.devices)
        // The 2x1 pair is "phone and watch" by definition: the phone keeps its square unless the widget says Never.
        val policy = if (size == WidgetSizeClass.PAIR && settings.phone == PhonePolicy.WHEN_ROOM) PhonePolicy.ALWAYS else settings.phone
        val combined = items(WidgetRows.build(chosen, nowMs, lowLevel, EarbudsMode.COMBINED), geo, size, nowMs, signals, hideAway)
        val phone = combined.first?.takeUnless { policy == PhonePolicy.NEVER }
        // A column of squares (the 1x1 stretched to several rows) is a list like the others: the phone leads it.
        val smallRule = (size == WidgetSizeClass.ONE || size == WidgetSizeClass.SMALL) && geo.capacity <= 2 && policy == PhonePolicy.WHEN_ROOM
        val noMore = (size == WidgetSizeClass.ONE || size == WidgetSizeClass.SMALL || size == WidgetSizeClass.PAIR) && geo.capacity <= 2

        val flat = flat(phone, combined.second, geo, policy, smallRule, noMore, phoneFirst(size))
        val combinedPlaced = place(flat, geo) ?: flat.chunked(geo.columns).map { it }
        var fellBack = false
        if (settings.earbuds == EarbudsMode.SPLIT && geo.splits) {
            val split = items(WidgetRows.build(chosen, nowMs, lowLevel, EarbudsMode.SPLIT), geo, size, nowMs, signals, hideAway).second
            if (split.any { it.cell is WidgetCell.Split }) {
                // Phone and split earbuds, then the phone dropped; ALWAYS never drops it.
                val withPhone = if (phone == null) null else if (phoneFirst(size)) listOf(phone) + split else split + phone
                val placed = (if (phone != null && !smallRule) place(withPhone!!, geo) else null)
                    ?: if (policy == PhonePolicy.ALWAYS && phone != null) null else place(split, geo)
                // Split earbuds only while they hide no more devices than the combined layout would: when space is low the earbuds go combined.
                if (placed != null && devicesShown(placed) >= devicesShown(combinedPlaced)) return finish(placed, geo, combined.first, policy)
                fellBack = true
            }
        }
        return finish(combinedPlaced, geo, combined.first, policy, fellBack)
    }

    /** How many devices a layout draws: every cell but "+N" (a split group is one device). */
    private fun devicesShown(placed: List<List<Item>>): Int = placed.sumOf { row -> row.count { it.cell !is WidgetCell.More } }

    // ---- internals ---------------------------------------------------------------------------------------------------

    private class Item(val cell: WidgetCell, val span: Int, val candidate: DevicePriority.Candidate?) {
        /** Not connected (or in case / nearby): drawn greyed after the connected ones. */
        fun isAway(): Boolean = candidate?.stale == true
    }

    private val PART_ORDER = listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT)

    /** The phone's item (or null) and the other items in [DevicePriority] order. */
    private fun items(rows: List<WidgetRow>, geo: WidgetGeometry, size: WidgetSizeClass, nowMs: Long, signals: DevicePriority.Signals, hideAway: Boolean = false): Pair<Item?, List<Item>> {
        val phoneRow = rows.firstOrNull { it.kind == DeviceKind.PHONE && it.part == WidgetPart.WHOLE }
        val rest = rows.filter { it !== phoneRow }
        val out = ArrayList<Item>()
        val done = HashSet<String>()
        for (r in rest) {
            if (!r.grouped) { out += single(r, nowMs, signals); continue }
            if (!done.add(r.deviceId)) continue
            val parts = rest.filter { it.grouped && it.deviceId == r.deviceId }.sortedBy { PART_ORDER.indexOf(it.part) }
            out += if (parts.size >= 2) Item(WidgetCell.Split(r.deviceId, r.name, parts), geo.splitSpan, candidate(parts, nowMs, signals)) else single(parts.single(), nowMs, signals)
        }
        var sorted = DevicePriority.order(out) { it.candidate!! }
        // The "hide disconnected devices" setting: a device that is not connected (greyed) is left out of the widget. The phone is always live.
        if (hideAway) sorted = sorted.filterNot { it.isAway() }
        // The 2x1 pair is phone and watch: the watch before anything else.
        if (size == WidgetSizeClass.PAIR) sorted = sorted.sortedBy { if ((it.cell as? WidgetCell.Single)?.row?.kind == DeviceKind.WATCH) 0 else 1 }
        return phoneRow?.let { single(it, nowMs, signals) } to sorted
    }

    private fun single(r: WidgetRow, nowMs: Long, signals: DevicePriority.Signals): Item {
        val c = candidate(listOf(r), nowMs, signals)
        return Item(WidgetCell.Single(r, c.rank), 1, c)
    }

    /** How [DevicePriority] sees the rows of one device (one row, or the parts of a split earbuds group). */
    private fun candidate(rows: List<WidgetRow>, nowMs: Long, signals: DevicePriority.Signals): DevicePriority.Candidate {
        val first = rows.first()
        val away = rows.all { it.status == WidgetStatus.NOT_CONNECTED || it.status == WidgetStatus.IN_CASE || it.status == WidgetStatus.NEARBY }
        return DevicePriority.Candidate(
            deviceId = first.deviceId, name = first.name, level = rows.minOf { it.level },
            low = rows.any { it.status == WidgetStatus.LOW || it.family == DisplayRules.Family.LOW },
            charging = rows.any { it.status == WidgetStatus.CHARGING && !it.full },
            stale = away, host = first.kind == DeviceKind.PHONE && first.deviceId == "phone",
            justFull = DevicePriority.justReachedFull(rows.any { it.full && !it.plugged }, signals.fullSinceMs[first.deviceId], nowMs),
            fastDrain = !away && DevicePriority.isFastDrain(first.state, nowMs, signals.baselinePctPerHour[first.deviceId]),
            seenMs = DisplayRules.readingMs(first.state),
        )
    }

    /**
     * The items a widget shows once split earbuds are off the table (all one slot each), with "+N" when they still do not fit. The
     * phone goes after the devices (it is the lowest priority) except on the [phoneFirst] sizes. With [PhonePolicy.ALWAYS] the phone
     * keeps its slot and the devices give way: the last slot is "+N", the one before it the phone.
     */
    private fun flat(phone: Item?, others: List<Item>, geo: WidgetGeometry, policy: PhonePolicy, smallRule: Boolean, noMore: Boolean, first: Boolean): List<Item> {
        val cap = geo.capacity
        fun withPhone(p: Item) = if (first) listOf(p) + others else others + p
        val items = when {
            phone == null -> others
            policy == PhonePolicy.ALWAYS -> withPhone(phone)
            // Small widgets show other devices rather than the phone while one is connected; with only not connected ones the phone leads and they follow.
            smallRule -> if (others.any { !it.isAway() }) others else listOf(phone) + others
            1 + others.size <= cap -> withPhone(phone)
            else -> others
        }
        if (items.size <= cap) return items
        if (noMore || cap < 2) return items.take(cap)
        if (phone != null && policy == PhonePolicy.ALWAYS && !first && cap >= 3) {
            val shown = others.take(cap - 2)
            val hidden = others.drop(cap - 2).mapNotNull { (it.cell as? WidgetCell.Single)?.row }
            return shown + phone + Item(WidgetCell.More(hidden), 1, null)
        }
        val hidden = items.drop(cap - 1).mapNotNull { (it.cell as? WidgetCell.Single)?.row }
        return items.take(cap - 1) + Item(WidgetCell.More(hidden), 1, null)
    }

    /**
     * Lays [items] out in rows of [WidgetGeometry.columns]. A split pair covers its span, so when it does not fit the rest of
     * a row a later single-slot item moves up into the hole. Null when the rows needed exceed what the size has.
     */
    private fun place(items: List<Item>, geo: WidgetGeometry): List<List<Item>>? {
        val queue = ArrayDeque(items)
        val rows = ArrayList<List<Item>>()
        var cur = ArrayList<Item>()
        var used = 0
        fun flush() {
            if (cur.isNotEmpty()) { rows += cur; cur = ArrayList(); used = 0 }
        }
        while (queue.isNotEmpty()) {
            val item = queue.removeFirst()
            if (item.span > geo.columns) return null
            if (used + item.span > geo.columns) {
                while (used < geo.columns) {
                    val i = queue.indexOfFirst { it.span == 1 }
                    if (i < 0) break
                    cur += queue.removeAt(i)
                    used++
                }
                flush()
            }
            cur += item
            used += item.span
        }
        flush()
        return if (rows.size <= geo.maxRows) rows else null
    }

    private fun finish(placed: List<List<Item>>, geo: WidgetGeometry, phone: Item?, policy: PhonePolicy, fellBack: Boolean = false): WidgetPlan {
        val rows = placed.map { r -> r.map { WidgetPlaced(it.cell, it.span.coerceAtMost(geo.columns)) } }
        val phoneRow = (phone?.cell as? WidgetCell.Single)?.row
        val shown = phoneRow != null && rows.any { r -> r.any { (it.cell as? WidgetCell.Single)?.row === phoneRow } }
        return WidgetPlan(rows, geo.columns, phoneShown = shown, phoneDropped = phoneRow != null && policy != PhonePolicy.NEVER && !shown, splitFellBack = fellBack)
    }
}
