package com.rehansyed.batterysync.shared

/** One stored history row as the chart sees it; part levels are null when the part was not reported. */
data class StoredReading(
    val timestampMs: Long,
    val level: Int,
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
    /** Per-part charging flags as stored; null = the source did not say, which is no evidence of charging. */
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
)

data class SeriesPoint(val timestampMs: Long, val level: Int)

/**
 * The line of one earbuds part. [charging] are the spans where this part was charging (a bud in its case, or the case
 * on its charger), with the same semantics as [DrainMath.spans]: a flagged reading runs up to the next reading and a
 * span ends at the first reading where the flag is false or missing.
 */
data class BudSeries(val part: BudPart, val points: List<SeriesPoint>, val charging: List<Span> = emptyList())

/**
 * What to draw for earbuds: [series] holds only parts with at least one level in the window (0 to 3, in
 * left, right, case order). [fallback] is the plain device-level line and is non-empty only when [series] is
 * empty, so a mixed range never draws the device line over the part lines.
 */
data class BudsPlot(val series: List<BudSeries>, val fallback: List<SeriesPoint>) {
    val hasParts: Boolean get() = series.isNotEmpty()

    /** The parts (in left, right, case order) that have at least one charging span. */
    val chargingParts: List<BudPart> get() = series.filter { it.charging.isNotEmpty() }.map { it.part }
}

/** Pure series builder for the earbuds history chart. */
object BudsSeries {
    /** Default distance between two points above which a line is cut. */
    const val DEFAULT_HOLE_MS = 45 * 60_000L

    private fun lvl(v: Int?) = v?.takeIf { it in 0..100 }

    private fun flag(r: StoredReading, part: BudPart): Boolean? =
        when (part) { BudPart.LEFT -> r.leftCharging; BudPart.RIGHT -> r.rightCharging; BudPart.CASE -> r.caseCharging }

    /**
     * Charging spans of one part from its [samples] (only readings where the part has a level; `charging` is that
     * part's flag, false when unknown). A span never bridges more than [holeMs]. When [nowMs] is given and the part's
     * latest reading is charging, the open span is extended towards [nowMs] by at most [holeMs], so a charge in
     * progress shows before the next reading arrives.
     */
    fun chargingSpans(samples: List<ReadingPoint>, holeMs: Long = DEFAULT_HOLE_MS, nowMs: Long? = null): List<Span> {
        val spans = DrainMath.spans(samples, holeMs) { it.charging }.toMutableList()
        val last = samples.lastOrNull()
        if (nowMs != null && last != null && last.charging) {
            val end = minOf(nowMs, last.timestampMs + holeMs)
            if (end > last.timestampMs) {
                val open = spans.lastOrNull()?.takeIf { it.endMs == last.timestampMs }
                if (open != null) spans[spans.lastIndex] = Span(open.startMs, end) else spans += Span(last.timestampMs, end)
            }
        }
        return spans
    }

    /** Merges overlapping or touching [spans] into the union, oldest first. */
    fun union(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.sortedBy { it.startMs }) {
            val prev = out.lastOrNull()
            if (prev != null && s.startMs <= prev.endMs) out[out.lastIndex] = Span(prev.startMs, maxOf(prev.endMs, s.endMs)) else out += s
        }
        return out
    }

    /** Builds the plot from [readings] of one window (any order); [nowMs] lets a charge in progress run up to now. */
    fun build(readings: List<StoredReading>, nowMs: Long? = null): BudsPlot {
        val sorted = readings.sortedBy { it.timestampMs }
        val series = BudPart.entries.mapNotNull { part ->
            val pts = ArrayList<SeriesPoint>()
            val samples = ArrayList<ReadingPoint>()
            for (r in sorted) {
                val v = lvl(when (part) { BudPart.LEFT -> r.left; BudPart.RIGHT -> r.right; BudPart.CASE -> r.case }) ?: continue
                pts += SeriesPoint(r.timestampMs, v)
                samples += ReadingPoint(r.timestampMs, v, flag(r, part) == true, null)
            }
            if (pts.isEmpty()) null else BudSeries(part, pts, chargingSpans(samples, DEFAULT_HOLE_MS, nowMs))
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
