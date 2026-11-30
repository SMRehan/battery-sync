package com.rehansyed.batterysync.shared

/**
 * Where a widget cell draws its connection-source glyph, per size (HANDOVER "Data path glyphs and legend"): in the cell's top-end
 * corner on the 4x1 row, the 2x2 grid and the small squares, leading the second line on the 4x2 and 2x3 cards.
 */
enum class GlyphPlacement { TOP_END, LEADS_LINE }

/** The glyph a data path is drawn with: one drawable each (`ic_src_<key>`); also the legend's rows. */
enum class SourceGlyph(val key: String) {
    SYNC("sync"), BLUETOOTH("bluetooth"), LAPTOP("laptop"), DESKTOP("desktop"), HOME("home"), PHONE("phone");

    companion object {
        /**
         * The glyph for [source]: the battery-sync app (the phone itself, the watch) is [SYNC], a Mac is [LAPTOP] or [DESKTOP], Home
         * Assistant [HOME], else [BLUETOOTH]. Read from the source's own glyph name so a new variant of [ConnectionSource] needs no edit here.
         */
        fun of(source: ConnectionSource): SourceGlyph? = when (source) {
            ConnectionSource.PhoneItself, ConnectionSource.WatchApp -> SYNC
            ConnectionSource.DirectBluetooth -> BLUETOOTH
            ConnectionSource.HomeAssistantSource -> HOME
            else -> fromName(source.glyph?.name)
        }

        /** By name: SYNC or WATCH, BLUETOOTH, LAPTOP, DESKTOP, HOME, PHONE (case does not matter); null for nothing. */
        fun fromName(name: String?): SourceGlyph? = when (name?.uppercase()) {
            null -> null
            "SYNC", "WATCH", "APP" -> SYNC
            "BLUETOOTH" -> BLUETOOTH
            "LAPTOP", "MACBOOK" -> LAPTOP
            "DESKTOP", "MACMINI" -> DESKTOP
            "HOME", "HOMEASSISTANT" -> HOME
            "PHONE" -> PHONE
            else -> null
        }
    }
}

/**
 * The legend of the data-path glyphs ("Where readings come from", HANDOVER "Data path glyphs and legend"): one row per glyph, in this
 * order. Shown on the widget settings screen; the same words the boards use.
 */
object SourceLegend {
    const val TITLE = "Where readings come from"

    data class Row(val glyph: SourceGlyph, val label: String)

    val rows: List<Row> = listOf(
        Row(SourceGlyph.SYNC, "battery-sync app on the device itself"),
        Row(SourceGlyph.BLUETOOTH, "Bluetooth, direct to this phone"),
        Row(SourceGlyph.LAPTOP, "via a MacBook"),
        Row(SourceGlyph.DESKTOP, "via a Mac mini"),
        Row(SourceGlyph.HOME, "Home Assistant"),
        Row(SourceGlyph.PHONE, "via the phone"),
    )
}

/**
 * When a widget cell draws its connection-source glyph ([ConnectionSource]). The glyph is the first thing to go: it is drawn only
 * when "[level]%" still fits at its normal size with the icon showing even after the glyph takes its room, so it is dropped before
 * the text shrinks ([WidgetPercentFit]) and long before the icon goes. Pure: the renderer applies the result.
 */
object WidgetSourceFit {
    /** The glyph's size, dp. */
    const val GLYPH_DP = 11f

    /** The gap between the glyph and the text, dp. */
    const val GAP_DP = 3f

    /**
     * The corner chip (v0.1.10): a 16dp filled circle in the family's content colour with the glyph in the track colour, so the
     * data path stays visible over the fill. Every size that draws the glyph in a corner or a tile's top row draws it as this chip;
     * the cards with a second line keep the plain leading glyph.
     */
    const val CHIP_DP = 16f

    /** The glyph inside the chip, dp. */
    const val CHIP_GLYPH_DP = 10f

    /** The glyph the chip shows for [source], or null for no chip: the phone the widget runs on has none (every reading is its own). */
    fun chip(source: ConnectionSource): SourceGlyph? = if (source == ConnectionSource.PhoneItself) null else SourceGlyph.of(source)

    /** Where [size] draws the glyph: the top-end corner, or leading the second line on the cards that have one. */
    fun placement(size: WidgetSizeClass): GlyphPlacement = when (size) {
        WidgetSizeClass.WIDE, WidgetSizeClass.TALL, WidgetSizeClass.HERO -> GlyphPlacement.LEADS_LINE
        WidgetSizeClass.ROW, WidgetSizeClass.GRID, WidgetSizeClass.SMALL, WidgetSizeClass.ONE, WidgetSizeClass.PAIR -> GlyphPlacement.TOP_END
    }

    /**
     * Whether the glyph is drawn. [roomDp] is the width left for the text with the icon showing (the same number
     * [WidgetPercentFit.fit] takes); null means the cell has no measured room and the glyph is drawn.
     */
    fun shows(source: ConnectionSource, level: Int, roomDp: Float?, fontScale: Float, normalSp: Float = WidgetPercentFit.NORMAL_SP): Boolean {
        if (SourceGlyph.of(source) == null) return false
        if (roomDp == null) return true
        return WidgetPercentFit.textWidthDp(level, normalSp, fontScale) + GLYPH_DP + GAP_DP <= roomDp
    }

    /**
     * The same for a glyph in the cell's top-end corner ([GlyphPlacement.TOP_END] on a card that also has the text beside its icon): it does
     * not take the text's width, but it still goes first, so it is drawn only while "[level]%" fits at its normal size.
     */
    fun showsInCorner(source: ConnectionSource, level: Int, roomDp: Float?, fontScale: Float, normalSp: Float = WidgetPercentFit.NORMAL_SP): Boolean {
        if (SourceGlyph.of(source) == null) return false
        if (roomDp == null) return true
        return WidgetPercentFit.textWidthDp(level, normalSp, fontScale) <= roomDp
    }
}
