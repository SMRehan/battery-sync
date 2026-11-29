package com.rehansyed.batterysync.shared

import kotlin.math.abs

/** How one interval between two consecutive chart points is drawn. */
enum class GapKind {
    /** The points are at most the hole threshold apart: a normal solid line. */
    NORMAL,

    /** A gap, but the level (within [ChartGaps.SAME_LEVEL_TOLERANCE]) and the charge state are the same at both ends: a solid flat continuation. */
    FLAT,

    /** A gap across which the level or the charge state changed: dashed, with a small "no data" mark in the middle. */
    UNKNOWN,
}

/** A run of points from [startIndex] to [endIndex] (inclusive) drawn in one style; [dashed] is a single "no data" interval. */
data class ChartSegment(val startIndex: Int, val endIndex: Int, val dashed: Boolean)

/** Pure gap handling for the level chart (the History page, the notification): no canvas needed, so it is unit-tested. */
object ChartGaps {
    /** Two levels this close count as the same across a gap. */
    const val SAME_LEVEL_TOLERANCE = 1

    /** Classifies each interval between consecutive [points] (oldest first); the result has `points.size - 1` entries. */
    fun classify(points: List<ReadingPoint>, holeMs: Long): List<GapKind> =
        points.zipWithNext { a, b ->
            when {
                b.timestampMs - a.timestampMs <= holeMs -> GapKind.NORMAL
                abs(a.level - b.level) <= SAME_LEVEL_TOLERANCE && a.charging == b.charging -> GapKind.FLAT
                else -> GapKind.UNKNOWN
            }
        }

    /**
     * Splits [points] into drawing segments: consecutive normal and flat intervals join into one solid segment, every
     * unknown interval is its own dashed segment (two points). Neighbouring segments share their end point, so the
     * line is continuous. Fewer than two points give no segments.
     */
    fun segments(points: List<ReadingPoint>, holeMs: Long): List<ChartSegment> {
        if (points.size < 2) return emptyList()
        val kinds = classify(points, holeMs)
        val out = mutableListOf<ChartSegment>()
        var solidStart = 0
        kinds.forEachIndexed { i, k ->
            if (k == GapKind.UNKNOWN) {
                if (i > solidStart) out += ChartSegment(solidStart, i, dashed = false)
                out += ChartSegment(i, i + 1, dashed = true)
                solidStart = i + 1
            }
        }
        if (points.lastIndex > solidStart) out += ChartSegment(solidStart, points.lastIndex, dashed = false)
        return out
    }
}
