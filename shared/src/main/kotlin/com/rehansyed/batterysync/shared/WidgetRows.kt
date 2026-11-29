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
 * Widgets draw only what is being reported: a device whose reading is stale ([DisplayRules.isStale]) and an
 * earbuds part with no current reading ([WidgetParts.level]) get no row at all, no dash and no greyed cell.
 * The app's own pages keep "not seen".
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
            val charging = if (c.grouped) c.partCharging else DisplayRules.displayCharging(s, nowMs)
            // The case is never "in case" or "nearby": that badge belongs to the buds.
            val link = if (c.grouped && c.part == WidgetPart.CASE) DeviceStatusText.Link.CONNECTED else DeviceStatusText.link(s, nowMs)
            val status = when {
                c.grouped && charging -> WidgetStatus.CHARGING
                link == DeviceStatusText.Link.IN_CASE -> WidgetStatus.IN_CASE
                link == DeviceStatusText.Link.NEARBY -> WidgetStatus.NEARBY
                link == DeviceStatusText.Link.NOT_CONNECTED -> WidgetStatus.NOT_CONNECTED
                charging -> WidgetStatus.CHARGING
                family == DisplayRules.Family.LOW -> WidgetStatus.LOW
                else -> WidgetStatus.NONE
            }
            // One decision for the text and the fill: full on the charger is flat with "Full · on charger", never stripes.
            val full = ChargeDisplay.of(s.level, charging, true, c.state.chargeState == ChargeState.FULL) == ChargeDisplay.Kind.FULL_ON_CHARGER
            val deviceStripes = ChargingFill.shows(status == WidgetStatus.CHARGING, s.level) && !full
            val stripes = if (c.grouped) c.partStripes else when (c.part) {
                WidgetPart.LEFT -> BudsPartFill.of(s.level, s.leftCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.RIGHT -> BudsPartFill.of(s.level, s.rightCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.CASE -> BudsPartFill.of(s.level, s.caseCharging, !DisplayRules.isStale(s, nowMs), deviceStripes)
                WidgetPart.WHOLE ->
                    if (c.left != null && c.right != null) BudsPartFill.merged(s, s.level, nowMs, deviceStripes)
                    else if (deviceStripes) PartFill.CHARGING_STRIPES else PartFill.SOLID
            } == PartFill.CHARGING_STRIPES
            WidgetRow(
                deviceId = c.deviceId, name = c.name, kind = c.kind, part = c.part, level = s.level,
                family = family, status = status,
                full = full,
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
     * Nothing is drawn for what is not reported: a stale device gives no rows, and an earbuds part with no
     * current reading ([WidgetParts.level]) is left out of every mode.
     */
    private fun expand(state: BatteryState, lowLevel: Int, nowMs: Long, mode: EarbudsMode): List<Candidate> {
        if (DisplayRules.isStale(state, nowMs)) return emptyList()
        if (state.kind != DeviceKind.EARBUDS) {
            return if (state.level in 0..100) listOf(Candidate(state, WidgetPart.WHOLE)) else emptyList()
        }
        val l = WidgetParts.level(state, BudPart.LEFT, nowMs)
        val r = WidgetParts.level(state, BudPart.RIGHT, nowMs)
        val c = WidgetParts.level(state, BudPart.CASE, nowMs)
        if (mode == EarbudsMode.SPLIT && (l != null || r != null || c != null)) {
            // Left, Case, Right: one cell per reporting part, each with its own fill and charging stripes.
            return listOf(BudPart.LEFT to l, BudPart.CASE to c, BudPart.RIGHT to r).mapNotNull { (part, level) ->
                level?.let { splitPart(state, part, it, nowMs) }
            }
        }
        val rows = mutableListOf<Candidate>()
        when {
            l != null && r != null -> {
                // Each bud's own charging flag decides the merge: a charging bud next to one that is not stays its own row.
                if (DisplayRules.mergeBuds(l, r, BudsPartFill.charging(state, BudPart.LEFT, nowMs), BudsPartFill.charging(state, BudPart.RIGHT, nowMs))) {
                    rows += Candidate(state.copy(level = minOf(l, r)), WidgetPart.WHOLE, l, r, c)
                } else {
                    rows += Candidate(state.copy(level = l), WidgetPart.LEFT)
                    rows += Candidate(state.copy(level = r), WidgetPart.RIGHT)
                }
            }
            l != null -> rows += Candidate(state.copy(level = l), WidgetPart.LEFT)
            r != null -> rows += Candidate(state.copy(level = r), WidgetPart.RIGHT)
            state.level in 0..100 -> rows += Candidate(state, WidgetPart.WHOLE, null, null, c)
        }
        if (c != null && c <= lowLevel) rows += Candidate(state.copy(level = c), WidgetPart.CASE)
        return rows
    }

    /** One part cell of [EarbudsMode.SPLIT]: its level, and its own charging from its own flag ([BudsPartFill]). */
    private fun splitPart(state: BatteryState, part: BudPart, level: Int, nowMs: Long): Candidate {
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
            grouped = true, partCharging = charging, partStripes = fill == PartFill.CHARGING_STRIPES,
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
    ) {
        val deviceId: String get() = state.deviceId
        val name: String get() = state.name
        val kind: DeviceKind get() = state.kind
        val rowId: String get() = if (part == WidgetPart.WHOLE) deviceId else "$deviceId#${part.name}"
    }
}
