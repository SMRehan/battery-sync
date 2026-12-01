package com.rehansyed.batterysync

import com.rehansyed.batterysync.shared.SourceGlyph
import com.rehansyed.batterysync.shared.SourceLegend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The source glyph needs a view to land on in every cell layout the renderer binds it to, and a drawable per path
 * (there is no device here, so this reads the sources): the top-end corner on the 4x1 / 2x2 / small cells, the second line's lead on the 4x2 / 2x3 cards.
 */
class WidgetGlyphLayoutTest {
    private val layouts = File("src/main/res/layout")
    private fun layout(name: String) = File(layouts, name).readText()

    @Test fun cornerCellsCarryASixteenDpChipInTheTopEndCorner() {
        for (name in listOf("widget_pill.xml", "widget_cell_stack.xml", "widget_cell_two.xml")) {
            val chip = chipOf(name)
            assertTrue("$name: the chip is not top-end", chip.contains("top|end"))
        }
    }

    @Test fun theSquaresAndTheHeroTileCarryTheChipInTheirTopRow() {
        for (name in listOf("widget_square.xml", "widget_hero_tile.xml")) chipOf(name)
    }

    /** The chip block of [name]: 16dp, a disc behind a 10dp glyph (`wp_corner`). */
    private fun chipOf(name: String): String {
        val xml = layout(name)
        assertTrue("$name has no @+id/wp_chip", xml.contains("@+id/wp_chip\""))
        val chip = xml.substringAfter("@+id/wp_chip\"").substringBefore("</FrameLayout>")
        val head = chip.substringBefore("<ImageView")
        assertTrue("$name: the chip is not 16dp", head.contains("android:layout_width=\"16dp\"") && head.contains("android:layout_height=\"16dp\""))
        assertTrue("$name: the chip has no disc", chip.contains("@+id/wp_chip_bg") && chip.contains("@drawable/widget_badge_circle"))
        val glyph = chip.substringAfter("@+id/wp_corner").substringBefore("/>")
        assertTrue("$name: the chip's glyph is not 10dp", glyph.contains("android:layout_width=\"10dp\""))
        return head
    }

    @Test fun everyTextViewTheRendererDrawsHasAnImageTwin() {
        for (name in listOf("widget_pill.xml", "widget_cell_stack.xml", "widget_cell_two.xml", "widget_square.xml", "widget_hero_tile.xml", "widget_mini.xml", "widget_cell_more.xml")) {
            val xml = layout(name)
            Regex("<TextView[^>]*?android:id=\"@\\+id/(\\w+)\"").findAll(xml).forEach { m ->
                val id = m.groupValues[1]
                assertTrue("$name: $id has no ${id}_img", xml.contains("@+id/${id}_img\""))
            }
        }
    }

    @Test fun theStackCellHasAChargingLineUnderThePercentage() {
        val xml = layout("widget_cell_stack.xml")
        val col = xml.substringAfter("@+id/wp_text_col")
        assertTrue(col.indexOf("@+id/wp_pct_img") in 1 until col.indexOf("@+id/wp_chg_img"))
    }

    @Test fun theCardsHaveASecondLineWithALeadingGlyph() {
        val xml = layout("widget_pill.xml")
        assertTrue(xml.contains("@+id/wp_line_row"))
        // The glyph comes before the text inside the line.
        assertTrue(xml.indexOf("@+id/wp_line_src") in 1 until xml.indexOf("@+id/wp_line\""))
    }

    @Test fun everyPathHasADrawable() {
        val drawables = File("src/main/res/drawable")
        for (g in SourceGlyph.entries) assertTrue("ic_src_${g.key}.xml missing", File(drawables, "ic_src_${g.key}.xml").exists())
        assertEquals(SourceGlyph.entries.size, SourceLegend.rows.size)
    }

    @Test fun theSettingsScreenShowsTheLegend() {
        val src = File("src/main/java/com/rehansyed/batterysync/widget/WidgetConfigActivity.kt").readText()
        assertTrue(src.contains("SourceLegendCard()") && src.contains("SourceLegend.rows"))
    }
}
