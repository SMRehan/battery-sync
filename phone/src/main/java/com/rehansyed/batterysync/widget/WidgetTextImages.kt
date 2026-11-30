package com.rehansyed.batterysync.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.text.TextPaint
import android.util.Log
import android.util.LruCache
import android.util.TypedValue
import com.rehansyed.batterysync.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/**
 * One text run's look on a widget: Archivo at the variable font's [weight] and [width] axes, the same settings as the app's
 * type scale (`ui/theme/Type.kt`, DESIGN.md "Type"), with tabular figures when [tnum].
 */
internal data class WidgetTextStyle(val weight: Int, val width: Float, val tnum: Boolean) {
    /** The `font-variation-settings` string for these axes. */
    val variationSettings: String get() = "'wght' $weight, 'wdth' ${width.toInt()}"

    companion object {
        /** The percentage: numeralMedium's axes (wght 600, wdth 104). */
        val PERCENT = WidgetTextStyle(600, 104f, tnum = true)

        /** A device's name: titleMedium (wght 600, wdth 100). */
        val NAME = WidgetTextStyle(600, 100f, tnum = false)

        /** The status or reason line: bodyMedium (wght 400, wdth 100), tabular figures for times and rates. */
        val LINE = WidgetTextStyle(400, 100f, tnum = true)

        /** The current and the charging line: labelMedium (wght 600, wdth 100), tabular figures. */
        val CURRENT = WidgetTextStyle(600, 100f, tnum = true)
    }
}

/**
 * Widget text as bitmaps. A launcher inflates a widget's RemoteViews in its own process, where `android:fontFamily="@font/…"`
 * falls back to the system font, so the widget's numbers and names did not look like the app's. Each text run is drawn here
 * with the app's Archivo (`res/font/archivo_variable.ttf`, variation axes set per style) into an [Bitmap.Config.ALPHA_8] mask
 * at the device's density; the renderer sets it on an ImageView and tints it with the cell's content colour (both light and
 * dark on Android 14+, through the same `setColorFilter` the icons use). A mask is a quarter of an ARGB bitmap and stays the
 * same in light and dark, so one bitmap serves both.
 *
 * Bitmaps are cached per text, style, pixel size, width limit and density: a refresh that changes one number draws one bitmap.
 */
internal object WidgetTextImages {
    private const val TAG = "WidgetTextImages"

    /** The cache's size, bytes (masks are small: "100%" at 16 sp on a 420 dpi screen is about 5 KB). */
    private const val CACHE_BYTES = 1 shl 20

    /** No bitmap wider than this, px, whatever the text (a cap on a pathological name; it is ellipsized to it). */
    private const val MAX_WIDTH_PX = 2048

    private data class Key(val text: String, val style: WidgetTextStyle, val sizeCentiPx: Int, val maxWidthPx: Int, val densityDpi: Int)

    private val cache = object : LruCache<Key, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.allocationByteCount
    }

    private val typefaces = ConcurrentHashMap<WidgetTextStyle, Typeface>()

    /** Whether the last typeface was built with its axes baked in (true) or set on the paint (false, the fallback). */
    @Volatile internal var axesInTypeface: Boolean = false
        private set

    /** Archivo at [style]'s axes, or null when the font cannot be loaded (the renderer then keeps the TextView). */
    fun typeface(ctx: Context, style: WidgetTextStyle): Typeface? = typefaces[style] ?: runCatching {
        val font = Font.Builder(ctx.resources, R.font.archivo_variable)
            .setFontVariationSettings(style.variationSettings)
            .setWeight(style.weight)
            .build()
        Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build().also { axesInTypeface = true }
    }.recoverCatching {
        // Older or unusual builds: the plain font, the axes then go on the paint.
        ctx.resources.getFont(R.font.archivo_variable).also { axesInTypeface = false }
    }.onFailure { Log.w(TAG, "Archivo not loaded", it) }.getOrNull()?.also { typefaces[style] = it }

    /** The paint for [style] at [sizePx]: Archivo, its axes, tabular figures when the style asks for them. */
    fun paint(ctx: Context, style: WidgetTextStyle, sizePx: Float): TextPaint? {
        val tf = typeface(ctx, style) ?: return null
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = tf
            textSize = sizePx
            // Axes set here too: a no-op on a typeface that already has them, the setting itself on the fallback.
            fontVariationSettings = style.variationSettings
            if (style.tnum) fontFeatureSettings = "tnum"
        }
    }

    /** [sp] in px at [ctx]'s density and font scale (non-linear on Android 14+, as a TextView sizes it). */
    fun spToPx(ctx: Context, sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, ctx.resources.displayMetrics)

    /** [dp] in px at [ctx]'s density. */
    fun dpToPx(ctx: Context, dp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, ctx.resources.displayMetrics)

    /** The width [text] takes in [style] at [sizePx], px (0 when the font is not available). */
    fun measure(ctx: Context, text: String, style: WidgetTextStyle, sizePx: Float): Float = paint(ctx, style, sizePx)?.measureText(text) ?: 0f

    /**
     * [text] drawn in [style] at [sizePx] as an ALPHA_8 mask (a TextView's box without font padding: ascent to descent), at
     * [ctx]'s density so it lays out at the size a TextView would. Longer than [maxWidthPx] it is ellipsized at the end.
     * Null when the font cannot be loaded or the text is empty.
     */
    fun bitmap(ctx: Context, text: String, style: WidgetTextStyle, sizePx: Float, maxWidthPx: Int? = null): Bitmap? {
        if (text.isEmpty() || sizePx <= 0f) return null
        val dpi = ctx.resources.displayMetrics.densityDpi
        val limit = (maxWidthPx ?: MAX_WIDTH_PX).coerceIn(1, MAX_WIDTH_PX)
        val key = Key(text, style, (sizePx * 100).toInt(), limit, dpi)
        cache.get(key)?.let { return it }
        val p = paint(ctx, style, sizePx) ?: return null
        val shown = ellipsize(text, p, limit.toFloat())
        if (shown.isEmpty()) return null
        val fm = p.fontMetrics
        // One pixel each side so antialiased edges are not cut.
        val w = (ceil(p.measureText(shown).toDouble()).toInt() + 2).coerceAtLeast(1)
        val h = ceil((fm.descent - fm.ascent).toDouble()).toInt().coerceAtLeast(1)
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8) }.getOrNull() ?: return null
        bmp.density = dpi
        Canvas(bmp).drawText(shown, 1f, -fm.ascent, p)
        cache.put(key, bmp)
        return bmp
    }

    /** [text] cut at the end with "…" so it fits [room] px in [p] (whole when it fits). */
    internal fun ellipsize(text: String, p: Paint, room: Float): String {
        if (p.measureText(text) <= room) return text
        val ellipsis = "\u2026"
        val n = p.breakText(text, true, (room - p.measureText(ellipsis)).coerceAtLeast(0f), null)
        if (n <= 0) return ""
        // Never split a surrogate pair, and drop the space before the ellipsis.
        val end = if (n < text.length && Character.isLowSurrogate(text[n])) n - 1 else n
        return text.substring(0, end).trimEnd() + ellipsis
    }

    /** Empties the cache (tests). */
    internal fun clear() {
        cache.evictAll()
        typefaces.clear()
    }

    /** Entries in the cache (tests). */
    internal val cachedCount: Int get() = cache.snapshot().size
}
