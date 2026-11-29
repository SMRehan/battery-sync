package com.rehansyed.batterysync.shared

import kotlin.math.pow

/**
 * Charge "wear" model: how much a charge from one level to another stresses the battery,
 * in full-cycle equivalents (0→100 % = 1.0).
 *
 * Idea (also used by AccuBattery, research/accubattery.md §4.1): the stress of charging one point
 * roughly doubles for every 100 mV the cell is pushed closer to its maximum voltage, so stopping at
 * 80 % costs far less than going to 100 %. A charge's wear is the sum of those per-point stresses.
 * The open-circuit-voltage curve here is a generic Li-ion curve built from typical published values, not AccuBattery's table.
 */
object WearModel {
    /** (level %, open-circuit voltage) anchor points of a typical single-cell Li-ion curve. */
    private val ocvAnchors: List<Pair<Int, Double>> = listOf(
        0 to 3.30, 5 to 3.50, 10 to 3.62, 20 to 3.70, 30 to 3.75, 40 to 3.79,
        50 to 3.83, 60 to 3.88, 65 to 3.91, 70 to 3.95, 80 to 4.04, 90 to 4.15, 100 to 4.35,
    )

    private const val KNEE_LEVEL = 65

    /** Open-circuit voltage at [level] %, linearly interpolated between anchors. */
    fun voltageAt(level: Int): Double {
        val p = level.coerceIn(0, 100)
        val upper = ocvAnchors.first { it.first >= p }
        if (upper.first == p) return upper.second
        val lower = ocvAnchors.last { it.first < p }
        val t = (p - lower.first).toDouble() / (upper.first - lower.first)
        return lower.second + t * (upper.second - lower.second)
    }

    /** Stress of charging one percentage point ending at [level]: doubles per 100 mV above the knee, flat below it. */
    private fun weightOfPoint(level: Int): Double {
        val vMax = voltageAt(100)
        val mid = (voltageAt(level - 1) + voltageAt(level)) / 2
        val kneeV = voltageAt(KNEE_LEVEL)
        return 2.0.pow(-10 * (vMax - if (level > KNEE_LEVEL) mid else kneeV))
    }

    /** Running total of [weightOfPoint], normalised so that index 100 = 1.0. */
    private val cumulative: DoubleArray by lazy {
        val raw = DoubleArray(101)
        for (p in 1..100) raw[p] = raw[p - 1] + weightOfPoint(p)
        DoubleArray(101) { raw[it] / raw[100] }
    }

    /**
     * Cumulative stress at [level] %: the share of a full cycle's wear used up by charging from 0 to
     * [level]. It is the integral of the per-point weight, not the weight itself, so a few points near
     * full cost a few times a few points at mid level, not a different order of magnitude.
     */
    fun stress(level: Int): Double = cumulative[level.coerceIn(0, 100)]

    /** Wear of charging from [fromLevel] to [toLevel] in cycle equivalents; 0 if not a charge. */
    fun wear(fromLevel: Int, toLevel: Int): Double =
        if (toLevel <= fromLevel) 0.0 else stress(toLevel) - stress(fromLevel)
}
