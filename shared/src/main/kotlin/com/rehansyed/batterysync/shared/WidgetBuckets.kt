package com.rehansyed.batterysync.shared

/**
 * The one phone widget's layout for the size it was dragged to. The launcher reports the widget's size in dp; [WidgetBuckets.of]
 * turns it into the size class whose tile design is drawn ([size]) and the grid that size has at this very size ([geometry]):
 * a 1x1 tile, a 2x1 pair of tiles, a row of three to five, a 2x2 grid, a tall list of cards, or two or more columns of cards that
 * grows with the widget up to a full-screen list.
 *
 * Pure, so the sizes and what they draw are tested without a launcher.
 */
data class WidgetBucket(
    val size: WidgetSizeClass,
    val geometry: WidgetGeometry,
    val widthDp: Int,
    val heightDp: Int,
) {
    /** How many slots the 4x1 row has at this size (only meaningful for [WidgetSizeClass.ROW]). */
    val rowSlots: Int get() = geometry.columns
}

object WidgetBuckets {
    /**
     * What a launcher reports for a widget n cells wide and m cells tall is about `86n - 8` by `100m - 16` dp on a phone (a 4x2 is about 336 x 184;
     * the 70n - 30 of the docs is only the guaranteed minimum). [cells] is the inverse, a little tolerant of launchers with smaller cells.
     */
    private const val CELL_W_DP = 86
    private const val CELL_W_MARGIN_DP = 12
    private const val CELL_H_DP = 100
    private const val CELL_H_MARGIN_DP = 20

    /** The height one row of cards needs in the tall list and the wide card grid (name, second line, padding), dp. */
    const val CARD_ROW_DP = 34

    /** A card in the wide grid needs at least this much width (icon, name, percentage), dp. */
    private const val CARD_MIN_DP = 150

    /** The widget's inset (6dp padding), dp. */
    private const val INSET_DP = 12

    /** No grid draws more cells than this: there is no phone with more devices, and a launcher's size is not a promise. */
    const val MAX_CELLS = 40

    /** Whole launcher columns in a width of [dp] (at least 1). */
    fun columnsOf(dp: Int): Int = ((dp + CELL_W_MARGIN_DP) / CELL_W_DP).coerceAtLeast(1)

    /** Whole launcher rows in a height of [dp] (at least 1). */
    fun rowsOf(dp: Int): Int = ((dp + CELL_H_MARGIN_DP) / CELL_H_DP).coerceAtLeast(1)

    /** The size a launcher reports for [columns] by [rows] cells, dp. */
    fun widthOf(columns: Int): Int = CELL_W_DP * columns - 8
    fun heightOf(rows: Int): Int = CELL_H_DP * rows - 16

    /** The layout for a widget [widthDp] by [heightDp]. */
    fun of(widthDp: Int, heightDp: Int): WidgetBucket {
        val w = widthDp.coerceAtLeast(1)
        val h = heightDp.coerceAtLeast(1)
        val cols = columnsOf(w)
        val rows = rowsOf(h)
        val (size, geo) = when {
            rows == 1 -> when {
                cols == 1 -> WidgetSizeClass.ONE to WidgetSlots.geometry(WidgetSizeClass.ONE)
                cols == 2 -> WidgetSizeClass.SMALL to WidgetSlots.geometry(WidgetSizeClass.SMALL)
                else -> WidgetSizeClass.ROW to WidgetSlots.geometry(WidgetSizeClass.ROW, WidgetSlots.rowSlotsFor(w).coerceAtLeast(2))
            }
            // One column: tiles stacked, one per launcher row.
            cols == 1 -> WidgetSizeClass.ONE to WidgetGeometry(columns = 1, capacity = rows.coerceAtMost(MAX_CELLS), splitSpan = 2, splits = false)
            cols == 2 && rows == 2 -> WidgetSizeClass.GRID to WidgetSlots.geometry(WidgetSizeClass.GRID)
            cols == 2 -> WidgetSizeClass.TALL to WidgetGeometry(columns = 1, capacity = cardRows(h).coerceIn(3, MAX_CELLS), splitSpan = 1, splits = true)
            // The 4x2 keeps the phone hero tile with three pills beside it (the picker preview); taller or wider it is a list of cards.
            rows == 2 && cols <= 4 -> WidgetSizeClass.HERO to WidgetSlots.geometry(WidgetSizeClass.HERO)
            else -> {
                val columns = ((w - INSET_DP + 4) / (CARD_MIN_DP + 4)).coerceIn(2, 4)
                val cardRows = cardRows(h).coerceAtLeast(2)
                WidgetSizeClass.WIDE to WidgetGeometry(columns = columns, capacity = (columns * cardRows).coerceAtMost(MAX_CELLS), splitSpan = 2, splits = true)
            }
        }
        return WidgetBucket(size, geo, w, h)
    }

    /** Rows of cards that fit [heightDp]. */
    private fun cardRows(heightDp: Int): Int = (heightDp - 8) / CARD_ROW_DP

    /**
     * Whether a bucket keeps its rows at a fixed height (empty rows fill the rest) instead of sharing the widget's height: the card
     * layouts, which would otherwise stretch three devices over a full-screen widget. The squares and the row keep today's look.
     */
    fun fixedRows(size: WidgetSizeClass): Boolean = size == WidgetSizeClass.TALL || size == WidgetSizeClass.WIDE || size == WidgetSizeClass.ONE
}
