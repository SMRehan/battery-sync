package com.rehansyed.batterysync.shared

/**
 * Per-part levels and charging flags of earbuds as stored on one history row. A level counts only in 0..100
 * (Fast Pair's -1 means "not reported" and becomes null) and a charging flag only for a part that has a level.
 */
data class BudParts(
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
) {
    /** Whether any part has a level. */
    val hasLevel: Boolean get() = left != null || right != null || case != null

    companion object {
        private fun lvl(v: Int?) = v?.takeIf { it in 0..100 }

        /** Builds the parts of a reading, dropping out-of-range levels and the charging flag of a part without a level. */
        fun of(
            left: Int?, right: Int?, case: Int?,
            leftCharging: Boolean?, rightCharging: Boolean?, caseCharging: Boolean?,
        ): BudParts {
            val l = lvl(left); val r = lvl(right); val c = lvl(case)
            return BudParts(l, r, c, leftCharging.takeIf { l != null }, rightCharging.takeIf { r != null }, caseCharging.takeIf { c != null })
        }
    }
}

/** When a Fast Pair reading of earbuds is worth a history row. Pure. */
object BudsReadingDedupe {
    /** An identical reading is stored again once this much time has passed, so a flat line still has points. */
    const val MIN_REPEAT_MS = 15 * 60_000L

    /**
     * [new]: the incoming parts. [last]: the parts of the last stored row of this device (null when there is none),
     * [lastTimestampMs] its timestamp. True when a row should be stored: never without a part level; otherwise
     * for the first row, for any changed level or charging flag, or once [MIN_REPEAT_MS] has passed.
     */
    fun shouldStore(new: BudParts, last: BudParts?, lastTimestampMs: Long?, nowMs: Long): Boolean {
        if (!new.hasLevel) return false
        if (last == null || lastTimestampMs == null) return true
        if (new != last) return true
        return nowMs - lastTimestampMs >= MIN_REPEAT_MS
    }
}
