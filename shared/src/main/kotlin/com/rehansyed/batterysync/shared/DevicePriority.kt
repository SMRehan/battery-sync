package com.rehansyed.batterysync.shared

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * The one order devices take for widget slots and notification cells (pure). Highest first:
 *
 * 1. [Rank.JUST_FULL]: reached 100 % on the charger less than [FULL_NUDGE_MS] ago (the "unplug" nudge);
 * 2. [Rank.LOW]: in the low family;
 * 3. [Rank.DRAINING_FAST]: draining faster than its own normal ([isFastDrain]);
 * 4. [Rank.CHARGING]: charging and not yet full (a charged device left plugged in after the nudge window counts as connected);
 * 5. [Rank.CONNECTED]: any other connected device;
 * 6. [Rank.NOT_CONNECTED]: stale or not connected (the widgets leave these out anyway).
 *
 * The host device (the phone the widget or notification is on) sorts after everything: it is the first to be dropped when
 * slots are short. Inside a rank the lowest level goes first, then the name; devices not connected go newest first.
 */
object DevicePriority {
    /** How long a device that reached 100 % on its charger keeps the top rank. */
    const val FULL_NUDGE_MS = 30 * 60_000L

    /**
     * Drain that counts as fast when a device has no baseline of its own yet, %/h: the same fixed rate the high-drain alert
     * uses until it has learned ([DrainRates.FIXED_PCT_PER_HOUR]).
     */
    const val DEFAULT_FAST_PCT_PER_HOUR = DrainRates.FIXED_PCT_PER_HOUR

    /** With a baseline, fast is above this multiple of it (and never closer than [DrainRates.MIN_MARGIN_PCT_PER_HOUR]). */
    const val FAST_RATIO = 1.5

    /** Discharge current above which a device that carries only a current (no %/h, no capacity) counts as draining fast, mA. */
    const val FAST_DISCHARGE_MA = 800

    /** The baseline is the device's own average over this long. */
    const val BASELINE_WINDOW_MS = 7 * 24 * 3_600_000L

    /** A baseline needs at least this many hours of discharging readings behind it, and this many points lost. */
    const val BASELINE_MIN_HOURS = 6.0
    const val BASELINE_MIN_DROP_POINTS = 5

    enum class Rank { JUST_FULL, LOW, DRAINING_FAST, CHARGING, CONNECTED, NOT_CONNECTED }

    /**
     * What the order needs beyond a state: when each device reached 100 % on its charger ([FullSince]) and each device's own
     * average drain over the last 7 days ([baselinePctPerHour]). Without an entry a device is not "just full" and uses the default fast rate.
     */
    data class Signals(
        val fullSinceMs: Map<String, Long> = emptyMap(),
        val baselinePctPerHour: Map<String, Double> = emptyMap(),
    ) {
        companion object {
            val NONE = Signals()
        }
    }

    /** One device as the order sees it. [seenMs] only orders devices that are [stale]. */
    data class Candidate(
        val deviceId: String,
        val name: String,
        val level: Int,
        val low: Boolean,
        val charging: Boolean,
        val stale: Boolean,
        val host: Boolean = false,
        val justFull: Boolean = false,
        val fastDrain: Boolean = false,
        val seenMs: Long = 0L,
    ) {
        val rank: Rank get() = rankOf(this)
    }

    fun rankOf(c: Candidate): Rank = when {
        c.stale -> Rank.NOT_CONNECTED
        c.justFull -> Rank.JUST_FULL
        c.low -> Rank.LOW
        c.fastDrain -> Rank.DRAINING_FAST
        c.charging -> Rank.CHARGING
        else -> Rank.CONNECTED
    }

    /** Whether a device that is [full] on its charger since [fullSinceMs] is still inside the nudge window at [nowMs]. */
    fun justReachedFull(full: Boolean, fullSinceMs: Long?, nowMs: Long): Boolean =
        full && fullSinceMs != null && nowMs - fullSinceMs in 0 until FULL_NUDGE_MS

    /** Whether the host device is the one this state describes: the phone the app runs on. */
    fun isHost(state: BatteryState): Boolean = state.kind == DeviceKind.PHONE && state.deviceId == "phone"

    /**
     * How fast [state] drains, %/h, positive: from [BatteryState.drainPctPerHour] (negative while draining, ignored once its reading
     * is older than [RateEstimator.STALE_MS]), else from a watch's discharge current over its measured capacity. Null when it does
     * not drain or nothing says how fast.
     */
    fun drainPctPerHour(state: BatteryState, nowMs: Long): Double? {
        val rate = state.drainPctPerHour
        if (rate != null) {
            val at = state.rateAtMs ?: state.timestampMs
            return if (RateEstimator.isStale(at, nowMs) || rate >= 0.0) null else -rate
        }
        val ma = state.currentMa ?: return null
        val cap = state.capacityMah?.takeIf { it > 0.0 } ?: return null
        return if (ma < 0) -ma / cap * 100.0 else null
    }

    /** The rate above which a drain of this device is fast: [baselinePctPerHour] (its own 7-day average) scaled, else the default. */
    fun fastThreshold(baselinePctPerHour: Double?): Double =
        if (baselinePctPerHour == null) DEFAULT_FAST_PCT_PER_HOUR
        else maxOf(baselinePctPerHour * FAST_RATIO, baselinePctPerHour + DrainRates.MIN_MARGIN_PCT_PER_HOUR)

    /** Draining faster than its baseline (or the default rate); a device with only a current uses [FAST_DISCHARGE_MA]. Never while charging. */
    fun isFastDrain(state: BatteryState, nowMs: Long, baselinePctPerHour: Double?): Boolean {
        if (state.isCharging) return false
        val rate = drainPctPerHour(state, nowMs)
        if (rate != null) return rate > fastThreshold(baselinePctPerHour)
        if (state.drainPctPerHour != null) return false
        val ma = state.currentMa ?: return false
        return state.capacityMah == null && ma < -FAST_DISCHARGE_MA
    }

    /**
     * The device's own average drain, %/h, over the stored [points] of the last [BASELINE_WINDOW_MS] before [nowMs]: points lost
     * over hours covered, counting only steps between two discharging readings at most [DrainRates.MAX_GAP_MS] apart. Null with
     * fewer than [BASELINE_MIN_HOURS] hours or [BASELINE_MIN_DROP_POINTS] points behind it.
     */
    fun baselinePctPerHour(points: List<ReadingPoint>, nowMs: Long): Double? {
        val sorted = points.filter { it.timestampMs in (nowMs - BASELINE_WINDOW_MS)..nowMs }.sortedBy { it.timestampMs }
        var hours = 0.0
        var drop = 0
        for ((a, b) in sorted.zipWithNext()) {
            if (a.charging || b.charging || b.timestampMs - a.timestampMs > DrainRates.MAX_GAP_MS || b.level > a.level) continue
            hours += (b.timestampMs - a.timestampMs) / 3_600_000.0
            drop += a.level - b.level
        }
        return if (hours >= BASELINE_MIN_HOURS && drop >= BASELINE_MIN_DROP_POINTS) drop / hours else null
    }

    /** A candidate for a plain [state]: low by [lowLevel], charging by the display rule, the signals applied. */
    fun candidateOf(state: BatteryState, nowMs: Long, signals: Signals = Signals.NONE, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL): Candidate {
        val stale = DisplayRules.isStale(state, nowMs)
        val charging = DisplayRules.displayCharging(state, nowMs)
        val full = ChargeDisplay.of(state, nowMs) == ChargeDisplay.Kind.FULL_ON_CHARGER
        return Candidate(
            deviceId = state.deviceId, name = state.name, level = state.level,
            low = !stale && DisplayRules.family(state, nowMs, lowLevel) == DisplayRules.Family.LOW && !DisplayRules.displayPlugged(state, nowMs),
            charging = charging && !full, stale = stale, host = isHost(state),
            justFull = justReachedFull(full, signals.fullSinceMs[state.deviceId], nowMs),
            fastDrain = !stale && isFastDrain(state, nowMs, signals.baselinePctPerHour[state.deviceId]),
            seenMs = DisplayRules.readingMs(state),
        )
    }

    /** The comparator of the order: the host last, then rank, then lowest level (newest first when not connected), then name. */
    val comparator: Comparator<Candidate> =
        compareBy<Candidate> { if (it.host) 1 else 0 }
            .thenBy { it.rank.ordinal }
            .thenBy { if (it.stale) 0 else it.level }
            .thenByDescending { if (it.stale) it.seenMs else 0L }
            .thenBy { it.name }

    /** [items] in priority order; [toCandidate] says how the order sees each. Stable. */
    fun <T> order(items: List<T>, toCandidate: (T) -> Candidate): List<T> = items.sortedWith { a, b -> comparator.compare(toCandidate(a), toCandidate(b)) }

    /** States in priority order. */
    fun orderStates(states: List<BatteryState>, nowMs: Long, signals: Signals = Signals.NONE, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL): List<BatteryState> =
        order(states) { candidateOf(it, nowMs, signals, lowLevel) }
}

/**
 * When each device reached 100 % on its charger, kept between redraws so the "unplug" nudge ([DevicePriority.FULL_NUDGE_MS])
 * knows how long ago it was. [next] is the pure update; the phone stores the map as [encode]d JSON.
 */
object FullSince {
    /** Ids of the devices full on their charger right now. */
    fun fullIds(states: List<BatteryState>, nowMs: Long): Set<String> =
        states.filter { ChargeDisplay.of(it, nowMs) == ChargeDisplay.Kind.FULL_ON_CHARGER }.map { it.deviceId }.toSet()

    /** [previous] updated for the devices [full] now: still full keeps its time, newly full gets [nowMs], no longer full is dropped. */
    fun next(previous: Map<String, Long>, full: Set<String>, nowMs: Long): Map<String, Long> =
        full.associateWith { previous[it]?.takeIf { at -> at <= nowMs } ?: nowMs }

    fun encode(map: Map<String, Long>): String = Protocol.json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), map)

    fun decode(text: String?): Map<String, Long> =
        text?.let { runCatching { Protocol.json.decodeFromString(MapSerializer(String.serializer(), Long.serializer()), it) }.getOrNull() }.orEmpty()
}
