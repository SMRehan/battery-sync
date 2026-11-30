package com.rehansyed.batterysync.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import com.rehansyed.batterysync.shared.WidgetCell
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

/** The eight widget sizes. */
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
    ): RemoteViews {
        val b = Binder(ctx, WidgetPalette(ctx), now, units, kind, widthDp)
        fun plan(rowSlots: Int = WidgetSlots.MAX_ROW_SLOTS) = WidgetSlots.plan(states, now, lowLevel, kind.sizeClass, settings, rowSlots, signals)
        if (kind == WidgetKind.ROW) return rowWidget(ctx, b, ::plan, widthDp, forceRowPills)
        val plan = plan()
        if (plan.isEmpty) return empty(ctx)
        return if (kind == WidgetKind.HERO) hero(ctx, b, plan) else flow(ctx, b, plan)
    }

    /** 4x1: responsive on Android 12+ (a slot per 60dp of width, up to five), by the reported width before. */
    private fun rowWidget(ctx: Context, b: Binder, plan: (Int) -> WidgetPlan, widthDp: Int?, force: Int?): RemoteViews {
        fun build(n: Int, width: Int? = null): RemoteViews {
            b.rowSlots = n
            b.rowWidthDp = width ?: widthDp
            return plan(n).let { if (it.isEmpty) empty(ctx) else flow(ctx, b, it) }
        }
        if (force != null) return build(force)
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = (1..WidgetSlots.MAX_ROW_SLOTS).associate { n -> SizeF(WidgetSlots.rowWidthDp(n).toFloat(), 40f) to build(n, WidgetSlots.rowWidthDp(n)) }
            return RemoteViews(sizes)
        }
        return build(WidgetSlots.rowSlotsFor(widthDp ?: WidgetSlots.rowWidthDp(WidgetSlots.MAX_ROW_SLOTS)))
    }

    /** Every size but the hero: the plan's rows of cells in the flow root. */
    private fun flow(ctx: Context, b: Binder, plan: WidgetPlan): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_flow_root)
        val twoColumns = plan.columns == 2 && (b.kind == WidgetKind.GRID || b.kind == WidgetKind.WIDE)
        // A launcher re-applies an update's actions to the view it already inflated when the layout id is unchanged,
        // so an addView would stack a second set of rows each refresh: empty the container first.
        rv.removeAllViews(R.id.widget_rows)
        for (row in plan.rows) {
            val rowRv = RemoteViews(ctx.packageName, R.layout.widget_flow_row)
            for (placed in row) {
                val slot = RemoteViews(ctx.packageName, if (placed.span >= 2) R.layout.widget_slot_2 else R.layout.widget_slot_1)
                slot.addView(R.id.slot_body, b.cell(placed))
                rowRv.addView(R.id.flow_row, slot)
            }
            // A lone card in a two-column row keeps half the width.
            if (twoColumns && row.sumOf { it.span } < 2) rowRv.addView(R.id.flow_row, RemoteViews(ctx.packageName, R.layout.widget_slot_gap))
            rv.addView(R.id.widget_rows, rowRv)
        }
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

    /** The widget is one tap target (opens Devices) with one content description naming everything it shows. */
    private fun finish(ctx: Context, rv: RemoteViews, plan: WidgetPlan, b: Binder): RemoteViews {
        rv.setContentDescription(R.id.widget_root, WidgetText.widgetDescription(ctx, plan, b.now, b.units) { row -> b.currentFor(row)?.text })
        rv.setOnClickPendingIntent(R.id.widget_root, WidgetIntents.openDevices(ctx))
        return rv
    }

    private fun slot(i: Int) = when (i) { 0 -> R.id.slot0; 1 -> R.id.slot1; 2 -> R.id.slot2; else -> R.id.slot3 }

    private fun empty(ctx: Context): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_empty).also {
        it.setOnClickPendingIntent(R.id.widget_root, WidgetIntents.openDevices(ctx))
    }

    /** From this font scale the alias on a card, or the icon on a stacked card, drops so the percentage keeps its room. */
    private const val ICON_DROP_FONT_SCALE = WidgetCurrentRule.LABELS_DROP_FONT_SCALE

    /** The 4x1 / 2x1 cell: its horizontal padding (9dp start, 6dp end), the icon frame with its gap, and the percentage's normal size. */
    private const val STACK_PADDING_DP = 15f
    private const val STACK_ICON_DP = 24f
    private const val STACK_PCT_SP = 16f

    /** The 2x1's width when the provider did not report one, dp. */
    private const val SMALL_DEFAULT_WIDTH_DP = 110

    /** A 2x2 card is about this wide at 2 columns; the alias is drawn only when a card is at least this wide. */
    private const val ALIAS_MIN_CARD_DP = 120

    /** The 2x2's width when the provider did not report one (the emulator's 184dp grid), dp. */
    private const val GRID_DEFAULT_WIDTH_DP = 184

    private class Binder(val ctx: Context, val palette: WidgetPalette, val now: Long, val units: DisplayUnits, val kind: WidgetKind, val widthDp: Int?) {
        private val fontScale = ctx.resources.configuration.fontScale
        private val bigText = fontScale >= ICON_DROP_FONT_SCALE
        private val currentFits = WidgetCurrentRule.shows(kind.sizeClass, fontScale)

        /** How many slots the 4x1 row is being drawn at (set by [rowWidget] before each build); sizes the percentage on its cells. */
        var rowSlots: Int = WidgetSlots.MAX_ROW_SLOTS
        var rowWidthDp: Int? = null

        /** The phone's current when this widget draws one: its size has room, the text is not too large, and the reading is live. */
        fun currentFor(row: WidgetRow) = if (currentFits) WidgetCurrent.of(row, units) else null

        fun cell(p: WidgetPlaced): RemoteViews = when (val c = p.cell) {
            is WidgetCell.Single -> single(c.row, p.span, c.rank)
            is WidgetCell.Split -> split(c)
            is WidgetCell.More -> more(c)
        }

        private fun single(row: WidgetRow, span: Int, rank: DevicePriority.Rank): RemoteViews = when (kind) {
            WidgetKind.ONE -> square(row, label = false, maxScale = 1f, baseDp = 16f)
            WidgetKind.PAIR -> square(row, label = false)
            WidgetKind.SMALL, WidgetKind.ROW -> stack(row)
            WidgetKind.GRID -> if (currentFor(row) != null) twoLine(row, span) else card(row, showName = aliasFits(), span = span, rank = rank)
            WidgetKind.WIDE, WidgetKind.TALL, WidgetKind.HERO -> card(row, showName = true, rank = rank)
        }

        /** The 2x2 draws an alias only when a card is wide enough (about 120dp; two columns, 12dp padding, 4dp gaps). */
        private fun aliasFits(): Boolean = widthDp != null && (widthDp - 12) / 2 - 4 >= ALIAS_MIN_CARD_DP

        /** Width of a 2x2 card of [span] slots, dp (12 padding, two columns, 4 gaps); a default when the width is unknown. */
        private fun gridCardDp(span: Int): Float {
            val w = (widthDp ?: GRID_DEFAULT_WIDTH_DP) - 12
            return (if (span >= 2) w - 4 else w / 2 - 4).toFloat()
        }

        /**
         * Keeps the "%" on a 2x2 card ([WidgetPercentFit]): the text shrinks, then the icon goes, so "100%" is never cut to "100".
         * [paddingDp] and [iconDp] are the layout's own horizontal padding and icon frame.
         */
        private fun fitPercent(rv: RemoteViews, row: WidgetRow, span: Int, paddingDp: Float, iconDp: Float) {
            if (kind != WidgetKind.GRID) return
            val room = gridCardDp(span) - paddingDp - iconDp
            val fit = WidgetPercentFit.fit(row.level, room, iconDp, fontScale)
            if (fit.sizeSp != WidgetPercentFit.NORMAL_SP) rv.setTextViewTextSize(R.id.wp_pct, TypedValue.COMPLEX_UNIT_SP, fit.sizeSp)
            if (fit.dropIcon) rv.setViewVisibility(R.id.wp_icon_frame, View.GONE)
        }

        /**
         * Icon · alias · percentage (alias only when [showName]). On the cards with a second line (4x2, 2x3, the hero's pills) the line says why
         * the device is here ([WidgetSecondLine]) with the data-path glyph leading it; on the 2x2 the glyph sits in the top-end corner.
         */
        fun card(row: WidgetRow, showName: Boolean, span: Int = 1, rank: DevicePriority.Rank = DevicePriority.Rank.CONNECTED): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_pill)
            val leads = WidgetSourceFit.placement(kind.sizeClass) == GlyphPlacement.LEADS_LINE
            bindCommon(rv, row, withCurrent = !leads)
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            val content = palette.roles(row.family).content
            palette.set(rv, R.id.wp_pct, "setTextColor", content)
            // At the largest text size the alias and the line go and the percentage stays.
            val nameShown = showName && !bigText
            if (!nameShown) fitPercent(rv, row, span, paddingDp = 22f, iconDp = 28f)
            if (!leads) cornerGlyph(rv, row, cardRoomDp(span, paddingDp = 22f, iconDp = 28f))
            if (nameShown) {
                rv.setViewVisibility(R.id.wp_text, View.VISIBLE)
                rv.setTextViewText(R.id.wp_name, row.name)
                palette.set(rv, R.id.wp_name, "setTextColor", content)
                if (leads) secondLine(rv, row, rank, content)
            }
            return rv
        }

        /** The card's second line: the reason (or the cell's own status when it has none), the source glyph leading it. */
        private fun secondLine(rv: RemoteViews, row: WidgetRow, rank: DevicePriority.Rank, content: WidgetPalette.Role) {
            rv.setViewVisibility(R.id.wp_line_row, View.VISIBLE)
            rv.setTextViewText(R.id.wp_line, WidgetText.secondLine(ctx, row, rank, units, now))
            palette.set(rv, R.id.wp_line, "setTextColor", content)
            val glyph = SourceGlyph.of(row.source) ?: return
            rv.setViewVisibility(R.id.wp_line_src, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_line_src, sourceRes(glyph))
            palette.set(rv, R.id.wp_line_src, "setColorFilter", content)
        }

        /**
         * Icon at the start, percentage at the end, no name (4x1 row, 2x1 small). The percentage is 16sp and shrinks ([WidgetPercentFit]) before
         * the icon goes, so "100%" never loses its "%"; the glyph goes first of all, and at the largest text size the icon too.
         */
        fun stack(row: WidgetRow): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_stack)
            bindCommon(rv, row)
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            palette.set(rv, R.id.wp_pct, "setTextColor", palette.roles(row.family).content)
            val cell = stackCellDp()
            val room = cell - STACK_PADDING_DP - STACK_ICON_DP
            val fit = if (bigText) {
                WidgetPercentFit.Fit(WidgetPercentFit.fit(row.level, cell - STACK_PADDING_DP, 0f, fontScale, STACK_PCT_SP).sizeSp, dropIcon = true)
            } else WidgetPercentFit.fit(row.level, room, STACK_ICON_DP, fontScale, STACK_PCT_SP)
            if (fit.sizeSp != STACK_PCT_SP) rv.setTextViewTextSize(R.id.wp_pct, TypedValue.COMPLEX_UNIT_SP, fit.sizeSp)
            if (fit.dropIcon) rv.setViewVisibility(R.id.wp_icon_frame, View.GONE)
            cornerGlyph(rv, row, if (bigText) -1f else room, STACK_PCT_SP)
            return rv
        }

        /** The width of one 4x1 / 2x1 cell, dp: the widget less its 12dp padding, shared by its slots, less each slot's 4dp of margin. */
        private fun stackCellDp(): Float {
            val slots = if (kind == WidgetKind.ROW) rowSlots else 2
            val width = if (kind == WidgetKind.ROW) rowWidthDp ?: WidgetSlots.rowWidthDp(rowSlots) else widthDp ?: SMALL_DEFAULT_WIDTH_DP
            return (width - 12f) / slots - 4f
        }

        /** The phone on the 2x2: icon and percentage on top, the current underneath. */
        fun twoLine(row: WidgetRow, span: Int = 1): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_two)
            bindCommon(rv, row)
            fitPercent(rv, row, span, paddingDp = 20f, iconDp = 26f)
            cornerGlyph(rv, row, cardRoomDp(span, paddingDp = 20f, iconDp = 26f))
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            palette.set(rv, R.id.wp_pct, "setTextColor", palette.roles(row.family).content)
            return rv
        }

        /** The 1x1 and the pair: a filled square with the icon and a large percentage. */
        fun square(row: WidgetRow, label: Boolean, maxScale: Float = 1.3f, baseDp: Float = 20f): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_square)
            bindCommon(rv, row)
            // Squares are small: the percentage grows with the font size, but not past 1.3x.
            rv.setTextViewTextSize(R.id.wp_pct, TypedValue.COMPLEX_UNIT_DIP, baseDp * fontScale.coerceAtMost(maxScale))
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            palette.set(rv, R.id.wp_pct, "setTextColor", palette.roles(row.family).content)
            if (label && !bigText) {
                rv.setTextViewText(R.id.wp_name, WidgetText.typeLabel(ctx, row))
                palette.set(rv, R.id.wp_name, "setTextColor", palette.roles(row.family).content)
            } else rv.setViewVisibility(R.id.wp_name, View.GONE)
            // The top row has room beside the icon unless the text is at its largest.
            sourceGlyph(rv, row, if (bigText) -1f else null)
            return rv
        }

        /** The 4x2 hero's phone tile: alias, percentage, status line, and the current on the top line (12sp). */
        fun hero(row: WidgetRow): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_hero_tile)
            bindCommon(rv, row)
            val c = palette.roles(row.family).content
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            rv.setTextViewText(R.id.wp_name, row.name)
            rv.setTextViewText(R.id.wp_line, WidgetText.status(ctx, row, now))
            sourceGlyph(rv, row, null)
            palette.set(rv, R.id.wp_pct, "setTextColor", c)
            palette.set(rv, R.id.wp_name, "setTextColor", c)
            palette.set(rv, R.id.wp_line, "setTextColor", c)
            return rv
        }

        /** Split earbuds: the buds icon (not in the 4x1 row, 2x1 or at the largest text) and an L · C · R mini-cell per reporting part. */
        fun split(c: WidgetCell.Split): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_split)
            if (kind == WidgetKind.ROW || kind == WidgetKind.SMALL || bigText) rv.setViewVisibility(R.id.wp_icon, View.GONE) else {
                rv.setImageViewResource(R.id.wp_icon, R.drawable.ic_bs_buds)
                palette.set(rv, R.id.wp_icon, "setColorFilter", palette.onBackground)
            }
            // The room one part has for its percentage: the slot (the full width, 8 padding) less the icon (28 + 8 margins, when shown), shared by the parts, less 2 margins and 4 padding.
            val iconShown = !(kind == WidgetKind.ROW || kind == WidgetKind.SMALL || bigText)
            val room = (gridCardDp(2) - 8f - (if (iconShown) 36f else 0f)) / c.parts.size.coerceAtLeast(1) - 6f
            c.parts.forEach { rv.addView(R.id.wp_minis, mini(it, if (kind == WidgetKind.GRID || kind == WidgetKind.TALL) room else null)) }
            return rv
        }

        /** One part of the split slot: its own fill and charging stripes, label and bolt on top, percentage under. */
        private fun mini(row: WidgetRow, roomDp: Float?): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_mini)
            val roles = palette.roles(row.family)
            rv.setInt(R.id.wm_root, "setBackgroundResource", trackRes(row.family))
            rv.setImageViewResource(R.id.wm_fill, fillRes(row.family, row.stripes))
            rv.setInt(R.id.wm_fill, "setImageLevel", row.level.coerceIn(0, 100) * 100)
            val scale = fontScale.coerceAtMost(1.3f)
            rv.setTextViewText(R.id.wm_label, ctx.getString(when (row.part) {
                WidgetPart.LEFT -> R.string.widget_mini_left
                WidgetPart.RIGHT -> R.string.widget_mini_right
                else -> R.string.widget_mini_case
            }))
            rv.setTextViewTextSize(R.id.wm_label, TypedValue.COMPLEX_UNIT_DIP, 11f * scale)
            rv.setTextViewText(R.id.wm_pct, "${row.level}%")
            // A narrow part (three parts on a 2x2 or a tall widget) shrinks the text so "100%" keeps its sign.
            val pctSp = if (roomDp == null) 13f else WidgetPercentFit.fit(row.level, roomDp, 0f, scale, normalSp = 13f).sizeSp
            rv.setTextViewTextSize(R.id.wm_pct, TypedValue.COMPLEX_UNIT_DIP, pctSp * scale)
            palette.set(rv, R.id.wm_label, "setTextColor", roles.content)
            palette.set(rv, R.id.wm_pct, "setTextColor", roles.content)
            if (row.status == WidgetStatus.CHARGING) {
                rv.setViewVisibility(R.id.wm_bolt, View.VISIBLE)
                // The bolt while charging, the plug mark when this part is full on the charger.
                com.rehansyed.batterysync.shared.StateBadges.of(row)?.let { rv.setImageViewResource(R.id.wm_bolt, com.rehansyed.batterysync.ui.badgeRes(it)) }
                palette.set(rv, R.id.wm_bolt, "setColorFilter", roles.content)
            }
            return rv
        }

        /** The neutral "+N" slot; what it hides is in the widget's content description. */
        fun more(c: WidgetCell.More): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_cell_more)
            rv.setTextViewText(R.id.wp_more, "+${c.count}")
            palette.set(rv, R.id.wp_more, "setTextColor", palette.onBackground)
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
         * The data-path glyph in the top-end corner ([GlyphPlacement.TOP_END]: 4x1, 2x2, small cells), 11dp, dropped by [WidgetSourceFit] before the
         * percentage shrinks or the icon goes. [roomDp] is the room for the text (null: not measured, drawn; negative: never drawn).
         */
        private fun cornerGlyph(rv: RemoteViews, row: WidgetRow, roomDp: Float?, normalSp: Float = WidgetPercentFit.NORMAL_SP) {
            if (roomDp != null && roomDp < 0f) return
            if (!WidgetSourceFit.showsInCorner(row.source, row.level, roomDp, fontScale, normalSp)) return
            val glyph = SourceGlyph.of(row.source) ?: return
            rv.setViewVisibility(R.id.wp_corner, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_corner, sourceRes(glyph))
            palette.set(rv, R.id.wp_corner, "setColorFilter", palette.roles(row.family).content)
        }

        /** The glyph inline in a square's or the hero tile's top row, after the icon (11dp); [roomDp] as for [cornerGlyph]. */
        private fun sourceGlyph(rv: RemoteViews, row: WidgetRow, roomDp: Float?) {
            if (roomDp != null && roomDp < 0f) return
            if (!WidgetSourceFit.shows(row.source, row.level, roomDp, fontScale)) return
            val glyph = SourceGlyph.of(row.source) ?: return
            rv.setViewVisibility(R.id.wp_source, View.VISIBLE)
            rv.setImageViewResource(R.id.wp_source, sourceRes(glyph))
            palette.set(rv, R.id.wp_source, "setColorFilter", palette.roles(row.family).content)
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
                rv.setTextViewText(R.id.wp_cur_text, current.text)
                rv.setImageViewResource(R.id.wp_cur_icon, com.rehansyed.batterysync.shared.StateBadges.currentGlyph(current.charging, row.full)?.let { com.rehansyed.batterysync.ui.badgeRes(it) } ?: R.drawable.ic_bs_trend)
                palette.set(rv, R.id.wp_cur_text, "setTextColor", roles.content)
                palette.set(rv, R.id.wp_cur_icon, "setColorFilter", roles.content)
            }
        }
    }

    private fun trackRes(f: Family) = when (f) {
        Family.PHONE -> R.drawable.widget_track_phone
        Family.ACCESSORY -> R.drawable.widget_track_accessory
        Family.LOW -> R.drawable.widget_track_low
        Family.STALE -> R.drawable.widget_track_stale
    }

    /** Flat fill, or the charging stripes while the level is rising on a live reading. */
    private fun fillRes(f: Family, charging: Boolean) = when (f) {
        Family.PHONE -> if (charging) R.drawable.widget_fill_phone_chg else R.drawable.widget_fill_phone
        Family.ACCESSORY -> if (charging) R.drawable.widget_fill_accessory_chg else R.drawable.widget_fill_accessory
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
        else -> when (row.kind) {
            DeviceKind.PHONE -> R.drawable.ic_bs_phone
            DeviceKind.WATCH -> R.drawable.ic_bs_watch
            DeviceKind.EARBUDS -> R.drawable.ic_bs_buds
            DeviceKind.HEADPHONES -> R.drawable.ic_bs_headphones
            DeviceKind.SPEAKER -> R.drawable.ic_bs_speaker
            DeviceKind.CAR -> R.drawable.ic_bs_car
            DeviceKind.CONTROLLER -> R.drawable.ic_bs_controller
            DeviceKind.STYLUS -> R.drawable.ic_bs_stylus
            DeviceKind.OTHER -> R.drawable.ic_bs_bluetooth
            DeviceKind.LAPTOP -> R.drawable.ic_bs_laptop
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
            else -> predictionTime(s)?.let { ctx.getString(R.string.widget_status_until, it) }
                ?: ctx.getString(if (row.status == WidgetStatus.LOW) R.string.widget_status_low else R.string.widget_status_on_battery)
        }
    }

    private fun chargingStatus(ctx: Context, row: WidgetRow, s: BatteryState, now: Long): String {
        val text = s.nextPrediction
        val time = predictionTime(s)
        val full = s.fullAtMs?.takeIf { s.chargeState == com.rehansyed.batterysync.shared.ChargeState.CHARGING && s.level < 100 }
        return when {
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
        row.status == WidgetStatus.CHARGING -> ctx.getString(if (row.full) R.string.widget_line_charged else R.string.widget_line_charging)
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
