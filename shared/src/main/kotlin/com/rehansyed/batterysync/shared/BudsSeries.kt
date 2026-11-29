package com.rehansyed.batterysync.shared

/** One stored history row as the chart sees it; part levels are null when the part was not reported. */
data class StoredReading(
    val timestampMs: Long,
    val level: Int,
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
)

data class SeriesPoint(val timestampMs: Long, val level: Int)

/** The line of one earbuds part. */
data class BudSeries(val part: BudPart, val points: List<SeriesPoint>)

/**
 * What to draw for earbuds: [series] holds only parts with at least one level in the window (0 to 3, in
 * left, right, case order). [fallback] is the plain device-level line and is non-empty only when [series] is
 * empty, so a mixed range never draws the device line over the part lines.
 */
data class BudsPlot(val series: List<BudSeries>, val fallback: List<SeriesPoint>) {
    val hasParts: Boolean get() = series.isNotEmpty()
}

/** Pure series builder for the earbuds history chart. */
object BudsSeries {
    /** Default distance between two points above which a line is cut. */
    const val DEFAULT_HOLE_MS = 45 * 60_000L

    private fun lvl(v: Int?) = v?.takeIf { it in 0..100 }

    /** Builds the plot from [readings] of one window (any order). */
    fun build(readings: List<StoredReading>): BudsPlot {
        val sorted = readings.sortedBy { it.timestampMs }
        val series = BudPart.entries.mapNotNull { part ->
            val pts = sorted.mapNotNull { r ->
                val v = lvl(when (part) { BudPart.LEFT -> r.left; BudPart.RIGHT -> r.right; BudPart.CASE -> r.case })
                v?.let { SeriesPoint(r.timestampMs, it) }
            }
            if (pts.isEmpty()) null else BudSeries(part, pts)
        }
        val fallback = if (series.isEmpty()) sorted.filter { it.level in 0..100 }.map { SeriesPoint(it.timestampMs, it.level) } else emptyList()
        return BudsPlot(series, fallback)
    }

    /** Splits [points] (oldest first) into runs where consecutive points are at most [holeMs] apart. */
    fun segments(points: List<SeriesPoint>, holeMs: Long = DEFAULT_HOLE_MS): List<List<SeriesPoint>> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<List<SeriesPoint>>()
        var cur = ArrayList<SeriesPoint>()
        for (p in points) {
            if (cur.isNotEmpty() && p.timestampMs - cur.last().timestampMs > holeMs) {
                out += cur
                cur = ArrayList()
            }
            cur += p
        }
        out += cur
        return out
    }
}
