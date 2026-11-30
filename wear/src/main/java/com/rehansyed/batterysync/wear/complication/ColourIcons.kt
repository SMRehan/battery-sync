package com.rehansyed.batterysync.wear.complication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat

/** Draws a white state glyph in one colour into a bitmap [Icon], so a face that draws a SmallImage shows the colour as is. */
internal object ColourIcons {
    /** Square size in px: sharp on a 454 px round watch even at the large-image slot size. */
    const val SIZE = 128

    fun bitmapIcon(c: Context, @DrawableRes res: Int, color: Int): Icon = Icon.createWithBitmap(bitmap(c, res, color))

    fun bitmap(c: Context, @DrawableRes res: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        ResourcesCompat.getDrawable(c.resources, res, null)?.mutate()?.let { d ->
            d.setTint(color)
            d.setBounds(0, 0, SIZE, SIZE)
            d.draw(Canvas(bmp))
        }
        return bmp
    }
}
