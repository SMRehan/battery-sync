package com.rehansyed.batterysync.shared

import java.util.Locale

/** Wording for what a charge costs in wear (cycles), computed from [WearModel]. */
object WearText {
    /** The level the first figure stops at. */
    const val STOP_LEVEL = 80

    /**
     * "From 30%: to 80% costs 0.50 cycles, to 100% costs 0.63". From 80% or more only the 100% figure is
     * left; null at 100% (nothing to charge).
     */
    fun chargeCost(fromLevel: Int): String? {
        val from = fromLevel.coerceIn(0, 100)
        if (from >= 100) return null
        fun cycles(to: Int) = "%.2f".format(Locale.ENGLISH, WearModel.wear(from, to))
        val toFull = "to 100% costs ${cycles(100)} cycles"
        if (from >= STOP_LEVEL) return "From $from%: $toFull"
        return "From $from%: to $STOP_LEVEL% costs ${cycles(STOP_LEVEL)} cycles, $toFull"
    }
}
