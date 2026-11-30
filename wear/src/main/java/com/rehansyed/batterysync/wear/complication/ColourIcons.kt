package com.rehansyed.batterysync.wear.complication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import com.rehansyed.batterysync.shared.DeviceKind

/** Draws white state glyphs in a colour into a bitmap, so a face that draws a SmallImage shows the colour as is. */
internal object ColourIcons {
    /** Square size in px: sharp on a 454 px round watch even at the large-image slot size. */
    const val SIZE = 128

    fun bitmap(c: Context, @DrawableRes res: Int, color: Int): Bitmap = layers(c, res to color)

    /**
     * The critical look in full colour: the device outline neutral (white: a bitmap can't take the face's colour, and white is
     * what faces draw complications in by default) with only the "!" disc in [badge] red.
     */
    fun critical(c: Context, kind: DeviceKind, badge: Int, body: Int = Color.WHITE): Bitmap =
        layers(c, ComplicationGlyphs.critBody.getValue(kind.name) to body, ComplicationGlyphs.critBadge to badge)

    /** Draws each (drawable, colour) pair in order onto one transparent [SIZE] square. */
    private fun layers(c: Context, vararg parts: Pair<Int, Int>): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        for ((res, color) in parts) {
            ResourcesCompat.getDrawable(c.resources, res, null)?.mutate()?.let { d ->
                d.setTint(color)
                d.setBounds(0, 0, SIZE, SIZE)
                d.draw(canvas)
            }
        }
        return bmp
    }
}
