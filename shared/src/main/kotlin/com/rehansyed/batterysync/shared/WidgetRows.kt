package com.rehansyed.batterysync.shared

/** Which part of a device a widget row shows. Earbuds split into left and right when their levels differ, or always in [EarbudsMode.SPLIT]. */
enum class WidgetPart { WHOLE, LEFT, RIGHT, CASE }

/** The badge on a widget row's icon (DESIGN.md "state lives in the icon"). */
enum class WidgetStatus { NONE, CHARGING, LOW, NOT_CONNECTED, IN_CASE, NEARBY }

/**
 * One pill or square on a home-screen widget.
 *
 * @property left,right,case Levels of a merged earbuds row (for its line and description); null otherwise.
 * @property full A charged device still on its charger.
 * @property currentMa,voltageMv The phone row's live current (positive = charging) and voltage; the current is
 *   null when unknown, 0 or stale. Null on every other row.
 * @property stripes The fill is the charging stripes: the device charges on a live reading, or for an earbuds part
 *   its own charging flag is true ([BudsPartFill]); never at 100 %.
 * @property grouped One part (Left, Case or Right) of an earbuds device drawn in [EarbudsMode.SPLIT]: its rows sit
 *   together in physical order and the slot budget treats them as one group ([WidgetSlots]).
 * @property source Where this device's reading reaches the phone from ([ConnectionSource]): the renderer draws its glyph and
 *   speaks it in the description when the cell has room.
 */
data class WidgetRow(
    val deviceId: String,
    val name: String,
    val kind: DeviceKind,
    val part: WidgetPart,
    val level: Int,
    val family: DisplayRules.Family,
    val status: WidgetStatus,
    val full: Boolean,
    val ageMs: Long,
    val showsAge: Boolean,
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
    val state: BatteryState,
    val stripes: Boolean = false,
    val currentMa: Int? = null,
    val voltageMv: Int? = null,
    val grouped: Boolean = false,
    val source: ConnectionSource = ConnectionSource.DirectBluetooth,
    /** On power and holding below 100 % ([ChargeDisplay.Kind.PLUGGED]): [status] is CHARGING and [full] is true (the plug glyph), but the words are "Plugged in", not "Full". */
    val plugged: Boolean = false,
) {
    /** Unique per row: a device id, plus the part for split earbuds. */
    val rowId: String get() = if (part == WidgetPart.WHOLE) deviceId else "$deviceId#${part.name}"
}

/**
 * Turns stored device states into the rows every widget size draws from, following the display
 * rules: the phone first, then connected before not connected, then lowest first; earbuds merge
 * (lower of the two) when left and right are within [DisplayRules.BUDS_MERGE_MAX_GAP]; the case
 * appears only when it is low; charging is drawn only for a live reading.
 *
 * A device never disappears: one whose reading is stale ([DisplayRules.isStale]) gets one greyed row (family STALE,
 * status NOT_CONNECTED, with its age), ordered after the connected ones. An earbuds part with no current reading
 * ([WidgetParts.level]) still gets no row of its own.
 */
object WidgetRows {
    /** At most this many rows on any widget. */
    const val MAX_ROWS = 4

    fun build(
        states: List<BatteryState>,
        nowMs: Long,
        lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL,
        earbuds: EarbudsMode = EarbudsMode.COMBINED,
    ): List<WidgetRow> {
        val candidates = states.flatMap { expand(it, lowLevel, nowMs, earbuds) }
        val macName = ConnectionSource.macNameOf(states)
        // Order with the shared rule by giving every row a state of its own.
        val synthetic = candidates.associateBy { it.rowId }
        val ordered = DisplayRules.order(candidates.map { it.state.copy(deviceId = it.rowId) }, nowMs)
        val rows = ordered.mapNotNull { s ->
            val c = synthetic[s.deviceId] ?: return@mapNotNull null
            val family = DisplayRules.family(s, nowMs, lowLevel)
            // A split part charges by its own flag (a bud in its case is not linked, yet its flag is live); other rows by the device.
            // Every part row (split or not) uses its OWN state: a low case is red even while a bud charges.
            val ownPart = c.part != WidgetPart.WHOLE
            val charging = if (ownPart) c.partCharging else DisplayRules.displayCharging(s, nowMs)
            // The case is never "in case" or "nearby": that badge belongs to the buds.
            val plugged = !ownPart && DisplayRules.displayPlugged(s, nowMs)
            // A stale reading is "not connected" on a widget whatever its link flag says (greyed, with its age).
            val link = when {
                DisplayRules.isStale(s, nowMs) -> DeviceStatusText.Link.NOT_CONNECTED
                c.part == WidgetPart.CASE -> DeviceStatusText.Link.CONNECTED
                else -> DeviceStatusText.link(s, nowMs)
            }
            val status = when {
                c.grouped && charging -> WidgetStatus.CHARGING
                link == DeviceStatusText.Link.IN_CASE -> WidgetStatus.IN_CASE
                link == DeviceStatusText.Link.NEARBY -> WidgetStatus.NEARBY
                link == DeviceStatusText.Link.NOT_CONNECTED -> WidgetStatus.NOT_CONNECTED
                charging || plugged -> WidgetStatus.CHARGING
                family == DisplayRules.Family.LOW -> WidgetStatus.LOW
                else -> WidgetStatus.NONE
            }
            // One decision for the text and the fill: full on the charger is flat with "Full · on charger", never stripes.
            val display = ChargeDisplay.of(s.level, charging, true, c.state.chargeState == ChargeState.FULL, plugged)
            val full = ChargeDisplay.plug(display)
            val deviceStripes = ChargingFill.shows(status == WidgetStatus.CHARGING, s.level) && !full
            val stripes = if (c.grouped || c.wholeBuds) c.partStripes else when (c.part) {
                WidgetPart.LEFT -> BudsPartFill.of(s.level, s.leftCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.RIGHT -> BudsPartFill.of(s.level, s.rightCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.CASE -> BudsPartFill.of(s.level, s.caseCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.WHOLE ->
                    if (c.left != null && c.right != null) BudsPartFill.merged(s, s.level, nowMs, deviceStripes)
                    else if (deviceStripes) PartFill.CHARGING_STRIPES else PartFill.SOLID
            } == PartFill.CHARGING_STRIPES
            WidgetRow(
                deviceId = c.deviceId, name = WidgetLabel.of(c.name), kind = c.kind, part = c.part, level = s.level,
                family = family, status = status,
                full = full, plugged = display == ChargeDisplay.Kind.PLUGGED,
                ageMs = DisplayRules.ageMs(s, nowMs), showsAge = DisplayRules.showsAge(s, nowMs),
                left = c.left, right = c.right, case = c.case, state = c.state, stripes = stripes, grouped = c.grouped,
                source = ConnectionSource.of(c.state, macName),
                // The phone's own current, on a live reading only (same freshness rule as the phone card); never 0.
                currentMa = if (c.kind == DeviceKind.PHONE && c.part == WidgetPart.WHOLE && !DisplayRules.isStale(s, nowMs)) s.currentMa?.takeIf { it != 0 } else null,
                voltageMv = if (c.kind == DeviceKind.PHONE && c.part == WidgetPart.WHOLE) s.voltageMv else null,
            )
        }
        return if (earbuds == EarbudsMode.SPLIT) cluster(rows) else rows
    }

    /** Gathers each split earbuds group at its first row's place, in physical order (Left, Case, Right). */
    private fun cluster(rows: List<WidgetRow>): List<WidgetRow> {
        val out = ArrayList<WidgetRow>(rows.size)
        val done = HashSet<String>()
        for (r in rows) {
            if (!r.grouped) { out += r; continue }
            if (!done.add(r.deviceId)) continue
            out += rows.filter { it.grouped && it.deviceId == r.deviceId }.sortedBy { PART_ORDER.indexOf(it.part) }
        }
        return out
    }

    private val PART_ORDER = listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT)

    /**
     * Candidate rows for one device, before ordering. [WidgetRow.state] carries the row's own level.
     * A stale device gives one greyed whole row (earbuds too, never split into parts); an earbuds part with no
     * current reading ([WidgetParts.level]) is left out of every mode.
     */
    private fun expand(state: BatteryState, lowLevel: Int, nowMs: Long, mode: EarbudsMode): List<Candidate> {
        if (DisplayRules.isStale(state, nowMs) || state.kind != DeviceKind.EARBUDS) {
            return if (state.level in 0..100) listOf(Candidate(state, WidgetPart.WHOLE)) else emptyList()
        }
        // Earbuds below: live readings only.
        val l = WidgetParts.level(state, BudPart.LEFT, nowMs)
        val r = WidgetParts.level(state, BudPart.RIGHT, nowMs)
        val c = WidgetParts.level(state, BudPart.CASE, nowMs)
        if (mode == EarbudsMode.SPLIT && (l != null || r != null || c != null)) {
            // Left, Case, Right: one cell per reporting part, each with its own fill and charging stripes.
            return listOf(BudPart.LEFT to l, BudPart.CASE to c, BudPart.RIGHT to r).mapNotNull { (part, level) ->
                level?.let { ownPart(state, part, it, nowMs, grouped = true) }
            }
        }
        // Combined mode is always ONE tile, showing the most critical live part: a low part first (the lowest of them, a bud
        // before the case on a tie), else the lowest bud. A case that is not low never displaces the buds.
        val low = listOfNotNull(l?.let { BudPart.LEFT to it }, r?.let { BudPart.RIGHT to it }, c?.let { BudPart.CASE to it })
            .filter { it.second <= lowLevel }
        val critical = low.minByOrNull { it.second }
        if (critical?.first == BudPart.CASE) {
            val own = ownPart(state, BudPart.CASE, critical.second, nowMs, grouped = false)
            return listOf(Candidate(own.state, WidgetPart.CASE, l, r, c, partCharging = own.partCharging, partStripes = own.partStripes))
        }
        val bud = critical ?: listOfNotNull(l?.let { BudPart.LEFT to it }, r?.let { BudPart.RIGHT to it }).minByOrNull { it.second }
        val device = state.level.takeIf { it in 0..100 }
        val level = bud?.second ?: device ?: c ?: return emptyList()
        // Charging is the shown bud's own flag (either bud's when both sit at the same level), live readings only.
        val shownParts = if (bud == null) emptyList() else listOf(BudPart.LEFT to l, BudPart.RIGHT to r).filter { it.second == level }.map { it.first }
        val budCharging = shownParts.any { BudsPartFill.charging(state, it, nowMs) }
        val shown = state.copy(level = level, chargeState = if (budCharging) ChargeState.CHARGING else state.chargeState)
        return listOf(Candidate(shown, WidgetPart.WHOLE, l, r, c, wholeBuds = true, partStripes = budCharging && level < 100))
    }

    /**
     * One part row (a split cell, or a lone bud or the case in the combined layout): its level and its OWN charge state, from
     * its own flag ([BudsPartFill]), never another part's. A full bud on its charger is FULL, a flat case is DISCHARGING.
     */
    private fun ownPart(state: BatteryState, part: BudPart, level: Int, nowMs: Long, grouped: Boolean): Candidate {
        val deviceCharging = DisplayRules.displayCharging(state, nowMs)
        val flag = BudsPartFill.flag(state, part)
        // The flag wins; with none reported the part follows a device that is charging on a live reading.
        val charging = flag ?: deviceCharging
        val fill = BudsPartFill.of(level, flag, live = true, deviceCharging = deviceCharging)
        val chargeState = when {
            !charging -> ChargeState.DISCHARGING
            level >= 100 -> ChargeState.FULL
            else -> ChargeState.CHARGING
        }
        val widgetPart = when (part) { BudPart.LEFT -> WidgetPart.LEFT; BudPart.RIGHT -> WidgetPart.RIGHT; BudPart.CASE -> WidgetPart.CASE }
        return Candidate(
            state.copy(level = level, chargeState = chargeState), widgetPart,
            grouped = grouped, partCharging = charging, partStripes = fill == PartFill.CHARGING_STRIPES,
        )
    }

    private class Candidate(
        val state: BatteryState,
        val part: WidgetPart,
        val left: Int? = null,
        val right: Int? = null,
        val case: Int? = null,
        val grouped: Boolean = false,
        val partCharging: Boolean = false,
        val partStripes: Boolean = false,
        /** The one combined earbuds tile (any bud reporting, or the device level). */
        val wholeBuds: Boolean = false,
    ) {
        val deviceId: String get() = state.deviceId
        val name: String get() = state.name
        val kind: DeviceKind get() = state.kind
        val rowId: String get() = if (part == WidgetPart.WHOLE) deviceId else "$deviceId#${part.name}"
    }
}
