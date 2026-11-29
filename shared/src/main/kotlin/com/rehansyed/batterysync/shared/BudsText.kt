package com.rehansyed.batterysync.shared

/** A part of a pair of earbuds. */
enum class BudPart(val label: String) { LEFT("Left"), RIGHT("Right"), CASE("Case") }

/**
 * Words for the per-part state of earbuds, shared by the phone UI and the notification.
 * A part with no level is "not seen": its charging flag is never used (Fast Pair can report a
 * charging flag for a bud whose level is -1).
 */
object BudsText {
    private fun lvl(v: Int?) = v?.takeIf { it in 0..100 }

    /** Current level of [part], or null when it is not being reported. */
    fun level(s: BatteryState, part: BudPart): Int? = lvl(
        when (part) { BudPart.LEFT -> s.leftLevel; BudPart.RIGHT -> s.rightLevel; BudPart.CASE -> s.caseLevel },
    )

    /** Last level [part] was seen at, even if it is not being reported now. */
    fun lastLevel(s: BatteryState, part: BudPart): Int? = lvl(
        when (part) { BudPart.LEFT -> s.lastLeftLevel; BudPart.RIGHT -> s.lastRightLevel; BudPart.CASE -> s.lastCaseLevel },
    )

    /** When [part] was last seen with a level. */
    fun seenMs(s: BatteryState, part: BudPart): Long? =
        when (part) { BudPart.LEFT -> s.leftSeenMs; BudPart.RIGHT -> s.rightSeenMs; BudPart.CASE -> s.caseSeenMs }

    /** Whether the state carries a current level for the left, right or case part. */
    fun hasParts(s: BatteryState): Boolean = BudPart.entries.any { level(s, it) != null }

    /** Whether there is anything to say about a bud, now or from an earlier sighting. */
    fun hasBudHistory(s: BatteryState): Boolean =
        listOf(BudPart.LEFT, BudPart.RIGHT).any { level(s, it) != null || lastLevel(s, it) != null }

    /**
     * Detail for a part with no current level: "2h ago, last 64%", or null when it was never seen.
     */
    fun lastSeenDetail(s: BatteryState, part: BudPart, nowMs: Long): String? {
        val last = lastLevel(s, part) ?: return null
        val at = seenMs(s, part) ?: return "last $last%"
        return "${DisplayRules.shortAge(maxOf(0L, nowMs - at))} ago, last $last%"
    }

    /**
     * "L 100% · Case 95%". When one bud is known and the other is not, the other reads
     * "R not seen" (never "R charging"); with neither known the buds are left out, and an unknown
     * case is left out. [compact] drops the percent signs and shortens Case, and not seen becomes "-":
     * "L 64 · R 58 · C 41". Null when there is nothing to show.
     */
    fun line(s: BatteryState, compact: Boolean = false): String? {
        val pct = if (compact) "" else "%"
        val l = level(s, BudPart.LEFT)
        val r = level(s, BudPart.RIGHT)
        fun side(tag: String, level: Int?, other: Int?): String? = when {
            level != null -> "$tag $level$pct"
            other != null -> "$tag ${if (compact) "-" else "not seen"}"
            else -> null
        }
        val parts = listOfNotNull(
            side("L", l, r),
            side("R", r, l),
            level(s, BudPart.CASE)?.let { (if (compact) "C" else "Case") + " $it$pct" },
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * Status of the merged earbuds row in the notification (HANDOVER §6): the row level is the lower
     * bud, so with both buds known this lists the other bud and the case with their percent:
     * "L 64% · case 41%". With one bud known it is that bud, then the other as not seen
     * ("L 100% · R not seen"), then "case 95%". With no bud known it is just the case. Null when empty.
     */
    fun status(s: BatteryState): String? {
        val l = level(s, BudPart.LEFT)
        val r = level(s, BudPart.RIGHT)
        val c = level(s, BudPart.CASE)
        val buds = when {
            l != null && r != null -> listOf(if (l <= r) "R $r%" else "L $l%")
            l != null -> listOf("L $l%", "R not seen")
            r != null -> listOf("L not seen", "R $r%")
            else -> emptyList()
        }
        val parts = buds + listOfNotNull(c?.let { "case $it%" })
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Value text of one part row on the earbuds screen: "64%" or "Not seen". */
    fun sideValue(level: Int?): String = lvl(level)?.let { "$it%" } ?: "Not seen"

    /**
     * Carries the per-part fields of the [existing] stored state onto a [fresh] Bluetooth reading
     * (which never has them) while the device stays connected. A reconnect (existing not
     * connected) starts clean of current levels until the next collector payload, but the last
     * level each part was seen at always carries over.
     */
    fun carryOver(existing: BatteryState?, fresh: BatteryState): BatteryState {
        if (existing == null || fresh.kind != DeviceKind.EARBUDS) return fresh
        val withLast = fresh.copy(
            lastLeftLevel = fresh.lastLeftLevel ?: existing.lastLeftLevel, leftSeenMs = fresh.leftSeenMs ?: existing.leftSeenMs,
            lastRightLevel = fresh.lastRightLevel ?: existing.lastRightLevel, rightSeenMs = fresh.rightSeenMs ?: existing.rightSeenMs,
            lastCaseLevel = fresh.lastCaseLevel ?: existing.lastCaseLevel, caseSeenMs = fresh.caseSeenMs ?: existing.caseSeenMs,
        )
        if (!existing.connected || !fresh.connected) return withLast
        if (fresh.leftLevel != null || fresh.rightLevel != null || fresh.caseLevel != null) return withLast
        return withLast.copy(
            leftLevel = existing.leftLevel, rightLevel = existing.rightLevel, caseLevel = existing.caseLevel,
            leftCharging = existing.leftCharging, rightCharging = existing.rightCharging, caseCharging = existing.caseCharging,
        )
    }

    /** The state of a device that just reconnected: current per-part values cleared (last-known kept), connected again. */
    fun reconnected(existing: BatteryState): BatteryState = existing.copy(
        connected = true,
        leftLevel = null, rightLevel = null, caseLevel = null,
        leftCharging = null, rightCharging = null, caseCharging = null,
    )
}

/** Allows one request per key per [minGapMs]; used to not flood the collector when buds reconnect. */
class RequestDebounce(private val minGapMs: Long = 30_000L) {
    private val last = HashMap<String, Long>()

    /** True (and remembers [nowMs]) when [key] has not been allowed within the gap. */
    @Synchronized
    fun allow(key: String, nowMs: Long): Boolean {
        val prev = last[key]
        if (prev != null && nowMs - prev < minGapMs && nowMs >= prev) return false
        last[key] = nowMs
        return true
    }
}
