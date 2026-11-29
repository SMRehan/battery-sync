package com.rehansyed.batterysync.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.DisplayRules.Family
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.shared.WidgetSlots
import com.rehansyed.batterysync.shared.WidgetCurrent
import com.rehansyed.batterysync.shared.WidgetCurrentRule
import com.rehansyed.batterysync.shared.WidgetSizeClass
import com.rehansyed.batterysync.shared.WidgetPart
import com.rehansyed.batterysync.shared.WidgetRow
import com.rehansyed.batterysync.shared.WidgetStatus
import com.rehansyed.batterysync.ui.MainActivity

/** The seven widget sizes. */
internal enum class WidgetKind {
    ONE, SMALL, PAIR, ROW, GRID, HERO, TALL;

    /** The same size for the shared rules (which sizes draw the phone's current). */
    val sizeClass: WidgetSizeClass get() = WidgetSizeClass.valueOf(name)
}

/** Extras a widget tap puts on the intent that opens [MainActivity]. */
object WidgetIntents {
    const val EXTRA_DEVICE_ID = "deviceId"
    const val EXTRA_DEVICE_NAME = "deviceName"
}

/**
 * Builds the RemoteViews for each widget size from [WidgetRow]s. Plain RemoteViews: a root layout
 * with fixed slots, each filled with a pill, a square or the hero tile (`addView`).
 */
internal object WidgetRenderer {
    /** Width each pill needs on the 4x1 row (HANDOVER.md §7: one pill per 110dp). */
    private const val ROW_PILL_DP = 110

    /**
     * Draws one widget. [states] are the devices allowed on widgets; [mode] is this widget's earbuds setting.
     * What fits is chosen by [WidgetSlots.select] (a split trio takes up to three slots), and only what is
     * being reported is drawn: with nothing left the widget shows its empty state.
     */
    fun render(
        ctx: Context, kind: WidgetKind, states: List<BatteryState>, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL,
        mode: EarbudsMode = EarbudsMode.COMBINED, widthDp: Int? = null, now: Long = System.currentTimeMillis(),
        forceRowPills: Int? = null, units: DisplayUnits = DisplayUnits(),
    ): RemoteViews {
        fun pick(pills: Int = 4) = WidgetSlots.select(states, now, lowLevel, mode, kind.sizeClass, pills)
        val rows = pick()
        if (rows.isEmpty()) return empty(ctx)
        val palette = WidgetPalette(ctx)
        val b = Binder(ctx, palette, now, units, kind.sizeClass)
        return when (kind) {
            WidgetKind.ONE -> row(ctx, 1) { rv -> rv.setViewPadding(R.id.widget_root, dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6)); put(rv, 0, b.square(rows.first(), label = false, maxScale = 1f, baseDp = 16f)) }
            WidgetKind.SMALL -> row(ctx, 1) { rv -> put(rv, 0, b.pill(rows.first(), text = Text.NONE, icon = true)) }
            WidgetKind.PAIR -> row(ctx, 2) { rv -> rows.forEachIndexed { i, r -> put(rv, i, b.square(r, label = false)) } }
            WidgetKind.ROW -> rowWidget(ctx, b, { n -> pick(n) }, widthDp, forceRowPills)
            WidgetKind.GRID -> RemoteViews(ctx.packageName, R.layout.widget_grid_root).also { rv ->
                for (i in 0..3) {
                    val r = rows.getOrNull(i)
                    if (r == null) rv.setViewVisibility(slot(i), View.INVISIBLE) else put(rv, i, b.square(r, label = true))
                }
            }
            WidgetKind.HERO -> RemoteViews(ctx.packageName, R.layout.widget_hero_root).also { rv ->
                val tile = rows.firstOrNull { it.kind == DeviceKind.PHONE } ?: rows.first()
                rv.addView(R.id.slot0, b.hero(tile))
                val others = rows.filter { it !== tile }.take(3)
                for (i in 0..2) {
                    val r = others.getOrNull(i)
                    if (r == null) rv.setViewVisibility(slot(i + 1), View.INVISIBLE) else put(rv, i + 1, b.pill(r, text = Text.NAME, icon = true))
                }
            }
            WidgetKind.TALL -> RemoteViews(ctx.packageName, R.layout.widget_tall_root).also { rv ->
                for (i in 0 until WidgetRowsLimit) {
                    val r = rows.getOrNull(i)
                    if (r == null) rv.setViewVisibility(slot(i), View.INVISIBLE) else put(rv, i, b.pill(r, text = Text.NAME_AND_LINE, icon = true))
                }
            }
        }
    }

    private const val WidgetRowsLimit = 4

    /** 4x1: responsive on Android 12+ (one pill per 110dp of widget width), three pills otherwise. */
    private fun rowWidget(ctx: Context, b: Binder, pick: (Int) -> List<WidgetRow>, widthDp: Int?, force: Int?): RemoteViews {
        fun build(n: Int) = row(ctx, n) { rv ->
            val showIcon = ctx.resources.configuration.fontScale < ICON_DROP_FONT_SCALE
            pick(n).forEachIndexed { i, r -> put(rv, i, b.pill(r, text = Text.NONE, icon = showIcon)) }
        }
        if (force != null) return build(force)
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = (1..4).associate { n -> SizeF((ROW_PILL_DP * n + 10).toFloat(), 40f) to build(n) }
            return RemoteViews(sizes)
        }
        val n = (((widthDp ?: (ROW_PILL_DP * 3 + 10)) - 10) / ROW_PILL_DP).coerceIn(1, 4)
        return build(n)
    }

    /** A horizontal root with [n] visible slots. */
    private fun row(ctx: Context, n: Int, fill: (RemoteViews) -> Unit): RemoteViews =
        RemoteViews(ctx.packageName, R.layout.widget_row_root).also(fill)

    private fun put(rv: RemoteViews, index: Int, child: RemoteViews) {
        rv.setViewVisibility(slot(index), View.VISIBLE)
        rv.addView(slot(index), child)
    }

    private fun slot(i: Int) = when (i) { 0 -> R.id.slot0; 1 -> R.id.slot1; 2 -> R.id.slot2; else -> R.id.slot3 }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun empty(ctx: Context): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_empty).also {
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        it.setOnClickPendingIntent(R.id.widget_root, open)
    }

    /** From this font scale the icon on a row pill drops so the percentage keeps its room. */
    private const val ICON_DROP_FONT_SCALE = WidgetCurrentRule.LABELS_DROP_FONT_SCALE

    private enum class Text { NONE, NAME, NAME_AND_LINE }

    private class Binder(val ctx: Context, val palette: WidgetPalette, val now: Long, val units: DisplayUnits, val size: WidgetSizeClass) {
        private val bigText = ctx.resources.configuration.fontScale >= ICON_DROP_FONT_SCALE
        private val currentFits = WidgetCurrentRule.shows(size, ctx.resources.configuration.fontScale)

        fun pill(row: WidgetRow, text: Text, icon: Boolean): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_pill)
            bindCommon(rv, row)
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            if (!icon) rv.setViewVisibility(R.id.wp_icon_frame, View.GONE)
            if (text == Text.NAME_AND_LINE) {
                // Four rows in 2x3: keep room for the name when the font is large.
                val scale = ctx.resources.configuration.fontScale.coerceAtMost(1.2f)
                rv.setTextViewTextSize(R.id.wp_pct, android.util.TypedValue.COMPLEX_UNIT_DIP, 16f * scale)
                rv.setTextViewTextSize(R.id.wp_name, android.util.TypedValue.COMPLEX_UNIT_DIP, 14f * scale)
            }
            if (text != Text.NONE) {
                rv.setViewVisibility(R.id.wp_text, View.VISIBLE)
                rv.setTextViewText(R.id.wp_name, row.name)
                palette.set(rv, R.id.wp_name, "setTextColor", palette.roles(row.family).content)
                if (text == Text.NAME_AND_LINE && !bigText) {
                    rv.setTextViewText(R.id.wp_line, WidgetText.line(ctx, row, now))
                    palette.set(rv, R.id.wp_line, "setTextColor", palette.roles(row.family).content)
                } else rv.setViewVisibility(R.id.wp_line, View.GONE)
                // At the largest text size the hero's short name goes and the percentage stays.
                if (bigText && text == Text.NAME) rv.setViewVisibility(R.id.wp_text, View.GONE)
            }
            palette.set(rv, R.id.wp_pct, "setTextColor", palette.roles(row.family).content)
            return rv
        }

        fun square(row: WidgetRow, label: Boolean, maxScale: Float = 1.3f, baseDp: Float = 20f): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_square)
            bindCommon(rv, row)
            // Squares are small: the percentage grows with the font size, but not past 1.3x.
            rv.setTextViewTextSize(R.id.wp_pct, android.util.TypedValue.COMPLEX_UNIT_DIP, baseDp * ctx.resources.configuration.fontScale.coerceAtMost(maxScale))
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            palette.set(rv, R.id.wp_pct, "setTextColor", palette.roles(row.family).content)
            if (label && !bigText) {
                rv.setTextViewText(R.id.wp_name, WidgetText.typeLabel(ctx, row))
                palette.set(rv, R.id.wp_name, "setTextColor", palette.roles(row.family).content)
            } else rv.setViewVisibility(R.id.wp_name, View.GONE)
            return rv
        }

        fun hero(row: WidgetRow): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_hero_tile)
            bindCommon(rv, row)
            val c = palette.roles(row.family).content
            rv.setTextViewText(R.id.wp_pct, "${row.level}%")
            rv.setTextViewText(R.id.wp_name, row.name)
            rv.setTextViewText(R.id.wp_line, WidgetText.status(ctx, row, now))
            palette.set(rv, R.id.wp_pct, "setTextColor", c)
            palette.set(rv, R.id.wp_name, "setTextColor", c)
            palette.set(rv, R.id.wp_line, "setTextColor", c)
            return rv
        }

        /** Fill, track, icon, badge, tap target and the single content description. */
        private fun bindCommon(rv: RemoteViews, row: WidgetRow) {
            val roles = palette.roles(row.family)
            rv.setInt(R.id.wp_root, "setBackgroundResource", trackRes(row.family))
            rv.setImageViewResource(R.id.wp_fill, fillRes(row.family, row.stripes))
            rv.setInt(R.id.wp_fill, "setImageLevel", row.level.coerceIn(0, 100) * 100)
            rv.setImageViewResource(R.id.wp_icon, iconRes(row))
            palette.set(rv, R.id.wp_icon, "setColorFilter", roles.content)
            val glyph = when (row.status) {
                WidgetStatus.CHARGING -> R.drawable.ic_bs_bolt
                WidgetStatus.LOW -> R.drawable.ic_bs_low
                WidgetStatus.NOT_CONNECTED, WidgetStatus.NEARBY -> R.drawable.ic_bs_unlinked
                WidgetStatus.IN_CASE -> R.drawable.ic_bs_case
                WidgetStatus.NONE -> null
            }
            if (glyph != null) {
                rv.setViewVisibility(R.id.wp_badge, View.VISIBLE)
                rv.setImageViewResource(R.id.wp_badge_glyph, glyph)
                palette.set(rv, R.id.wp_badge_bg, "setColorFilter", roles.statusBg)
                palette.set(rv, R.id.wp_badge_glyph, "setColorFilter", roles.statusGlyph)
            }
            val current = if (currentFits) WidgetCurrent.of(row, units) else null
            if (current != null) {
                rv.setViewVisibility(R.id.wp_current, View.VISIBLE)
                rv.setTextViewText(R.id.wp_cur_text, current.text)
                rv.setImageViewResource(R.id.wp_cur_icon, if (current.charging) R.drawable.ic_bs_bolt else R.drawable.ic_bs_down)
                palette.set(rv, R.id.wp_cur_text, "setTextColor", roles.content)
                palette.set(rv, R.id.wp_cur_icon, "setColorFilter", roles.content)
            }
            val description = WidgetText.description(ctx, row, now)
            rv.setContentDescription(R.id.wp_root, if (current != null) "$description, ${current.text}" else description)
            rv.setOnClickPendingIntent(R.id.wp_root, open(row))
        }

        private fun open(row: WidgetRow): PendingIntent {
            val intent = Intent(ctx, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("battery-sync://device/" + Uri.encode(row.deviceId)))
                .putExtra(WidgetIntents.EXTRA_DEVICE_ID, row.deviceId)
                .putExtra(WidgetIntents.EXTRA_DEVICE_NAME, row.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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

    /** One description per pill: "Pixel Buds, 58%, Left 64% · Right 58% · Case 41%". */
    fun description(ctx: Context, row: WidgetRow, now: Long): String = "${row.name}, ${row.level}%, ${line(ctx, row, now)}"
}
