package com.rehansyed.batterysync.wear.complication

import android.content.Context
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.wear.WearState

/**
 * The watch's own choice of charging glyph for its complications ([GlyphStyle.INSIDE] by default). It is set in the watch app and
 * stays on the watch: the phone's watch-settings payload only carries the charging-screen turn today.
 */
object ComplicationStyle {
    private const val PREFS = "complication-style"
    private const val KEY = "glyph"

    fun get(c: Context): GlyphStyle = GlyphStyle.of(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    /** Saves [style] and asks the system to redraw every complication. */
    fun set(c: Context, style: GlyphStyle) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, style.key).apply()
        WearState.refreshComplications(c)
    }
}
