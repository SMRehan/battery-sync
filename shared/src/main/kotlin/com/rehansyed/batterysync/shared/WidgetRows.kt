package com.rehansyed.batterysync.shared

/** Which part of a device a widget row shows. Earbuds split into left and right when their levels differ. */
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
) {
    /** Unique per row: a device id, plus the part for split earbuds. */
    val rowId: String get() = if (part == WidgetPart.WHOLE) deviceId else "$deviceId#${part.name}"
}

/**
 * Turns stored device states into the rows every widget size draws from, following the display
 * rules: the phone first, then connected before not connected, then lowest first; earbuds merge
 * (lower of the two) when left and right are within [DisplayRules.BUDS_MERGE_MAX_GAP]; the case
 * appears only when it is low; charging is drawn only for a live reading.
 */
object WidgetRows {
    /** At most this many rows on any widget. */
    const val MAX_ROWS = 4

    fun build(
        states: List<BatteryState>,
        nowMs: Long,
        lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL,
    ): List<WidgetRow> {
        val candidates = states.flatMap { expand(it, lowLevel, nowMs) }
        // Order with the shared rule by giving every row a state of its own.
        val synthetic = candidates.associateBy { it.rowId }
        val ordered = DisplayRules.order(candidates.map { it.state.copy(deviceId = it.rowId) }, nowMs)
        return ordered.mapNotNull { s ->
            val c = synthetic[s.deviceId] ?: return@mapNotNull null
            val family = DisplayRules.family(s, nowMs, lowLevel)
            val charging = DisplayRules.displayCharging(s, nowMs)
            val link = DeviceStatusText.link(s, nowMs)
            val status = when {
                link == DeviceStatusText.Link.IN_CASE -> WidgetStatus.IN_CASE
                link == DeviceStatusText.Link.NEARBY -> WidgetStatus.NEARBY
                link == DeviceStatusText.Link.NOT_CONNECTED -> WidgetStatus.NOT_CONNECTED
                charging -> WidgetStatus.CHARGING
                family == DisplayRules.Family.LOW -> WidgetStatus.LOW
                else -> WidgetStatus.NONE
            }
            val deviceStripes = ChargingFill.shows(status == WidgetStatus.CHARGING, s.level)
            val stripes = when (c.part) {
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
                full = charging && c.state.chargeState == ChargeState.FULL,
                ageMs = DisplayRules.ageMs(s, nowMs), showsAge = DisplayRules.showsAge(s, nowMs),
                left = c.left, right = c.right, case = c.case, state = c.state, stripes = stripes,
                // The phone's own current, on a live reading only (same freshness rule as the phone card); never 0.
                currentMa = if (c.kind == DeviceKind.PHONE && c.part == WidgetPart.WHOLE && !DisplayRules.isStale(s, nowMs)) s.currentMa?.takeIf { it != 0 } else null,
                voltageMv = if (c.kind == DeviceKind.PHONE && c.part == WidgetPart.WHOLE) s.voltageMv else null,
            )
        }
    }

    /** Candidate rows for one device, before ordering. [WidgetRow.state] carries the row's own level. */
    private fun expand(state: BatteryState, lowLevel: Int, nowMs: Long): List<Candidate> {
        if (state.kind != DeviceKind.EARBUDS) {
            return if (state.level in 0..100) listOf(Candidate(state, WidgetPart.WHOLE)) else emptyList()
        }
        val l = state.leftLevel?.takeIf { it in 0..100 }
        val r = state.rightLevel?.takeIf { it in 0..100 }
        val c = state.caseLevel?.takeIf { it in 0..100 }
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

    private class Candidate(
        val state: BatteryState,
        val part: WidgetPart,
        val left: Int? = null,
        val right: Int? = null,
        val case: Int? = null,
    ) {
        val deviceId: String get() = state.deviceId
        val name: String get() = state.name
        val kind: DeviceKind get() = state.kind
        val rowId: String get() = if (part == WidgetPart.WHOLE) deviceId else "$deviceId#${part.name}"
    }
}
