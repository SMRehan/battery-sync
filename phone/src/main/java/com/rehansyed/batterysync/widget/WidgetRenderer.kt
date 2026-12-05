package com.rehansyed.batterysync.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DevicePriority
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.DisplayRules.Family
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.WidgetBucket
import com.rehansyed.batterysync.shared.WidgetBuckets
import com.rehansyed.batterysync.shared.WidgetCell
import com.rehansyed.batterysync.shared.WidgetChargeLine
import com.rehansyed.batterysync.shared.WidgetCurrent
import com.rehansyed.batterysync.shared.WidgetCurrentRule
import com.rehansyed.batterysync.shared.WidgetPart
import com.rehansyed.batterysync.shared.WidgetPercentFit
import com.rehansyed.batterysync.shared.WidgetPlaced
import com.rehansyed.batterysync.shared.WidgetPlan
import com.rehansyed.batterysync.shared.WidgetRow
import com.rehansyed.batterysync.shared.GlyphPlacement
import com.rehansyed.batterysync.shared.SourceGlyph
import com.rehansyed.batterysync.shared.WidgetSecondLine
import com.rehansyed.batterysync.shared.WidgetSourceFit
import com.rehansyed.batterysync.shared.WidgetSettings
import com.rehansyed.batterysync.shared.WidgetSizeClass
import com.rehansyed.batterysync.shared.WidgetSlots
import com.rehansyed.batterysync.shared.WidgetStatus
import com.rehansyed.batterysync.ui.MainActivity

/** The tile designs the one widget switches between ([WidgetBuckets] picks one per size). */
internal enum class WidgetKind {
    ONE, SMALL, PAIR, ROW, GRID, HERO, TALL, WIDE;

    /** The same size for the shared rules (slots, phone current). */
    val sizeClass: WidgetSizeClass get() = WidgetSizeClass.valueOf(name)
}

/** What a widget tap does, and the extras [MainActivity] reads from other taps. */
object WidgetIntents {
    const val EXTRA_DEVICE_ID = "deviceId"
    const val EXTRA_DEVICE_NAME = "deviceName"

    private const val REQUEST_OPEN_DEVICES = 0x5742

    /** The extra that makes [MainActivity] open the Devices tab (the one the "update is out" notification uses). */
    const val EXTRA_OPEN_DEVICES = MainActivity.EXTRA_OPEN_UPDATES

    /** The intent every widget opens: the Devices tab. */
    fun openDevicesIntent(ctx: Context): Intent = Intent(ctx, MainActivity::class.java)
        .putExtra(EXTRA_OPEN_DEVICES, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** The widget's one tap target (slots are too small for 48dp targets): open the Devices tab. */
    fun openDevices(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, REQUEST_OPEN_DEVICES, openDevicesIntent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/**
 * Builds the RemoteViews for each widget size from a [WidgetPlan] (the shared slot allocator decides what is drawn).
 * Plain RemoteViews: a root with rows of slot wrappers, each filled with a card (`addView`). The whole widget is one tap
 * target (its root) and has one content description; the cells carry neither.
 */
internal object WidgetRenderer {
    /**
     * Draws one widget. [states] are the devices allowed on widgets; [settings] are this widget's own options (earbuds,
     * phone, devices). What fits is chosen by [WidgetSlots.plan]; only what is being reported is drawn, and with nothing
     * left the widget shows its empty state. [forceRowPills] draws the 4x1 row at that many slots (not responsive).
     */
    fun render(
        ctx: Context, kind: WidgetKind, states: List<BatteryState>, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL,
        settings: WidgetSettings = WidgetSettings(), widthDp: Int? = null, now: Long = System.currentTimeMillis(),
        forceRowPills: Int? = null, units: DisplayUnits = DisplayUnits(),
        signals: DevicePriority.Signals = DevicePriority.Signals.NONE,
        bucket: WidgetBucket? = null, hideDisconnected: Boolean = false, bitmapBudget: Int = BITMAP_BUDGET_BYTES,
    ): RemoteViews {
        val b = Binder(ctx, WidgetPalette(ctx), now, units, kind, widthDp, bucket, bitmapBudget)
        fun plan(rowSlots: Int = WidgetSlots.MAX_ROW_SLOTS) =
            WidgetSlots.plan(states, now, lowLevel, kind.sizeClass, settings, rowSlots, signals, bucket?.geometry, hideDisconnected)
        if (kind == WidgetKind.ROW) return rowWidget(ctx, b, ::plan, widthDp, forceRowPills)
        val plan = plan()
        if (plan.isEmpty) return empty(ctx)
        return if (kind == WidgetKind.HERO) hero(ctx, b, plan) else flow(ctx, b, plan)
    }

    /**
     * The one resizable widget for [sizes] (the sizes the launcher can show it at, dp). Android 12+ gets a responsive set, one view per
     * size, so the launcher swaps layouts while the user drags; earlier versions get the view for the first size. Each size is
     * drawn by the tile design [WidgetBuckets] picks for it, with the grid that size has.
     */
    fun renderFor(
        ctx: Context, sizes: List<SizeF>, states: List<BatteryState>, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL,
        settings: WidgetSettings = WidgetSettings(), now: Long = System.currentTimeMillis(), units: DisplayUnits = DisplayUnits(),
        signals: DevicePriority.Signals = DevicePriority.Signals.NONE, hideDisconnected: Boolean = false,
    ): RemoteViews {
        val wanted = sizes.ifEmpty { listOf(SizeF(WidgetSizes.DEFAULT_WIDTH_DP.toFloat(), WidgetSizes.DEFAULT_HEIGHT_DP.toFloat())) }
            .take(WidgetSizes.MAX_SIZES)
        // Each set of views shares the update's one Binder transaction: split the bitmap budget between them.
        val budget = BITMAP_BUDGET_BYTES / wanted.size
        fun one(size: SizeF): RemoteViews {
            val bucket = WidgetBuckets.of(size.width.toInt(), size.height.toInt())
            val kind = WidgetKind.valueOf(bucket.size.name)
            return render(
                ctx, kind, states, lowLevel, settings, bucket.widthDp, now,
                forceRowPills = if (kind == WidgetKind.ROW) bucket.rowSlots else null, units = units, signals = signals,
                bucket = bucket, hideDisconnected = hideDisconnected, bitmapBudget = budget,
            )
        }
        if (Build.VERSION.SDK_INT >= 31 && wanted.size > 1) return RemoteViews(wanted.associateWith(::one))
        return one(wanted.first())
    }

    /** 4x1: responsive on Android 12+ (a slot per 60dp of width, up to five), by the reported width before. */
    private fun rowWidget(ctx: Context, b: Binder, plan: (Int) -> WidgetPlan, widthDp: Int?, force: Int?): RemoteViews {
        fun build(n: Int): RemoteViews {
            b.rowSlots = n
            return plan(n).let { if (it.isEmpty) empty(ctx) else flow(ctx, b, it) }
        }
        if (force != null) return build(force)
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = (1..WidgetSlots.MAX_ROW_SLOTS).associate { n -> SizeF(WidgetSlots.rowWidthDp(n).toFloat(), 40f) to build(n) }
            return RemoteViews(sizes)
        }
        return build(WidgetSlots.rowSlotsFor(widthDp ?: WidgetSlots.rowWidthDp(WidgetSlots.MAX_ROW_SLOTS)))
    }

    /** Every size but the hero: the plan's rows of cells in the flow root. */
    private fun flow(ctx: Context, b: Binder, plan: WidgetPlan): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_flow_root)
        val multiColumn = plan.columns >= 2 && (b.kind == WidgetKind.GRID || b.kind == WidgetKind.WIDE)
        // A launcher re-applies an update's actions to the view it already inflated when the layout id is unchanged,
        // so an addView would stack a second set of rows each refresh: empty the container first.
        rv.removeAllViews(R.id.widget_rows)
        // The card layouts keep a row's height as the widget grows: empty rows take the rest, so three devices are not stretched over a full screen.
        val fixed = b.bucket != null && WidgetBuckets.fixedRows(b.kind.sizeClass)
        // A split earbuds group has the height of two rows in the lists, so its three tiles stay readable.
        fun tall(row: List<WidgetPlaced>) = fixed && row.any { it.cell is WidgetCell.Split }
        val used = plan.rows.sumOf { if (tall(it)) 2 else 1 }
        // Rows spread over the height up to [MAX_LIST_ROW_DP] each; what is left below stays empty rather than stretching three devices over a full screen.
        val rowCount = if (fixed) maxOf(used, Math.ceil((b.bucket.heightDp - 12.0) / MAX_LIST_ROW_DP).toInt()) else plan.rows.size
        b.rowCount = rowCount
        for (row in plan.rows) {
            val rowRv = RemoteViews(ctx.packageName, if (tall(row)) R.layout.widget_flow_row_2 else R.layout.widget_flow_row)
            b.rowWeight = if (tall(row)) 2 else 1
            for (placed in row) {
                val slot = RemoteViews(ctx.packageName, if (placed.span >= 2) R.layout.widget_slot_2 else R.layout.widget_slot_1)
                slot.addView(R.id.slot_body, b.cell(placed))
                rowRv.addView(R.id.flow_row, slot)
            }
            // A short row in a multi-column layout keeps its columns: the missing ones are empty.
            if (multiColumn) repeat((plan.columns - row.sumOf { it.span }).coerceAtLeast(0)) { rowRv.addView(R.id.flow_row, RemoteViews(ctx.packageName, R.layout.widget_slot_gap)) }
            rv.addView(R.id.widget_rows, rowRv)
        }
        repeat(rowCount - used) { rv.addView(R.id.widget_rows, RemoteViews(ctx.packageName, R.layout.widget_flow_row)) }
        return finish(ctx, rv, plan, b)
    }

    /** 4x2 hero: the first cell as the big tile, up to three pills beside it. */
    private fun hero(ctx: Context, b: Binder, plan: WidgetPlan): RemoteViews {
        val cells = plan.cells
        val tile = (cells.first() as? WidgetCell.Single)?.row ?: return empty(ctx)
        val rv = RemoteViews(ctx.packageName, R.layout.widget_hero_root)
        // Same as [flow]: a re-applied update must not append to the slots it already filled.
        for (i in 0..3) rv.removeAllViews(slot(i))
        rv.addView(R.id.slot0, b.hero(tile))
        for (i in 0..2) {
            val cell = cells.getOrNull(i + 1)
            if (cell == null) rv.setViewVisibility(slot(i + 1), View.INVISIBLE) else {
                rv.setViewVisibility(slot(i + 1), View.VISIBLE)
                rv.addView(slot(i + 1), b.cell(WidgetPlaced(cell, 1)))
            }
        }
        return finish(ctx, rv, plan, b)
    }

    /** A row of the list layouts is never taller than this, dp. */
    private const val MAX_LIST_ROW_DP = 80

    /** A slot at least this tall (dp) has room for the split group's header (glyph chip and name) above the tiles. */
    private const val SPLIT_HEADER_MIN_DP = 64f

    /** A 2x2 grid slot is about this tall when the launcher reports no size (the emulator's 184dp grid), dp. */
    private const val SPLIT_GRID_SLOT_DP = 80f

    /** The widget is one tap target (opens Devices) with one content description naming everything it shows. */
    private fun finish(ctx: Context, rv: RemoteViews, plan: WidgetPlan, b: Binder): RemoteViews {
        rv.setContentDescription(R.id.widget_root, WidgetText.widgetDescription(ctx, plan, b.now, b.units) { row -> b.currentFor(row)?.text ?: b.chargeLineFor(row, short = false) })
        rv.setOnClickPendingIntent(R.id.widget_root, WidgetIntents.openDevices(ctx))
        return rv
    }

    private fun slot(i: Int) = when (i) { 0 -> R.id.slot0; 1 -> R.id.slot1; 2 -> R.id.slot2; else -> R.id.slot3 }

    private fun empty(ctx: Context): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_empty).also {
        it.setOnClickPendingIntent(R.id.widget_root, WidgetIntents.openDevices(ctx))
    }

    /** From this font scale the alias on a card, or the icon on a stacked card, drops so the percentage keeps its room. */
    private const val ICON_DROP_FONT_SCALE = WidgetCurrentRule.LABELS_DROP_FONT_SCALE

    /** A 2x2 card is about this wide at 2 columns; the alias is drawn only when a card is at least this wide. */
    private const val ALIAS_MIN_CARD_DP = 120

    /** The 2x2's width when the provider did not report one (the emulator's 184dp grid), dp. */
    private const val GRID_DEFAULT_WIDTH_DP = 184

    /** The 4x2 sizes' width when the provider did not report one, dp. */
    private const val WIDE_DEFAULT_WIDTH_DP = 384

    /** The percentage on the 4x1 and 2x1 cells, sp: the size it is drawn at, shrinking with a narrow cell. */
    private const val STACK_PCT_SP = 16f

    /**
     * The most text-bitmap bytes one update carries (each distinct bitmap once: RemoteViews share one bitmap cache across a
     * responsive set). An update crosses Binder, whose buffer is 1 MB for the whole process; past this the rest of the text
     * stays in TextViews. A full 4x1 at five sizes is well under 100 KB on a 420 dpi screen.
     */
    internal const val BITMAP_BUDGET_BYTES = 400_000

    private class Binder(
        val ctx: Context, val palette: WidgetPalette, val now: Long, val units: DisplayUnits, val kind: WidgetKind, val widthDp: Int?,
        val bucket: WidgetBucket? = null, private val bitmapBudget: Int = BITMAP_BUDGET_BYTES,
    ) {
        /** Rows the flow draws (plan rows and empty ones), for the height a row has; set by [flow]. */
        var rowCount: Int = 1

        /** The weight of the row being built (a split group's row has 2). */
        var rowWeight: Int = 1

        /** The width of a slot of [span] columns on the one resizable widget, dp (6dp padding, 2dp margins); null on the fixed sizes. */
        private fun slotWidthDp(span: Int): Float? = bucket?.let { ((it.widthDp - 12f) / it.geometry.columns) * span - 4f }

        /** The height of one row's slot on the one resizable widget, dp; null on the fixed sizes. */
        private fun slotHeightDp(): Float? = bucket?.let { (it.heightDp - 12f) / rowCount.coerceAtLeast(1) * rowWeight - 4f }
        private val fontScale = ctx.resources.configuration.fontScale
        private val bigText = fontScale >= ICON_DROP_FONT_SCALE
        private val currentFits = WidgetCurrentRule.shows(kind.sizeClass, fontScale)
        private val density = ctx.resources.displayMetrics.density

        /** The 4x1's slot count for the build in progress (the row widget builds one RemoteViews per count); null on other sizes. */
        var rowSlots: Int? = null

        /** Text bitmaps this update carries (each once, however many cells use it) and their bytes, for [BITMAP_BUDGET_BYTES]. */
        private val bitmaps = java.util.IdentityHashMap<Bitmap, Unit>()
        private var bitmapBytes = 0

        /** The phone's current when this widget draws one: its size has room, the text is not too large, and the reading is live. */
        fun currentFor(row: WidgetRow) = if (currentFits) WidgetCurrent.of(row, units) else null

        /** The charging line under the percentage on the 4x1 and 2x1 ([WidgetChargeLine]); the short form at five slots. */
        fun chargeLineFor(row: WidgetRow, short: Boolean = rowSlots == WidgetSlots.MAX_ROW_SLOTS): String? =
            if (WidgetChargeLine.drawsOn(kind.sizeClass) && !bigText) WidgetChargeLine.of(row, units, short) else null

        fun cell(p: WidgetPlaced): RemoteViews = when (val c = p.cell) {
            is WidgetCell.Single -> single(c.row, p.span, c.rank)
            is WidgetCell.Split -> split(c)
            is WidgetCell.More -> more(c)
        }

        private fun single(row: WidgetRow, span: Int, rank: DevicePriority.Rank): RemoteViews = when (kind) {
            WidgetKind.ONE -> square(row, label = false, maxScale = 1f, baseDp = 16f)
            WidgetKind.PAIR -> square(row, label = false)
            WidgetKind.SMALL, WidgetKind.ROW -> stack(row)
            // The 2x2 draws squares like the 1x1 (icon, badge and percentage), so the tiles can be told apart; the phone with a current keeps its two lines.
            WidgetKind.GRID -> if (currentFor(row) != null) twoLine(row, span) else square(row, label = false, maxScale = 1.15f, baseDp = 18f)
            WidgetKind.WIDE, WidgetKind.TALL, WidgetKind.HERO -> card(row, showName = true, span = span, rank = rank)
        }

        /** The 2x2 draws an alias only when a card is wide enough (about 120dp; two columns, 12dp padding, 4dp gaps). */
        private fun aliasFits(): Boolean = widthDp != null && (widthDp - 12) / 2 - 4 >= ALIAS_MIN_CARD_DP

        /** Width of a 2x2 card of [span] slots, dp (12 padding, two columns, 4 gaps); a default when the width is unknown. */
        private fun gridCardDp(span: Int): Float {
            slotWidthDp(span)?.let { return it }
            val w = (widthDp ?: GRID_DEFAULT_WIDTH_DP) - 12
            return (if (span >= 2) w - 4 else w / 2 - 4).toFloat()
        }

        /**
         * Width of a card of [span] slots on this widget, dp, for fitting its name and second line: the 2x2 and 4x2 wide are two
         * columns, the 2x3 one, the hero's pills share the right half. A default width when the launcher reported none.
         */
        private fun cardWidthDp(span: Int): Float = when (kind) {
            WidgetKind.GRID -> gridCardDp(span)
            WidgetKind.WIDE -> slotWidthDp(span) ?: ((widthDp ?: WIDE_DEFAULT_WIDTH_DP) - 12f).let { if (span >= 2) it - 4f else it / 2f - 4f }
            WidgetKind.TALL -> (widthDp ?: GRID_DEFAULT_WIDTH_DP) - 16f
            WidgetKind.HERO -> ((widthDp ?: WIDE_DEFAULT_WIDTH_DP) - 12f) / 2.05f - 4f
            else -> gridCardDp(span)
        }

        /** The hero's phone tile width, dp (slot weight 1.05 against the pills' 1). */
        private fun heroTileDp(): Float = ((widthDp ?: WIDE_DEFAULT_WIDTH_DP) - 12f) * 1.05f / 2.05f - 4f

        private fun px(dp: Float): Int = (dp * density).toInt()

        /** "[level]%" at [sp] (or [dp] when the cell sizes it in dp), px. */
        private fun pctPx(sp: Float, dpSized: Boolean = false): Float =
            if (dpSized) WidgetTextImages.dpToPx(ctx, sp) else WidgetTextImages.spToPx(ctx, sp)

        /**
         * Draws [text] where the TextView [textId] is: as an Archivo bitmap ([WidgetTextImages]) in its `_img` twin, tinted [color],
         * ellipsized to [maxWidthDp] when given. The TextView keeps the text and colour and shows instead when no bitmap can be
         * drawn (font not loaded) or this update already carries [BITMAP_BUDGET_BYTES] of them.
         */
        fun drawText(rv: RemoteViews, textId: Int, text: String, style: WidgetTextStyle, sizePx: Float, color: WidgetPalette.Role, maxWidthDp: Float? = null) {
            rv.setTextViewText(textId, text)
            palette.set(rv, textId, "setTextColor", color)
            val imgId = imageOf(textId)
            val bmp = WidgetTextImages.bitmap(ctx, text, style, sizePx, maxWidthDp?.let { px(it.coerceAtLeast(8f)) })
                ?.takeIf { b -> bitmaps.containsKey(b) || bitmapBytes + b.allocationByteCount <= bitmapBudget }
            if (bmp == null) {
                rv.setViewVisibility(imgId, View.GONE)
                rv.setViewVisibility(textId, View.VISIBLE)
                return
            }
            if (bitmaps.put(bmp, Unit) == null) bitmapBytes += bmp.allocationByteCount
            rv.setImageViewBitmap(imgId, bmp)
            palette.set(rv, imgId, "setColorFilter", color)
            rv.setViewVisibility(imgId, View.VISIBLE)
            rv.setViewVisibility(textId, View.GONE)
        }

        /** Bytes of text bitmaps this update carries (tests). */
        val textBitmapBytes: Int get() = bitmapBytes

        /**
         * Keeps the "%" on a 2x2 card ([WidgetPercentFit]): the text shrinks, then the icon goes, so "100%" is never cut to "100".
         * [paddingDp] and [iconDp] are the layout's own horizontal padding and icon frame. Returns the size the percentage is drawn at.
         */
        private fun fitPercent(rv: RemoteViews, row: WidgetRow, span: Int, paddingDp: Float, iconDp: Float): Float {
            if (kind != WidgetKind.GRID) return WidgetPercentFit.NORMAL_SP
            val room = gridCardDp(span) - paddingDp - iconDp
            val fit = WidgetPercentFit.fit(row.level, room, iconDp, fontScale)
            if (fit.sizeSp != WidgetPercentFit.NORMAL_SP) rv.setTextViewTextSize(R.id.wp_pct, TypedValue.COMPLEX_UNIT_SP, fit.sizeSp)
            if (fit.dropIcon) rv.setViewVisibility(R.id.wp_icon_frame, View.GONE)
            return fit.sizeSp
        }

        /**
         * Icon · alias · percentage (alias only when [showName]). On the cards with a second line (4x2, 2x3, the hero's pills) the line says why
         * the device is here ([WidgetSecondLine]) with the data-path glyph leading it; on the 2x2 the glyph is a chip in the top-end corner.
         */
        fun card(row: WidgetRow, showName: Boolean, span: Int = 1, rank: DevicePriority.Rank = DevicePriority.Rank.CONNECTED): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_pill)
            val leads = WidgetSourceFit.placement(kind.sizeClass) == GlyphPlacement.LEADS_LINE
            val content = palette.roles(row.family).content
            // At the largest text size the alias and the line go and the percentage stays.
            val nameShown = showName && !bigText
            val pctSp = if (!nameShown) fitPercent(rv, row, span, paddingDp = 22f, iconDp = 28f) else WidgetPercentFit.NORMAL_SP
            val pct = "${row.level}%"
            val pctSize = pctPx(pctSp)
            drawText(rv, R.id.wp_pct, pct, WidgetTextStyle.PERCENT, pctSize, content)
            val current = if (!leads) currentFor(row) else null
            bindCommon(rv, row, withCurrent = !leads)
            if (!leads) cornerGlyph(rv, row, cardRoomDp(span, paddingDp = 22f, iconDp = 28f))
            if (nameShown) {
                rv.setViewVisibility(R.id.wp_text, View.VISIBLE)
                // The room left of the percentage: the card less its padding (10 + 12), icon (28) and the text's margins (6 + 6).
                val pctDp = WidgetTextImages.measure(ctx, pct, WidgetTextStyle.PERCENT, pctSize) / density
                val room = cardWidthDp(span) - 22f - 28f - 12f - pctDp
                drawText(rv, R.id.wp_name, row.name, WidgetTextStyle.NAME, WidgetTextImages.spToPx(ctx, 13f), content, room)
                if (leads) secondLine(rv, row, rank, content, room)
                else if (current != null) drawText(rv, R.id.wp_cur_text, current.text, WidgetTextStyle.CURRENT, WidgetTextImages.spToPx(ctx, 11f), content, room - 14f)
            }
            return rv
        }

        /** The card's second line: the reason (or the cell's own status when it has none), the source glyph leading it. */
        private fun secondLine(rv: RemoteViews, row: WidgetRow, rank: DevicePriority.Rank, content: WidgetPalette.Role, roomDp: Float) {
            rv.setViewVisibility(R.id.wp_line_row, View.VISIBLE)
            val glyph = SourceGlyph.of(row.source)
            drawText(
                rv, R.id.wp_line, WidgetText.secondLine(ctx, row, rank, units, now), WidgetTextStyle.LINE, WidgetTextImages.spToPx(ctx, 11f), content,
                roomDp - if (glyph != null) WidgetSourceFit.GLYPH_DP + WidgetSourceFit.GAP_DP else 0f,
            )
            if (glyph == null) return
            rv.setViewVisibility(R.id.wp_line_src, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_line_src, sourceRes(glyph))
            palette.set(rv, R.id.wp_line_src, "setColorFilter", content)
        }

        /**
         * Icon at the start, percentage at the end, no name (4x1 row, 2x1 small). The percentage is drawn at 16sp and shrinks with the
         * cell (the image keeps its aspect within the room the cell has), so "100%" never loses its "%". While the phone or the watch
         * charges with a real current the charging line sits under it ([WidgetChargeLine]). From [ICON_DROP_FONT_SCALE] the chip and the
         * line go first and then the icon, the percentage taking the room.
         */
        fun stack(row: WidgetRow): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_stack)
            bindCommon(rv, row)
            val content = palette.roles(row.family).content
            drawText(rv, R.id.wp_pct, "${row.level}%", WidgetTextStyle.PERCENT, pctPx(STACK_PCT_SP), content)
            chargeLineFor(row)?.let { line ->
                drawText(rv, R.id.wp_chg, line, WidgetTextStyle.CURRENT, WidgetTextImages.spToPx(ctx, WidgetChargeLine.TEXT_SP), content)
            }
            if (bigText) rv.setViewVisibility(R.id.wp_icon_frame, View.GONE)
            // The chip sits over the top-end corner; the layout's top clearance (every cell, so a row lines up) keeps it off the text.
            cornerGlyph(rv, row, if (bigText) -1f else null)
            return rv
        }

        /** The phone on the 2x2: icon and percentage on top, the current underneath. */
        fun twoLine(row: WidgetRow, span: Int = 1): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_two)
            bindCommon(rv, row)
            val content = palette.roles(row.family).content
            val sp = fitPercent(rv, row, span, paddingDp = 20f, iconDp = 26f)
            cornerGlyph(rv, row, cardRoomDp(span, paddingDp = 20f, iconDp = 26f))
            drawText(rv, R.id.wp_pct, "${row.level}%", WidgetTextStyle.PERCENT, pctPx(sp), content)
            currentFor(row)?.let { drawText(rv, R.id.wp_cur_text, it.text, WidgetTextStyle.CURRENT, WidgetTextImages.spToPx(ctx, 11f), content, gridCardDp(span) - 20f - 14f) }
            return rv
        }

        /** The 1x1 and the pair: a filled square with the icon and a large percentage. */
        fun square(row: WidgetRow, label: Boolean, maxScale: Float = 1.3f, baseDp: Float = 20f): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_square)
            bindCommon(rv, row)
            val content = palette.roles(row.family).content
            // Squares are small: the percentage grows with the font size, but not past 1.3x.
            val dp = baseDp * fontScale.coerceAtMost(maxScale)
            rv.setTextViewTextSize(R.id.wp_pct, TypedValue.COMPLEX_UNIT_DIP, dp)
            drawText(rv, R.id.wp_pct, "${row.level}%", WidgetTextStyle.PERCENT, pctPx(dp, dpSized = true), content)
            if (label && !bigText) {
                drawText(rv, R.id.wp_name, WidgetText.typeLabel(ctx, row), WidgetTextStyle.LINE, WidgetTextImages.spToPx(ctx, 12f), content)
            } else rv.setViewVisibility(R.id.wp_name, View.GONE)
            // The top row has room for the chip beside the icon unless the text is at its largest.
            sourceGlyph(rv, row, if (bigText) -1f else null)
            return rv
        }

        /** The 4x2 hero's phone tile: alias, percentage, status line, and the current on the top line (12sp). */
        fun hero(row: WidgetRow): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_hero_tile)
            bindCommon(rv, row)
            val c = palette.roles(row.family).content
            val tile = heroTileDp()
            val chip = sourceGlyph(rv, row, null)
            val current = currentFor(row)
            val curSize = WidgetTextImages.spToPx(ctx, WidgetCurrentRule.textSp(WidgetSizeClass.HERO).toFloat())
            val curDp = current?.let { WidgetTextImages.measure(ctx, it.text, WidgetTextStyle.CURRENT, curSize) / density + 20f } ?: 0f
            if (current != null) drawText(rv, R.id.wp_cur_text, current.text, WidgetTextStyle.CURRENT, curSize, c)
            // The name's room: the tile less its padding (14 + 12), icon (28), the name's margin (6), the chip and the current.
            val nameRoom = tile - 26f - 28f - 6f - (if (chip) WidgetSourceFit.CHIP_DP + 4f else 0f) - curDp
            drawText(rv, R.id.wp_name, row.name, WidgetTextStyle.NAME, WidgetTextImages.spToPx(ctx, 14f), c, nameRoom)
            drawText(rv, R.id.wp_pct, "${row.level}%", WidgetTextStyle.PERCENT, WidgetTextImages.spToPx(ctx, 36f), c, tile - 26f)
            drawText(rv, R.id.wp_line, WidgetText.status(ctx, row, now), WidgetTextStyle.LINE, WidgetTextImages.spToPx(ctx, 13f), c, tile - 26f)
            return rv
        }

        /**
         * Split earbuds as ONE device: a single container, an outline in the group's connection colour, around the
         * L · C · R mini-cells, with the connection glyph once. Where the slot is tall enough the container has a header (the glyph chip and the
         * device name); otherwise the glyph is a chip on its corner and the buds icon leads the tiles (not in the 4x1 row, 2x1 or at the largest text).
         */
        fun split(c: WidgetCell.Split): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_split)
            val family = groupFamily(c.parts)
            val roles = palette.roles(family)
            rv.setViewVisibility(R.id.wp_outline, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_outline, outlineRes(family))
            val chip = WidgetSourceFit.chip(c.parts.first().source)
            val slotH = slotHeightDp() ?: (if (kind == WidgetKind.GRID) SPLIT_GRID_SLOT_DP else null)
            val header = !bigText && slotH != null && slotH >= SPLIT_HEADER_MIN_DP
            val iconShown = !header && !(kind == WidgetKind.ROW || kind == WidgetKind.SMALL || bigText)
            val span = if (kind == WidgetKind.TALL) 1 else 2
            val slotW = cardWidthDp(span)
            if (header) {
                rv.setViewVisibility(R.id.wp_head, View.VISIBLE)
                rv.setViewVisibility(R.id.wp_icon, View.GONE)
                if (chip != null) {
                    rv.setViewVisibility(R.id.wp_hchip, View.VISIBLE)
                    rv.setImageViewResource(R.id.wp_hglyph, sourceRes(chip))
                    palette.set(rv, R.id.wp_hchip_bg, "setColorFilter", roles.statusBg)
                    palette.set(rv, R.id.wp_hglyph, "setColorFilter", roles.statusGlyph)
                }
                val room = slotW - 6f - 10f - (if (chip != null) 22f else 0f)
                drawText(rv, R.id.wp_name, c.name, WidgetTextStyle.NAME, WidgetTextImages.spToPx(ctx, 12f), roles.content, room)
            } else {
                if (iconShown) {
                    rv.setImageViewResource(R.id.wp_icon, R.drawable.ic_bs_budl)
                    palette.set(rv, R.id.wp_icon, "setColorFilter", palette.onBackground)
                } else rv.setViewVisibility(R.id.wp_icon, View.GONE)
                if (chip != null) {
                    rv.setViewVisibility(R.id.wp_chip, View.VISIBLE)
                    rv.setImageViewResource(R.id.wp_corner, sourceRes(chip))
                    palette.set(rv, R.id.wp_chip_bg, "setColorFilter", roles.statusBg)
                    palette.set(rv, R.id.wp_corner, "setColorFilter", roles.statusGlyph)
                }
            }
            // The room one part has for its percentage: the slot less its padding, the buds icon (28 + 8 margins, when shown), shared by the parts, less 2 margins and 4 padding.
            val room = (slotW - 8f - (if (iconShown) 36f else 0f)) / c.parts.size.coerceAtLeast(1) - 6f
            c.parts.forEach { rv.addView(R.id.wp_minis, mini(it, if (kind == WidgetKind.GRID || kind == WidgetKind.TALL || bucket != null) room else null)) }
            return rv
        }

        /** The colour of a split group: the device's connection colour (its parts' own, ignoring a low part, which shows red on its own tile). */
        private fun groupFamily(parts: List<WidgetRow>): Family =
            parts.map { it.family }.firstOrNull { it != Family.LOW } ?: Family.LOW

        /** One part of the split slot: its own fill and charging stripes, the bud or case icon with its corner badge on top, percentage under. */
        private fun mini(row: WidgetRow, roomDp: Float?): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_mini)
            val roles = palette.roles(row.family)
            rv.setInt(R.id.wm_root, "setBackgroundResource", trackRes(row.family))
            rv.setImageViewResource(R.id.wm_fill, fillRes(row.family, row.stripes))
            rv.setInt(R.id.wm_fill, "setImageLevel", row.level.coerceIn(0, 100) * 100)
            val scale = fontScale.coerceAtMost(1.3f)
            // The bud or case icon where the other tiles carry their device icon, with the same corner badge (bolt, plug, "!", not connected).
            rv.setImageViewResource(R.id.wm_icon, iconRes(row))
            palette.set(rv, R.id.wm_icon, "setColorFilter", roles.content)
            com.rehansyed.batterysync.shared.StateBadges.of(row)?.let { badge ->
                rv.setViewVisibility(R.id.wm_badge, View.VISIBLE)
                rv.setImageViewResource(R.id.wm_badge_glyph, com.rehansyed.batterysync.ui.badgeRes(badge))
                palette.set(rv, R.id.wm_badge_bg, "setColorFilter", roles.statusBg)
                palette.set(rv, R.id.wm_badge_glyph, "setColorFilter", roles.statusGlyph)
            }
            // A narrow part (three parts on a 2x2 or a tall widget) shrinks the text so "100%" keeps its sign.
            val pctSp = if (roomDp == null) 13f else WidgetPercentFit.fit(row.level, roomDp, 0f, scale, normalSp = 13f).sizeSp
            rv.setTextViewTextSize(R.id.wm_pct, TypedValue.COMPLEX_UNIT_DIP, pctSp * scale)
            drawText(rv, R.id.wm_pct, "${row.level}%", WidgetTextStyle.PERCENT, WidgetTextImages.dpToPx(ctx, pctSp * scale), roles.content)
            return rv
        }

        /** The neutral "+N" slot; what it hides is in the widget's content description. */
        fun more(c: WidgetCell.More): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_more)
            drawText(rv, R.id.wp_more, "+${c.count}", WidgetTextStyle.PERCENT, WidgetTextImages.spToPx(ctx, 14f), palette.onBackground)
            return rv
        }

        /**
         * The room [WidgetSourceFit] measures for a card of [span] slots on this widget: its width less padding and icon (what is left for the text),
         * or null when the card is wide and measured by nothing (the glyph is then drawn).
         */
        private fun cardRoomDp(span: Int, paddingDp: Float, iconDp: Float): Float? = when (kind) {
            WidgetKind.GRID, WidgetKind.WIDE -> gridCardDp(span) - paddingDp - iconDp
            WidgetKind.TALL -> (widthDp ?: 0).takeIf { it > 0 }?.let { it - 12f - paddingDp - iconDp }
            else -> null
        }

        /**
         * The data-path chip in the top-end corner ([GlyphPlacement.TOP_END]: 4x1, 2x2, small cells), dropped by [WidgetSourceFit] before the
         * percentage shrinks or the icon goes. [roomDp] is the room for the text (null: not measured, drawn; negative: never drawn).
         * Returns whether the chip is drawn.
         */
        private fun cornerGlyph(rv: RemoteViews, row: WidgetRow, roomDp: Float?, normalSp: Float = WidgetPercentFit.NORMAL_SP): Boolean {
            if (roomDp != null && roomDp < 0f) return false
            if (!WidgetSourceFit.showsInCorner(row.source, row.level, roomDp, fontScale, normalSp)) return false
            return chip(rv, row)
        }

        /** The chip in a square's or the hero tile's top row (after the icon on a square, after the name on the tile); [roomDp] as for [cornerGlyph]. */
        private fun sourceGlyph(rv: RemoteViews, row: WidgetRow, roomDp: Float?): Boolean {
            if (roomDp != null && roomDp < 0f) return false
            if (!WidgetSourceFit.shows(row.source, row.level, roomDp, fontScale)) return false
            return chip(rv, row)
        }

        /**
         * The 16dp chip ([WidgetSourceFit.CHIP_DP]): a disc in the family's content colour with the glyph in its track colour, the same
         * pair as the status badge, so it reads over any fill. The phone the widget runs on has none.
         */
        private fun chip(rv: RemoteViews, row: WidgetRow): Boolean {
            val glyph = WidgetSourceFit.chip(row.source) ?: return false
            val roles = palette.roles(row.family)
            rv.setViewVisibility(R.id.wp_chip, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_corner, sourceRes(glyph))
            palette.set(rv, R.id.wp_chip_bg, "setColorFilter", roles.statusBg)
            palette.set(rv, R.id.wp_corner, "setColorFilter", roles.statusGlyph)
            return true
        }

        /** Fill, track, icon, badge and the phone's current (on sizes that draw it). No tap target and no description here: the widget has one of each. */
        private fun bindCommon(rv: RemoteViews, row: WidgetRow, withCurrent: Boolean = true) {
            val roles = palette.roles(row.family)
            rv.setInt(R.id.wp_root, "setBackgroundResource", trackRes(row.family))
            rv.setImageViewResource(R.id.wp_fill, fillRes(row.family, row.stripes))
            rv.setInt(R.id.wp_fill, "setImageLevel", row.level.coerceIn(0, 100) * 100)
            rv.setImageViewResource(R.id.wp_icon, iconRes(row))
            palette.set(rv, R.id.wp_icon, "setColorFilter", roles.content)
            // One decision (StateBadges): BOLT while charging, the plug mark when full on the charger.
            val glyph = com.rehansyed.batterysync.shared.StateBadges.of(row)?.let { com.rehansyed.batterysync.ui.badgeRes(it) }
            if (glyph != null) {
                rv.setViewVisibility(R.id.wp_badge, View.VISIBLE)
                rv.setImageViewResource(R.id.wp_badge_glyph, glyph)
                palette.set(rv, R.id.wp_badge_bg, "setColorFilter", roles.statusBg)
                palette.set(rv, R.id.wp_badge_glyph, "setColorFilter", roles.statusGlyph)
            }
            val current = if (withCurrent) currentFor(row) else null
            if (current != null) {
                rv.setViewVisibility(R.id.wp_current, View.VISIBLE)
                // The text itself is drawn by the caller (as a bitmap, sized to the cell); the TextView keeps it as the fallback.
                rv.setTextViewText(R.id.wp_cur_text, current.text)
                palette.set(rv, R.id.wp_cur_text, "setTextColor", roles.content)
                rv.setImageViewResource(R.id.wp_cur_icon, com.rehansyed.batterysync.shared.StateBadges.currentGlyph(current.charging, row.full)?.let { com.rehansyed.batterysync.ui.badgeRes(it) } ?: R.drawable.ic_bs_trend)
                palette.set(rv, R.id.wp_cur_icon, "setColorFilter", roles.content)
            }
        }
    }

    /** The bitmap twin of a text view ([Binder.drawText]). */
    private fun imageOf(textId: Int): Int = when (textId) {
        R.id.wp_pct -> R.id.wp_pct_img
        R.id.wp_name -> R.id.wp_name_img
        R.id.wp_line -> R.id.wp_line_img
        R.id.wp_cur_text -> R.id.wp_cur_text_img
        R.id.wp_chg -> R.id.wp_chg_img
        R.id.wm_pct -> R.id.wm_pct_img
        R.id.wp_more -> R.id.wp_more_img
        else -> error("no image twin for view $textId")
    }

    private fun trackRes(f: Family) = when (f) {
        Family.SELF -> R.drawable.widget_track_self
        Family.DIRECT -> R.drawable.widget_track_direct
        Family.RELAYED -> R.drawable.widget_track_relayed
        Family.LOW -> R.drawable.widget_track_low
        Family.STALE -> R.drawable.widget_track_stale
    }

    /** The outline of a split group, in the family's content colour. */
    private fun outlineRes(f: Family) = when (f) {
        Family.SELF -> R.drawable.widget_group_outline_self
        Family.DIRECT -> R.drawable.widget_group_outline_direct
        Family.RELAYED -> R.drawable.widget_group_outline_relayed
        Family.LOW -> R.drawable.widget_group_outline_low
        Family.STALE -> R.drawable.widget_group_outline_stale
    }

    /** Flat fill, or the charging stripes while the level is rising on a live reading. */
    private fun fillRes(f: Family, charging: Boolean) = when (f) {
        Family.SELF -> if (charging) R.drawable.widget_fill_self_chg else R.drawable.widget_fill_self
        Family.DIRECT -> if (charging) R.drawable.widget_fill_direct_chg else R.drawable.widget_fill_direct
        Family.RELAYED -> if (charging) R.drawable.widget_fill_relayed_chg else R.drawable.widget_fill_relayed
        Family.LOW -> if (charging) R.drawable.widget_fill_low_chg else R.drawable.widget_fill_low
        Family.STALE -> if (charging) R.drawable.widget_fill_stale_chg else R.drawable.widget_fill_stale
    }

    /** The drawable of a data-path glyph (`ic_src_<key>`). */
    internal fun sourceRes(g: SourceGlyph): Int = when (g) {
        SourceGlyph.SYNC -> R.drawable.ic_src_sync
        SourceGlyph.BLUETOOTH -> R.drawable.ic_src_bluetooth
        SourceGlyph.LAPTOP -> R.drawable.ic_src_laptop
        SourceGlyph.DESKTOP -> R.drawable.ic_src_desktop
        SourceGlyph.HOME -> R.drawable.ic_src_home
        SourceGlyph.PHONE -> R.drawable.ic_src_phone
    }

    private fun iconRes(row: WidgetRow): Int = when {
        row.part == WidgetPart.LEFT -> R.drawable.ic_bs_budl
        row.part == WidgetPart.RIGHT -> R.drawable.ic_bs_budr
        row.part == WidgetPart.CASE -> R.drawable.ic_bs_case
        else -> com.rehansyed.batterysync.ui.pickedIconRes(row.state) ?: when (row.kind) {
            DeviceKind.PHONE -> R.drawable.ic_bs_phone
            DeviceKind.WATCH -> R.drawable.ic_bs_watch
            DeviceKind.EARBUDS -> R.drawable.ic_bs_budl
            DeviceKind.HEADPHONES -> R.drawable.ic_bs_headphones
            DeviceKind.SPEAKER -> R.drawable.ic_bs_speaker
            DeviceKind.CAR -> R.drawable.ic_bs_car
            DeviceKind.CONTROLLER -> R.drawable.ic_bs_controller
            DeviceKind.STYLUS -> R.drawable.ic_bs_stylus
            DeviceKind.OTHER -> R.drawable.ic_bs_bluetooth
            DeviceKind.LAPTOP -> R.drawable.ic_bs_laptop
            DeviceKind.KEYBOARD -> R.drawable.ic_bs_keyboard
            DeviceKind.MOUSE -> R.drawable.ic_bs_mouse
        }
    }
}

/** Words on widgets: status lines, type labels and the one content description per pill. */
internal object WidgetText {
    fun typeLabel(ctx: Context, row: WidgetRow): String = ctx.getString(
        when {
            row.part == WidgetPart.LEFT -> R.string.widget_type_left
            row.part == WidgetPart.RIGHT -> R.string.widget_type_right
            row.part == WidgetPart.CASE -> R.string.widget_type_case
            else -> when (row.kind) {
                DeviceKind.PHONE -> R.string.widget_type_phone
                DeviceKind.WATCH -> R.string.widget_type_watch
                DeviceKind.EARBUDS -> R.string.widget_type_buds
                DeviceKind.HEADPHONES -> R.string.widget_type_headphones
                DeviceKind.SPEAKER -> R.string.widget_type_speaker
                DeviceKind.CAR -> R.string.widget_type_car
                DeviceKind.CONTROLLER -> R.string.widget_type_controller
                DeviceKind.STYLUS -> R.string.widget_type_stylus
                DeviceKind.OTHER -> R.string.widget_type_other
                DeviceKind.LAPTOP -> R.string.widget_type_laptop
                DeviceKind.KEYBOARD -> R.string.widget_type_keyboard
                DeviceKind.MOUSE -> R.string.widget_type_mouse
            }
        },
    )

    /** "Until 23:40" for the phone (from its stored prediction), "Charging" and friends otherwise. */
    fun status(ctx: Context, row: WidgetRow, now: Long): String {
        val s = row.state
        return when {
            row.status == WidgetStatus.NOT_CONNECTED -> ctx.getString(R.string.widget_line_not_connected, DisplayRules.shortAge(row.ageMs))
            row.status == WidgetStatus.IN_CASE -> ctx.getString(R.string.widget_line_in_case, DisplayRules.shortAge(row.ageMs))
            row.status == WidgetStatus.NEARBY -> ctx.getString(R.string.widget_line_nearby, DisplayRules.shortAge(row.ageMs))
            row.status == WidgetStatus.CHARGING -> chargingStatus(ctx, row, s, now)
            row.showsAge -> ctx.getString(R.string.widget_line_updated, DisplayRules.shortAge(row.ageMs))
            com.rehansyed.batterysync.shared.ChargeHold.holding(s.chargeState) -> com.rehansyed.batterysync.shared.ChargeHold.statusLine(s.level)
            // A bud's or the case's own tile never borrows the device's prediction.
            else -> predictionTime(s)?.takeIf { row.part == WidgetPart.WHOLE }?.let { ctx.getString(R.string.widget_status_until, it) }
                ?: ctx.getString(if (row.status == WidgetStatus.LOW) R.string.widget_status_low else R.string.widget_status_on_battery)
        }
    }

    private fun chargingStatus(ctx: Context, row: WidgetRow, s: BatteryState, now: Long): String {
        val text = s.nextPrediction
        val time = predictionTime(s)
        val full = s.fullAtMs?.takeIf { s.chargeState == com.rehansyed.batterysync.shared.ChargeState.CHARGING && s.level < 100 }
        return when {
            row.plugged -> ctx.getString(R.string.widget_status_plugged)
            row.full -> ctx.getString(R.string.widget_status_charged)
            // The same full time as the notification and the card: "Full ~17:35" / "Full in ~40 min".
            full != null -> com.rehansyed.batterysync.shared.ChargeEta.fullText(full, now, s.fullApprox, com.rehansyed.batterysync.shared.UsualTimes::clock)
            text != null && time != null && text.startsWith("100%") -> ctx.getString(R.string.widget_status_full_by, time)
            text != null && time != null -> text
            else -> ctx.getString(R.string.widget_status_charging)
        }
    }

    /** "15% at 23:40" becomes "23:40". */
    private fun predictionTime(s: BatteryState): String? =
        s.nextPrediction?.substringAfter(" at ", "")?.takeIf { it.isNotBlank() }

    /** The second line of a tall pill. */
    fun line(ctx: Context, row: WidgetRow, now: Long): String {
        val age = DisplayRules.shortAge(row.ageMs)
        fun part(res: Int) = ctx.getString(res)
        return when {
            row.status == WidgetStatus.NOT_CONNECTED -> ctx.getString(R.string.widget_line_not_connected, age)
            row.status == WidgetStatus.IN_CASE -> ctx.getString(R.string.widget_line_in_case, age)
            row.status == WidgetStatus.NEARBY -> ctx.getString(R.string.widget_line_nearby, age)
            row.kind == DeviceKind.PHONE && row.part == WidgetPart.WHOLE -> status(ctx, row, now)
            row.part != WidgetPart.WHOLE ->
                "${typeLabel(ctx, row)} · ${state(ctx, row, age)}"
            row.left != null && row.right != null && row.status != WidgetStatus.CHARGING && !row.showsAge ->
                listOfNotNull(
                    "${part(R.string.widget_left)} ${row.left}%",
                    "${part(R.string.widget_right)} ${row.right}%",
                    row.case?.let { "${part(R.string.widget_case)} $it%" },
                ).joinToString(" · ")
            else -> state(ctx, row, age)
        }
    }

    private fun state(ctx: Context, row: WidgetRow, age: String): String = when {
        row.status == WidgetStatus.CHARGING -> ctx.getString(when {
            row.plugged -> R.string.widget_line_plugged
            row.full -> R.string.widget_line_charged
            else -> R.string.widget_line_charging
        })
        row.showsAge -> ctx.getString(R.string.widget_line_updated, age)
        row.status == WidgetStatus.LOW -> ctx.getString(R.string.widget_line_low)
        else -> ctx.getString(R.string.widget_line_connected)
    }

    /**
     * The second line of a 4x2 / 2x3 card: why the device is on the widget ([WidgetSecondLine]: "Full · unplug", "Low · ~1 h 45 min",
     * "≈ −9 %/h · fast", the rate), else the cell's own status ([line]: "Connected", "In case · 4 min ago", "Until 23:40").
     */
    fun secondLine(ctx: Context, row: WidgetRow, rank: com.rehansyed.batterysync.shared.DevicePriority.Rank, units: DisplayUnits, now: Long): String =
        WidgetSecondLine.of(row, rank, units, now).text ?: line(ctx, row, now)

    /** The left, right and case levels of a merged earbuds row ("Left 64% · Right 58% · Case 41%"), null for any other row. */
    private fun budsParts(ctx: Context, row: WidgetRow): String? =
        if (row.left != null && row.right != null && row.part == WidgetPart.WHOLE) listOfNotNull(
            "${ctx.getString(R.string.widget_left)} ${row.left}%",
            "${ctx.getString(R.string.widget_right)} ${row.right}%",
            row.case?.let { "${ctx.getString(R.string.widget_case)} $it%" },
        ).joinToString(" · ") else null

    /** One description per card: "SMR's Watch 100%, full, unplug, via watch app" (name, level, the reason, the data path; earbuds add their parts). */
    fun description(
        ctx: Context, row: WidgetRow, now: Long, rank: com.rehansyed.batterysync.shared.DevicePriority.Rank = com.rehansyed.batterysync.shared.DevicePriority.Rank.CONNECTED,
        units: DisplayUnits = DisplayUnits(),
    ): String {
        val reason = WidgetSecondLine.of(row, rank, units, now).text
        val text = if (reason == null) line(ctx, row, now) else listOfNotNull(reason, budsParts(ctx, row)).joinToString(" · ")
        return WidgetSecondLine.description(row.name, row.level, text, WidgetSecondLine.sourceLabel(row.source))
    }

    /** A split earbuds slot: "Buds: Left 64%, Case 41% charging, Right 58%". */
    fun splitDescription(ctx: Context, cell: WidgetCell.Split): String =
        cell.name + (cell.parts.firstOrNull()?.source?.label?.let { " ($it)" } ?: "") + ": " + cell.parts.joinToString(", ") { r ->
            "${typeLabelShort(ctx, r)} ${r.level}%" + when {
                r.status != WidgetStatus.CHARGING -> ""
                r.plugged -> " " + ctx.getString(R.string.widget_line_plugged).lowercase()
                r.full -> " " + ctx.getString(R.string.widget_line_charged).lowercase()
                else -> " " + ctx.getString(R.string.widget_line_charging).lowercase()
            }
        }

    private fun typeLabelShort(ctx: Context, row: WidgetRow): String = ctx.getString(
        when (row.part) { WidgetPart.LEFT -> R.string.widget_left; WidgetPart.RIGHT -> R.string.widget_right; else -> R.string.widget_case },
    )

    /**
     * The one content description of a widget: every card it shows, then what "+N" hides, then what a tap does.
     * [current] gives the phone's current text when this widget draws it.
     */
    fun widgetDescription(ctx: Context, plan: WidgetPlan, now: Long, units: DisplayUnits = DisplayUnits(), current: (WidgetRow) -> String?): String {
        val parts = plan.cells.map { cell ->
            when (cell) {
                is WidgetCell.Single -> description(ctx, cell.row, now, cell.rank, units).let { d ->
                    // The current is spoken once: the reason line may already carry it as its rate.
                    d + (current(cell.row)?.takeIf { !d.contains(it) }?.let { ", $it" } ?: "")
                }
                is WidgetCell.Split -> splitDescription(ctx, cell)
                is WidgetCell.More -> ctx.getString(R.string.widget_more_desc, cell.hidden.joinToString(", ") { "${it.name} ${it.level}%" })
            }
        }
        return ctx.getString(R.string.widget_root_desc, parts.joinToString("; "))
    }
}
