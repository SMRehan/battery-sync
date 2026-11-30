package com.rehansyed.batterysync.wear.complication

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.ScrollView
import com.rehansyed.batterysync.shared.ComplicationLook
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.GlyphStyle

/** Debug only: every complication glyph by kind and state, in its state colour on black (columns: normal, charging A, B, full A, B, low, critical). */
class IconSheetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cols = listOf(
            Triple(ComplicationLook.State.NORMAL, GlyphStyle.INSIDE, 0xFFB4D273.toInt()),
            Triple(ComplicationLook.State.CHARGING, GlyphStyle.INSIDE, WearColors.charging),
            Triple(ComplicationLook.State.CHARGING, GlyphStyle.LEFT, WearColors.charging),
            Triple(ComplicationLook.State.FULL, GlyphStyle.INSIDE, 0xFFB4D273.toInt()),
            Triple(ComplicationLook.State.FULL, GlyphStyle.LEFT, 0xFFB4D273.toInt()),
            Triple(ComplicationLook.State.LOW, GlyphStyle.INSIDE, WearColors.lowAmber),
            Triple(ComplicationLook.State.CRITICAL, GlyphStyle.INSIDE, WearColors.critical),
        )
        val grid = GridLayout(this).apply { columnCount = cols.size; setPadding(0, 120, 0, 0); setBackgroundColor(Color.BLACK) }
        val px = (resources.displayMetrics.widthPixels / cols.size) - 6
        for (kind in listOf(DeviceKind.OTHER, DeviceKind.PHONE, DeviceKind.WATCH, DeviceKind.EARBUDS, DeviceKind.LAPTOP)) for ((st, style, color) in cols) {
            grid.addView(ImageView(this).apply {
                setImageBitmap(ColourIcons.bitmap(this@IconSheetActivity, ComplicationIcons.glyph(kind, st, style), color))
                layoutParams = GridLayout.LayoutParams().apply { width = px; height = px; setMargins(3, 3, 3, 3); setGravity(Gravity.CENTER) }
            })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isFillViewport = false; addView(grid); post { scrollTo(0, 0) } })
    }
}
