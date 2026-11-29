package com.rehansyed.batterysync.shared

/**
 * Applies a collector reading (Fast Pair metadata through Automate or Shizuku) to earbuds state.
 * The metadata is volatile: with the buds in the ears it often reports -1 for every part, so an
 * all-unknown reading keeps the last known parts for [PARTS_MAX_AGE_MS] instead of wiping them.
 *
 * A part with no level is not seen: its charging flag is ignored (Fast Pair can say "right
 * charging" with a level of -1 while the bud is lost) and the current level is cleared. The last
 * level it was seen at and when are kept for good (see [BatteryState.lastRightLevel]) so the UI
 * can say how stale that is; only the 30-minute rule above decides whether current parts are live.
 */
object BudsMerge {
    const val PARTS_MAX_AGE_MS = 30 * 60_000L

    fun apply(
        existing: BatteryState,
        left: Int?, right: Int?, case: Int?,
        leftCharging: Boolean?, rightCharging: Boolean?, caseCharging: Boolean?,
        nowMs: Long,
    ): BatteryState {
        val anyLevel = left != null || right != null || case != null
        val keep = !anyLevel && existing.partsAtMs != null && nowMs - existing.partsAtMs < PARTS_MAX_AGE_MS
        if (keep) return existing
        // With the link down the stored level is from the last connection: the buds' own parts are newer.
        val budLevels = listOfNotNull(left, right)
        val level = if (!existing.connected && anyLevel) (budLevels.minOrNull() ?: case ?: existing.level) else existing.level
        return existing.copy(
            level = level,
            readingAtMs = if (anyLevel) maxOf(nowMs, existing.readingAtMs ?: 0L) else existing.readingAtMs,
            leftLevel = left, rightLevel = right, caseLevel = case,
            leftCharging = leftCharging.takeIf { left != null },
            rightCharging = rightCharging.takeIf { right != null },
            caseCharging = caseCharging.takeIf { case != null },
            partsAtMs = if (anyLevel) nowMs else null,
            lastLeftLevel = left ?: existing.lastLeftLevel, leftSeenMs = if (left != null) nowMs else existing.leftSeenMs,
            lastRightLevel = right ?: existing.lastRightLevel, rightSeenMs = if (right != null) nowMs else existing.rightSeenMs,
            lastCaseLevel = case ?: existing.lastCaseLevel, caseSeenMs = if (case != null) nowMs else existing.caseSeenMs,
        )
    }
}
