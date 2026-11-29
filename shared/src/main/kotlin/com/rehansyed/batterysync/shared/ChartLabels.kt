package com.rehansyed.batterysync.shared

/** A point in chart pixels. */
data class Pt(val x: Float, val y: Float)

/** A rectangle in chart pixels (top-left corner and size). */
data class LabelBox(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h

    fun overlaps(o: LabelBox, pad: Float = 0f): Boolean =
        x < o.right + pad && o.x < right + pad && y < o.bottom + pad && o.y < bottom + pad
}

/** A value label that wants to sit next to the point ([anchorX], [anchorY]); lower [priority] is placed first. */
data class LabelRequest(
    val id: String,
    val anchorX: Float,
    val anchorY: Float,
    val w: Float,
    val h: Float,
    val preferAbove: Boolean,
)

/** The area labels must stay inside, the lines and boxes they must stay clear of, and the gap to keep. */
data class LabelArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Vertical now-line, if drawn. */
    val nowX: Float? = null,
    val polylines: List<List<Pt>> = emptyList(),
    val obstacles: List<LabelBox> = emptyList(),
    val gap: Float = 6f,
)

/**
 * Places value labels clear of the line, the now-line and each other. Requests are handled in order, so
 * list the most important first. A label goes above or below its point (the preferred side first), centred
 * or nudged left or right; the first spot that is inside the area and collides with nothing wins. When no
 * spot is clear the label is dropped (null), never drawn over the line. Result is in request order.
 */
object ChartLabels {
    fun place(requests: List<LabelRequest>, area: LabelArea): List<LabelBox?> {
        val placed = mutableListOf<LabelBox>()
        return requests.map { r ->
            val box = candidates(r, area).firstOrNull { clear(it, area, placed) }
            if (box != null) placed += box
            box
        }
    }

    private fun candidates(r: LabelRequest, a: LabelArea): List<LabelBox> {
        val above = r.anchorY - a.gap - r.h
        val below = r.anchorY + a.gap
        val ys = if (r.preferAbove) listOf(above, below) else listOf(below, above)
        val xs = listOf(r.anchorX - r.w / 2f, r.anchorX - r.w - a.gap, r.anchorX + a.gap)
        val out = mutableListOf<LabelBox>()
        for (y in ys) for (x in xs) {
            val cx = x.coerceIn(a.left, (a.right - r.w).coerceAtLeast(a.left))
            val cy = y.coerceIn(a.top, (a.bottom - r.h).coerceAtLeast(a.top))
            out += LabelBox(cx, cy, r.w, r.h)
        }
        return out
    }

    private fun clear(b: LabelBox, a: LabelArea, placed: List<LabelBox>): Boolean {
        if (b.x < a.left || b.y < a.top || b.right > a.right || b.bottom > a.bottom) return false
        val pad = a.gap / 3f
        a.nowX?.let { if (it > b.x - pad && it < b.right + pad) return false }
        if (placed.any { it.overlaps(b, pad) } || a.obstacles.any { it.overlaps(b, pad) }) return false
        return a.polylines.none { line -> line.zipWithNext().any { (p, q) -> segmentHits(p, q, b, pad) } } &&
            a.polylines.none { it.size == 1 && pointIn(it[0], b, pad) }
    }

    private fun pointIn(p: Pt, b: LabelBox, pad: Float) =
        p.x >= b.x - pad && p.x <= b.right + pad && p.y >= b.y - pad && p.y <= b.bottom + pad

    /** Whether the segment p-q touches the box grown by [pad] (Liang-Barsky clipping). */
    internal fun segmentHits(p: Pt, q: Pt, b: LabelBox, pad: Float): Boolean {
        val xMin = b.x - pad; val xMax = b.right + pad; val yMin = b.y - pad; val yMax = b.bottom + pad
        val dx = q.x - p.x; val dy = q.y - p.y
        var t0 = 0f; var t1 = 1f
        val ps = floatArrayOf(-dx, dx, -dy, dy)
        val qs = floatArrayOf(p.x - xMin, xMax - p.x, p.y - yMin, yMax - p.y)
        for (i in 0..3) {
            if (ps[i] == 0f) { if (qs[i] < 0f) return false } else {
                val t = qs[i] / ps[i]
                if (ps[i] < 0f) { if (t > t1) return false; if (t > t0) t0 = t } else { if (t < t0) return false; if (t < t1) t1 = t }
            }
        }
        return true
    }

    /**
     * Which values of a series get a label, in priority order: the latest, the first when it differs from the
     * latest by more than [minDiff] points, then the highest and lowest when each differs from every value
     * already chosen by more than [minDiff]. Returns indices into [levels].
     */
    fun pickIndices(levels: List<Int>, minDiff: Int = 3): List<Int> {
        if (levels.isEmpty()) return emptyList()
        val chosen = mutableListOf(levels.lastIndex)
        fun add(i: Int) { if (chosen.none { kotlin.math.abs(levels[it] - levels[i]) <= minDiff }) chosen += i }
        add(0)
        add(levels.indices.maxBy { levels[it] })
        add(levels.indices.minBy { levels[it] })
        return chosen
    }
}
