package com.rehansyed.batterysync.shared

/**
 * The eight home-screen widget sizes (the phone module's `WidgetKind`, kept here so the rules are testable): 1x1, 2x1 small,
 * 2x1 pair, 4x1 row, 2x2 grid, 4x2 hero (phone tile), 4x2 wide (two columns of cells) and 2x3 tall.
 */
enum class WidgetSizeClass { ONE, SMALL, PAIR, ROW, GRID, HERO, TALL, WIDE }

/** Where the phone's current sits in its slot. */
enum class CurrentPlacement {
    /** Not drawn: the slot keeps icon and percentage only. */
    NONE,

    /** A line under the phone's name (wide, tall; the hero tile's top line). */
    UNDER_NAME,

    /** The 2x2 grid: icon and percentage on top, the current underneath (the slot becomes two lines). */
    TWO_LINE,
}

/** The phone's charging or discharging current as drawn on a widget tile. */
data class WidgetCurrentText(
    /** Signed value with its unit from the shared formatter: "+1,450 mA", "−566 mA", "+7.2 W". */
    val text: String,
    /** Positive current: the charging glyph (bolt); negative: the discharging glyph (arrow down). */
    val charging: Boolean,
)

/**
 * The phone's current on widgets. The text always comes from [DisplayUnits] (the same formatter as the
 * Phone page), and the value is hidden when the row has no live non-zero current.
 */
object WidgetCurrent {
    /** The text for [row], or null when it has none to show (not the phone, unknown, 0, stale, or 0.0 in W). */
    fun of(row: WidgetRow, units: DisplayUnits): WidgetCurrentText? {
        if (row.kind != DeviceKind.PHONE || row.part != WidgetPart.WHOLE) return null
        val ma = row.currentMa?.takeIf { it != 0 } ?: return null
        val parts = units.currentParts(ma, row.voltageMv)
        // A tiny current in W or %/h rounds to "+0.0": show nothing rather than a signed zero.
        if (parts.value.none { it in '1'..'9' }) return null
        return WidgetCurrentText(parts.joined, charging = ma > 0)
    }
}

/**
 * Which widget sizes draw the current, and when it gives way. It is a secondary value, so it is the
 * first thing to go: never on the one-row sizes (1x1, 2x1, pair, 4x1; the slot keeps icon and percentage, before any
 * device is dropped), and on the roomier ones it also drops at a smaller font scale than the type label, status line
 * and name ([LABELS_DROP_FONT_SCALE]), the smallest of those (2x2 grid) first, then the 2x3 tall list, then the 4x2
 * (wide and hero). The font-scale drop is an extra rule on top of the size rule, for large text.
 */
object WidgetCurrentRule {
    /** From this font scale the widgets drop their own labels and status lines (the renderer's existing threshold). */
    const val LABELS_DROP_FONT_SCALE = 1.7f

    /** The font scale from which the current is dropped on [size]; 0 means it is never drawn there. */
    fun dropsFromFontScale(size: WidgetSizeClass): Float = when (size) {
        WidgetSizeClass.ONE, WidgetSizeClass.SMALL, WidgetSizeClass.PAIR, WidgetSizeClass.ROW -> 0f
        WidgetSizeClass.GRID -> 1.15f
        WidgetSizeClass.TALL -> 1.3f
        WidgetSizeClass.HERO, WidgetSizeClass.WIDE -> 1.5f
    }

    /** Where the phone's current goes on [size] when it is drawn at all. */
    fun placement(size: WidgetSizeClass): CurrentPlacement = when (size) {
        WidgetSizeClass.ONE, WidgetSizeClass.SMALL, WidgetSizeClass.PAIR, WidgetSizeClass.ROW -> CurrentPlacement.NONE
        WidgetSizeClass.GRID -> CurrentPlacement.TWO_LINE
        WidgetSizeClass.WIDE, WidgetSizeClass.TALL, WidgetSizeClass.HERO -> CurrentPlacement.UNDER_NAME
    }

    /** The current's text size: 12sp on the hero tile, 11sp elsewhere (semi-bold, tabular figures). */
    fun textSp(size: WidgetSizeClass): Int = if (size == WidgetSizeClass.HERO) 12 else 11

    /** The glyph beside the current is 12dp everywhere. */
    const val GLYPH_DP = 12

    fun shows(size: WidgetSizeClass, fontScale: Float): Boolean {
        val drop = dropsFromFontScale(size)
        return drop > 0f && fontScale < drop
    }
}

/**
 * When to redraw the widgets. A change to what a widget shows (level, charge state, rows, text, units)
 * redraws at once; a change to the current alone, or no change, redraws at most once a minute, so the
 * rapidly moving current does not repaint the home screen on every reading.
 */
object WidgetRefreshRule {
    const val CURRENT_ONLY_INTERVAL_MS = 60_000L

    /** What the last draw showed: everything except the current as [content], the current text, and when it was drawn. */
    data class Drawn(val content: List<Any?>, val currentText: String?, val atMs: Long)

    /** Everything a widget draws other than the phone's current, as comparable values. */
    fun contentKey(rows: List<WidgetRow>, units: DisplayUnits): List<Any?> = listOf(units) + rows.map {
        listOf(
            it.rowId, it.name, it.level, it.family, it.status, it.full, it.stripes, it.left, it.right, it.case,
            if (it.showsAge) DisplayRules.shortAge(it.ageMs) else null,
            it.state.chargeState, it.state.nextPrediction, it.state.fullAtMs?.div(60_000), it.state.fullApprox,
            // The estimated rate in the second line ("≈ −9 %/h"), to a tenth.
            it.state.drainPctPerHour?.let { r -> Math.round(r * 10) },
        )
    }

    fun drawn(rows: List<WidgetRow>, units: DisplayUnits, nowMs: Long): Drawn =
        Drawn(contentKey(rows, units), rows.firstNotNullOfOrNull { WidgetCurrent.of(it, units)?.text }, nowMs)

    /** Milliseconds to wait before drawing [next]: 0 means draw now. */
    fun waitMs(last: Drawn?, next: Drawn): Long {
        if (last == null || last.content != next.content) return 0L
        val elapsed = next.atMs - last.atMs
        if (elapsed < 0) return 0L // the clock went back
        return (CURRENT_ONLY_INTERVAL_MS - elapsed).coerceAtLeast(0L)
    }
}
