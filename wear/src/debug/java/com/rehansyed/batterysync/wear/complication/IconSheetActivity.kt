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

/**
 * Debug only: every complication glyph by kind and state as its full-colour image draws it ([lookBitmap]) on black. Columns: normal,
 * charging A, B, full A, B, low, critical. Only charging (green) and critical (red "!") carry a colour; the rest are neutral white.
 */
class IconSheetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cols = listOf(
            ComplicationLook.State.NORMAL to GlyphStyle.INSIDE,
            ComplicationLook.State.CHARGING to GlyphStyle.INSIDE,
            ComplicationLook.State.CHARGING to GlyphStyle.LEFT,
            ComplicationLook.State.FULL to GlyphStyle.INSIDE,
            ComplicationLook.State.FULL to GlyphStyle.LEFT,
            ComplicationLook.State.LOW to GlyphStyle.INSIDE,
            ComplicationLook.State.CRITICAL to GlyphStyle.INSIDE,
        )
        val grid = GridLayout(this).apply { columnCount = cols.size; setPadding(0, 120, 0, 0); setBackgroundColor(Color.BLACK) }
        val px = (resources.displayMetrics.widthPixels / cols.size) - 6
        for (kind in listOf(DeviceKind.OTHER, DeviceKind.PHONE, DeviceKind.WATCH, DeviceKind.EARBUDS, DeviceKind.LAPTOP)) for ((st, style) in cols) {
            grid.addView(ImageView(this).apply {
                setImageBitmap(lookBitmap(this@IconSheetActivity, kind, st, ComplicationIcons.glyph(kind, st, style)))
                layoutParams = GridLayout.LayoutParams().apply { width = px; height = px; setMargins(3, 3, 3, 3); setGravity(Gravity.CENTER) }
            })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isFillViewport = false; addView(grid); post { scrollTo(0, 0) } })
    }
}
