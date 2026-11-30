package com.rehansyed.batterysync.shared

/**
 * How a widget cell keeps its percentage whole (the "%" sign is never dropped): when "100%" does not fit the room a cell
 * leaves it, the text shrinks first (down to [MIN_SP]); if it still does not fit at that size the icon goes and the room
 * it frees is used; only then does the text shrink further (down to [FLOOR_SP]). Pure: the renderer applies the result.
 */
object WidgetPercentFit {
    /** The percentage's normal size, sp. */
    const val NORMAL_SP = 14f

    /** Smallest size kept while the icon still shows, sp. */
    const val MIN_SP = 11f

    /** Smallest size at all (icon already dropped), sp. */
    const val FLOOR_SP = 9f

    /** Archivo semibold with tabular figures: a digit and the "%" sign, in em (measured on the emulator: "100%" at 14 sp is about 37 dp). */
    private const val DIGIT_EM = 0.6f
    private const val PERCENT_EM = 0.85f

    /** Safety margin on the estimate, so the sign is never clipped by a rounding or a different font fallback. */
    private const val MARGIN = 1.08f

    /** The result: the text [sizeSp] and whether the icon is [dropIcon]ped. */
    data class Fit(val sizeSp: Float, val dropIcon: Boolean)

    /** Width of "[level]%" at [sizeSp] and [fontScale], dp, with the safety margin. */
    fun textWidthDp(level: Int, sizeSp: Float, fontScale: Float): Float {
        val digits = level.coerceIn(0, 100).toString().length
        return (digits * DIGIT_EM + PERCENT_EM) * sizeSp * fontScale * MARGIN
    }

    /** Largest whole size from [from] down to [to] that fits [roomDp], or null. */
    private fun largest(level: Int, roomDp: Float, fontScale: Float, from: Float, to: Float): Float? {
        var s = from
        while (s >= to) {
            if (textWidthDp(level, s, fontScale) <= roomDp) return s
            s -= 1f
        }
        return null
    }

    /**
     * The size and icon decision for a "[level]%" text. [roomDp] is the width left for the text with the icon showing
     * (the cell minus its padding, icon and gaps); [iconDp] is what dropping the icon frees (0 for a cell with no icon to drop,
     * which then only shrinks); [normalSp] is the size the cell uses when everything fits.
     */
    fun fit(level: Int, roomDp: Float, iconDp: Float, fontScale: Float, normalSp: Float = NORMAL_SP): Fit {
        largest(level, roomDp, fontScale, normalSp, MIN_SP)?.let { return Fit(it, false) }
        val freed = roomDp + iconDp
        return Fit(largest(level, freed, fontScale, normalSp, FLOOR_SP) ?: FLOOR_SP, true)
    }
}
