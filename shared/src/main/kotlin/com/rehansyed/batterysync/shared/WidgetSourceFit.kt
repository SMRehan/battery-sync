package com.rehansyed.batterysync.shared

/**
 * When a widget cell draws its connection-source glyph ([ConnectionSource]). The glyph is the first thing to go: it is drawn only
 * when "[level]%" still fits at its normal size with the icon showing even after the glyph takes its room, so it is dropped before
 * the text shrinks ([WidgetPercentFit]) and long before the icon goes. Pure: the renderer applies the result.
 */
object WidgetSourceFit {
    /** The glyph's size, dp. */
    const val GLYPH_DP = 10f

    /** The gap between the glyph and the text, dp. */
    const val GAP_DP = 3f

    /**
     * Whether the glyph is drawn. [roomDp] is the width left for the text with the icon showing (the same number
     * [WidgetPercentFit.fit] takes); null means the cell has no measured room and the glyph is drawn.
     */
    fun shows(source: ConnectionSource, level: Int, roomDp: Float?, fontScale: Float, normalSp: Float = WidgetPercentFit.NORMAL_SP): Boolean {
        if (source.glyph == null) return false
        if (roomDp == null) return true
        return WidgetPercentFit.textWidthDp(level, normalSp, fontScale) + GLYPH_DP + GAP_DP <= roomDp
    }
}
