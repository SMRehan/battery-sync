package com.rehansyed.batterysync.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rehansyed.batterysync.shared.BudsSeries
import com.rehansyed.batterysync.ui.theme.BatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import com.rehansyed.batterysync.shared.ChargePeriod
import com.rehansyed.batterysync.shared.ChartGaps
import com.rehansyed.batterysync.shared.ChartLabels
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.shared.LabelArea
import com.rehansyed.batterysync.shared.LabelBox
import com.rehansyed.batterysync.shared.LabelRequest
import com.rehansyed.batterysync.shared.Pt
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.Span
import com.rehansyed.batterysync.shared.StripRect
import com.rehansyed.batterysync.ui.theme.BatteryType

/**
 * One line on the chart. A chart with a single series without a [color] is the device's level (line, charging area,
 * value labels). A chart whose series carry a [color] is the earbuds' parts chart: one line and dot set per part, each in
 * its own tone, [dashed] to tell tones apart without colour; the device charging area, chips and value labels are not
 * drawn there. A part's own [charging] spans are filled and hatched under that part's line in its tone, and each part
 * gets its own labelled strip ([label]) under the axis (see [chargeStripLayout]).
 */
data class LevelSeries(
    val points: List<ReadingPoint>, val color: Color? = null, val dashed: Boolean = false,
    val charging: List<Span> = emptyList(), val label: String? = null,
)

/** One "Charge" strip row: its label, the periods it shows and the top of its track relative to the first strip. */
data class ChargeStripRow(val label: String, val spans: List<Span>, val series: Int?)

/** Where the strips of a chart sit: the row height, the gap between rows and the label size. */
data class ChargeStripLayout(val rows: List<ChargeStripRow>, val heightDp: Float, val gapDp: Float, val labelSp: Float)

/**
 * Which "Charge" strips a chart draws and how tall they are. A device chart, and an earbuds chart where no part
 * was charging, keeps the one "Charge" strip of [LevelChartSpec.charging]. An earbuds chart with any part charging gets one strip per
 * part series (a part that was never charging shows an empty track), each in that part's tone, when they fit in
 * [roomDp] (the space between the first strip's top and the x tick labels, less a 2 dp margin): 6 dp strips 5 dp apart,
 * else 5 dp and 4 dp, else 4 dp and 3 dp. When even those do not fit, one combined "Charge" strip is drawn. With the
 * History layout (52 dp bottom, 8 dp offset, tick labels about 15 dp tall) about 27 dp are left: three 6 dp strips would
 * need 28 dp, so three strips of 5 dp with 4 dp gaps (23 dp) are used.
 */
fun chargeStripLayout(spec: LevelChartSpec, roomDp: Float): ChargeStripLayout {
    val lay = spec.layout
    val single = ChargeStripLayout(listOf(ChargeStripRow("Charge", spec.charging, null)), lay.stripDp, lay.stripGapDp, lay.stripSp)
    val parts = spec.series.withIndex().filter { it.value.color != null && it.value.label != null }
    if (parts.none { it.value.charging.isNotEmpty() }) return single
    val rows = parts.map { (i, sr) -> ChargeStripRow(sr.label!!, sr.charging, i) }
    for ((h, g) in listOf(lay.stripDp to lay.stripGapDp, 5f to 4f, 4f to 3f)) {
        if (rows.size * h + (rows.size - 1) * g <= roomDp) {
            val pitch = h + g
            return ChargeStripLayout(rows, h, g, if (pitch >= 11f) lay.stripSp else lay.stripSp - 1f)
        }
    }
    val union = BudsSeries.union(rows.flatMap { it.spans })
    return single.copy(rows = listOf(ChargeStripRow("Charge", union, null)))
}

/**
 * Where the plot sits and which parts are drawn. [HISTORY] is the History page's chart (356 x 214 dp at 412 dp
 * width); a small chart (the notification) keeps the level line, the charging area and the strips and drops
 * what does not fit: the grid labels, the value labels, the x ticks, the chips.
 */
data class LevelChartLayout(
    val leftDp: Float = 46f,
    val rightDp: Float = 8f,
    val topDp: Float = 18f,
    val bottomDp: Float = 52f,
    /** Font size of the y labels, the x ticks, the value labels and the forecast label. */
    val axisSp: Float = 11f,
    /** Font size of the "Charge" and "Screen" labels. */
    val stripSp: Float = 10f,
    /** Height of each strip track and the gap between the plot floor and the first strip, and between strips. */
    val stripDp: Float = 6f,
    val stripGapDp: Float = 5f,
    val stripOffsetDp: Float = 8f,
    val gridLabels: Boolean = true,
    val xTicks: Boolean = true,
    val valueLabels: Boolean = true,
    /**
     * Also draw the screen-on periods as a thin band along the plot floor. Off for every chart (the History page and the
     * notification): screen-on is shown only in the labelled "Screen" strip under the axis ([LevelChartSpec.showScreenStrip]).
     */
    val plotScreenBand: Boolean = false,
) {
    companion object {
        val HISTORY = LevelChartLayout()
    }
}

/**
 * Everything [drawLevelChart] needs besides colours: the series, the window, the charging and screen-on spans and
 * the optional parts. Pure data, so it can be built and tested without a canvas.
 *
 * @param nowMs draws the now-line when inside the window; null hides it.
 * @param showScreenStrip draw the "Screen" strip (phone only).
 * @param dots Bluetooth reading mode: a 3.5 dp dot per reading joined by a 2 dp line.
 * @param chips "+N%" chip above every charging period of at least an hour.
 * @param holeMs readings further apart than this are a gap: flat and solid when the level and charge state match at both ends,
 *   otherwise dashed with a "no data" mark (see [ChartGaps]).
 * @param markerMs a dashed vertical marker at this time (the charge alarm in the notification), or null.
 */
data class LevelChartSpec(
    val series: List<LevelSeries>,
    val startMs: Long,
    val endMs: Long,
    val charging: List<Span>,
    val ticks: List<ChartTick> = emptyList(),
    val nowMs: Long? = null,
    val screenOn: List<Span> = emptyList(),
    val showScreenStrip: Boolean = false,
    val forecast: Forecast? = null,
    val dots: Boolean = false,
    val chips: Boolean = true,
    val holeMs: Long = 30 * 60_000L,
    val markerMs: Long? = null,
    /** Stretches Home Assistant filled: the level line there is broken into dashes by a surface-coloured overlay (see the legend's "Filled by Home Assistant"). */
    val filled: List<Span> = emptyList(),
    val layout: LevelChartLayout = LevelChartLayout.HISTORY,
) {
    /** The level series: the line, the dots and the charging area follow it. */
    val points: List<ReadingPoint> get() = series.firstOrNull()?.points.orEmpty()
}

/** Colours of one chart, resolved from a Material colour scheme so the History page and the notification agree. */
data class LevelChartColors(
    val line: Color,
    val container: Color,
    val onLine: Color,
    val screen: Color,
    val ink: Color,
    val grid: Color,
    val track: Color,
    val surface: Color,
    val onSurfaceVariant: Color,
) {
    companion object {
        /** The line, its container and the text on the line are the level's battery family (DESIGN.md "Battery families"). */
        fun of(s: ColorScheme, family: ChartFamily, battery: BatteryColors) = LevelChartColors(
            line = battery.roles(family).line,
            container = battery.roles(family).track,
            onLine = battery.roles(family).statusGlyph,
            screen = s.tertiary,
            ink = s.onSurface,
            grid = s.outlineVariant,
            track = s.surfaceContainerHighest,
            surface = s.surfaceContainer,
            onSurfaceVariant = s.onSurfaceVariant,
        )
    }
}

/**
 * Draws the level chart into this scope: grid, level line, charging periods filled and hatched under the curve,
 * the forecast, the now-line, chips, value labels, the "Charge" and "Screen" strips and the x ticks. The History
 * page draws it on its Compose canvas and the notification into an [androidx.compose.ui.graphics.ImageBitmap], so
 * the two cannot drift apart.
 */
fun DrawScope.drawLevelChart(spec: LevelChartSpec, colors: LevelChartColors, measurer: TextMeasurer) {
    val lay = spec.layout
    val points = spec.points
    val startMs = spec.startMs; val endMs = spec.endMs; val nowMs = spec.nowMs
    val axis = BatteryType.labelMedium.copy(color = colors.ink, fontSize = lay.axisSp.sp, fontWeight = FontWeight.SemiBold)
    val stripLabel = BatteryType.labelMedium.copy(color = colors.onSurfaceVariant, fontSize = lay.stripSp.sp)
    val chipStyle = BatteryType.labelMedium.copy(color = colors.onLine, fontSize = lay.axisSp.sp, fontWeight = FontWeight.Bold)
    // Parts chart (earbuds): several coloured series; the device-level charging area, chips and labels do not apply.
    val parts = spec.series.any { it.color != null }
    val periods = if (parts) emptyList() else HistoryChartMath.chargePeriods(points, spec.charging)

    val left = lay.leftDp.dp.toPx(); val right = lay.rightDp.dp.toPx(); val top = lay.topDp.dp.toPx(); val bottom = lay.bottomDp.dp.toPx()
    val pw = size.width - left - right
    val ph = size.height - top - bottom
    val span = (endMs - startMs).coerceAtLeast(1).toFloat()
    fun x(t: Long) = left + pw * ((t - startMs) / span).coerceIn(0f, 1f)
    fun y(v: Float) = top + ph * (100 - v) / 100f
    val floor = y(0f)

    // Grid and y labels.
    listOf(0, 50, 100).forEach { v ->
        drawLine(colors.grid, Offset(left, y(v.toFloat())), Offset(size.width - right, y(v.toFloat())), 1.dp.toPx(),
            pathEffect = if (v == 0) null else PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())))
        if (lay.gridLabels) {
            val t = measurer.measure("$v%", axis)
            drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(v.toFloat()) - t.size.height / 2f))
        }
    }

    // Charging: the area under the line, family container plus 45 degree hatching. Short periods keep 4 dp.
    periods.forEach { p -> chargingArea(p, points, colors.container, colors.line, ::x, ::y, floor, top, 4.dp.toPx()) }
    // Earbuds: each part's own charging, under that part's line in its tone (container = the tone at low alpha, hatch = the tone).
    if (parts) spec.series.forEach { sr ->
        val tone = sr.color ?: return@forEach
        val pts = sr.points
        HistoryChartMath.chargePeriods(pts, sr.charging).forEach { p ->
            // A span is drawn only along this part's own readings; a point-less span has nothing to fill.
            if (pts.isNotEmpty()) chargingArea(p, pts, tone.copy(alpha = 0.18f), tone, ::x, ::y, floor, top, 4.dp.toPx())
        }
    }

    // Screen-on periods are drawn in the labelled "Screen" strip under the axis; a band on the plot floor only when the layout asks for it.
    if (lay.plotScreenBand) HistoryChartMath.stripRects(spec.screenOn, startMs, endMs, left, pw, 4.dp.toPx()).forEach { r ->
        drawRect(colors.screen.copy(alpha = 0.55f), Offset(r.x, floor - 3.dp.toPx()), Size(r.width, 3.dp.toPx()))
    }
    val obstacles = mutableListOf<LabelBox>()

    // Level line. A gap longer than holeMs is not a hole: with the same level and charge state at both ends it continues as a
    // solid flat line, otherwise it is dashed with a small hollow "no data" mark in the middle (ChartGaps). A parts chart
    // draws every series with its own tone.
    val lines = mutableListOf<MutableList<Pt>>()
    val lineW = (if (spec.dots) 2.dp else 3.dp).toPx()
    spec.series.forEach { sr ->
        val color = sr.color ?: colors.line
        val pts = sr.points
        val toPt = { p: ReadingPoint -> Pt(x(p.timestampMs), y(p.level.toFloat())) }
        ChartGaps.segments(pts, spec.holeMs).forEach { seg ->
            val run = pts.subList(seg.startIndex, seg.endIndex + 1).map(toPt)
            lines += run.toMutableList()
            val path = Path().apply { run.forEachIndexed { i, pt -> if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) } }
            if (!seg.dashed) {
                drawPath(path, color, style = Stroke(lineW, cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = if (sr.dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null))
            } else {
                // A "no data" gap: dashes (dots when the series itself is dashed) and a hollow marker in the middle.
                val a = run.first(); val b = run.last()
                drawPath(path, color, style = Stroke(lineW, cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(if (sr.dashed) floatArrayOf(0.1f, 6.dp.toPx()) else floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
                if (b.x - a.x >= 12.dp.toPx()) {
                    val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                    drawCircle(colors.surface, 3.5.dp.toPx(), mid)
                    drawCircle(color, 3.5.dp.toPx(), mid, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
        if (spec.dots || pts.size == 1) pts.forEach { p ->
            val c = Offset(x(p.timestampMs), y(p.level.toFloat()))
            drawCircle(colors.surface, 4.25.dp.toPx(), c)
            drawCircle(color, 3.5.dp.toPx(), c)
        }
    }

    // Stretches Home Assistant filled: the solid line gets small gaps, so it reads as "from another source" without a second colour.
    if (spec.filled.isNotEmpty() && spec.series.size == 1) {
        val pts = spec.points
        spec.filled.forEach { span ->
            val run = pts.filter { it.timestampMs in span.startMs..span.endMs }.map { Pt(x(it.timestampMs), y(it.level.toFloat())) }
            if (run.size >= 2) {
                val path = Path().apply { run.forEachIndexed { i, pt -> if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) } }
                drawPath(path, colors.surface, style = Stroke(lineW + 0.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))))
            }
        }
    }

    // Forecast: dashed from the latest reading, clipped to the axis. A blank label draws no text.
    spec.forecast?.let { f ->
        val toMs = minOf(f.toMs, endMs)
        val frac = if (f.toMs > f.fromMs) (toMs - f.fromMs).toFloat() / (f.toMs - f.fromMs) else 1f
        val toLevel = f.fromLevel + (f.toLevel - f.fromLevel) * frac
        val a = Offset(x(f.fromMs), y(f.fromLevel.toFloat())); val b = Offset(x(toMs), y(toLevel))
        drawLine(colors.line, a, b, 2.5.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
        if (frac >= 1f) {
            drawCircle(colors.surface, 4.dp.toPx(), b)
            drawCircle(colors.line, 4.dp.toPx(), b, style = Stroke(2.5.dp.toPx()))
        }
        lines += mutableListOf(Pt(a.x, a.y), Pt(b.x, b.y))
        if (f.label.isNotBlank()) {
            val t = measurer.measure(f.label, axis)
            val below = f.toLevel < f.fromLevel
            val tl = Offset((b.x - t.size.width / 2f).coerceIn(left, size.width - right - t.size.width),
                (if (below) b.y + 8.dp.toPx() else b.y - 8.dp.toPx() - t.size.height).coerceIn(top, top + ph - t.size.height))
            drawText(t, topLeft = tl)
            obstacles += LabelBox(tl.x, tl.y, t.size.width.toFloat(), t.size.height.toFloat())
        }
    }

    // Now marker.
    if (nowMs != null && nowMs in startMs..endMs) {
        val nx = x(nowMs)
        drawLine(colors.ink, Offset(nx, top), Offset(nx, top + ph), 1.5.dp.toPx())
    }

    // Dashed marker (the charge alarm in the notification).
    spec.markerMs?.takeIf { it in startMs..endMs }?.let { m ->
        drawLine(colors.ink.copy(alpha = 0.63f), Offset(x(m), top), Offset(x(m), top + ph), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx())))
    }

    // "+N%" chips above the charging periods; they are obstacles for the value labels.
    if (spec.chips) periods.filter { it.labelled && it.gain > 0 }.forEach { p ->
        val t = measurer.measure("+${p.gain}%", chipStyle)
        val w = t.size.width + 10.dp.toPx(); val h = 16.dp.toPx()
        val cx = ((x(p.startMs) + x(p.endMs)) / 2f).coerceIn(left + w / 2f, size.width - right - w / 2f)
        val cy = maxOf(top - 2.dp.toPx(), y(maxOf(p.startLevel, p.endLevel)) - 20.dp.toPx())
        drawRoundRect(colors.line, Offset(cx - w / 2f, cy), Size(w, h), CornerRadius(h / 2f))
        drawText(t, topLeft = Offset(cx - t.size.width / 2f, cy + (h - t.size.height) / 2f))
        obstacles += LabelBox(cx - w / 2f, cy, w, h)
    }
    if (lay.valueLabels && !parts) {
        valueLabels(points, startMs, endMs, nowMs, measurer, axis, ::x, ::y, Rect(left, top, size.width - right, top + ph), lines, obstacles, gap = 6.dp.toPx())
    }

    // Strips: "Charge", then "Screen"; each a track whose periods are at least 4 dp wide.
    val stripH = lay.stripDp.dp.toPx()
    val cy = floor + lay.stripOffsetDp.dp.toPx()
    val tickH = if (lay.xTicks) measurer.measure("00", axis).size.height.toFloat() else 0f
    val room = (size.height - tickH - cy) / density - 2f
    val chargeStrips = chargeStripLayout(spec, room)
    val rowH = chargeStrips.heightDp.dp.toPx(); val rowGap = chargeStrips.gapDp.dp.toPx()
    var rowY = cy
    chargeStrips.rows.forEach { row ->
        val tone = row.series?.let { spec.series[it].color } ?: colors.line
        val labelStyle = stripLabel.copy(fontSize = chargeStrips.labelSp.sp, color = if (row.series != null) tone else colors.onSurfaceVariant)
        strip(row.label, labelStyle, measurer, colors.track, tone, HistoryChartMath.stripRects(row.spans, startMs, endMs, left, pw, 4.dp.toPx()), rowY, rowH, left, pw)
        rowY += rowH + rowGap
    }
    if (spec.showScreenStrip) {
        strip("Screen", stripLabel, measurer, colors.track, colors.screen, HistoryChartMath.stripRects(spec.screenOn, startMs, endMs, left, pw, 4.dp.toPx()),
            rowY, stripH, left, pw)
    }

    // X ticks.
    if (lay.xTicks) spec.ticks.forEach { tk ->
        val t = measurer.measure(tk.text, axis)
        drawText(t, topLeft = Offset((x(tk.ms) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), size.height - t.size.height))
    }
}

/** The filled, hatched area under [points] for one charging period: [container] fill plus 45 degree hatching in [line]. */
private fun DrawScope.chargingArea(
    p: ChargePeriod, points: List<ReadingPoint>, container: Color, line: Color, x: (Long) -> Float, y: (Float) -> Float,
    floor: Float, top: Float, minWidth: Float,
) {
    val inner = points.filter { it.timestampMs > p.startMs && it.timestampMs < p.endMs }
    val poly = buildList {
        add(Pt(x(p.startMs), y(p.startLevel)))
        inner.forEach { add(Pt(x(it.timestampMs), y(it.level.toFloat()))) }
        add(Pt(x(p.endMs), y(p.endLevel)))
    }.toMutableList()
    if (poly.last().x - poly.first().x < minWidth) poly[poly.lastIndex] = Pt(poly.first().x + minWidth, poly.last().y)
    val area = Path().apply {
        moveTo(poly.first().x, floor)
        poly.forEach { lineTo(it.x, it.y) }
        lineTo(poly.last().x, floor)
        close()
    }
    drawPath(area, container)
    val hatch = line.copy(alpha = 0.5f)
    val stroke = 1.6.dp.toPx()
    val step = 6.dp.toPx() * 1.4142135f
    val h = floor - top
    clipPath(area) {
        var sx = poly.first().x - h
        while (sx < poly.last().x) {
            drawLine(hatch, Offset(sx, floor), Offset(sx + h, floor - h), stroke)
            sx += step
        }
    }
}

/**
 * Labels the latest value, the first and the highest / lowest when they differ from it by more than a few
 * points. [ChartLabels] keeps each clear of the line, the now-line, the chips and the other labels, inside the
 * plot; a label with no clear spot is left out.
 */
private fun DrawScope.valueLabels(
    pts: List<ReadingPoint>, startMs: Long, endMs: Long, nowMs: Long?, measurer: TextMeasurer, style: TextStyle,
    x: (Long) -> Float, y: (Float) -> Float, plot: Rect, lines: List<List<Pt>>, obstacles: List<LabelBox>, gap: Float,
) {
    if (pts.isEmpty()) return
    val picked = ChartLabels.pickIndices(pts.map { it.level })
    val hi = pts.indices.maxBy { pts[it].level }
    val lo = pts.indices.minBy { pts[it].level }
    val texts = picked.map { measurer.measure("${pts[it].level}%", style) }
    val requests = picked.mapIndexed { n, i ->
        val p = pts[i]
        LabelRequest(
            id = "$i", anchorX = x(p.timestampMs), anchorY = y(p.level.toFloat()),
            w = texts[n].size.width.toFloat(), h = texts[n].size.height.toFloat(),
            preferAbove = if (i == lo && i != hi) false else if (i == hi) true else p.level < 88,
        )
    }
    val nowX = if (nowMs != null && nowMs in startMs..endMs) x(nowMs) else null
    val boxes = ChartLabels.place(requests, LabelArea(plot.left, plot.top, plot.right, plot.bottom, nowX, lines, obstacles, gap))
    boxes.forEachIndexed { n, b -> if (b != null) drawText(texts[n], topLeft = Offset(b.x, b.y)) }
}

private fun DrawScope.strip(
    label: String, labelStyle: TextStyle, measurer: TextMeasurer, track: Color, fill: Color,
    rects: List<StripRect>, y: Float, h: Float, left: Float, pw: Float,
) {
    val t = measurer.measure(label, labelStyle)
    drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y + h / 2f - t.size.height / 2f))
    drawRoundRect(track, Offset(left, y), Size(pw, h), CornerRadius(h / 2))
    rects.forEach { r -> drawRoundRect(fill, Offset(r.x, y), Size(r.width, h), CornerRadius(h / 2)) }
}
